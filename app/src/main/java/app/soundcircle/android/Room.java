package app.soundcircle.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;
import javax.net.SocketFactory;

/** Invite-only LAN room. Guests can retrieve only the current and upcoming tracks. */
final class Room implements Closeable {
    static final int PORT = 48273, DISCOVERY = 48274, MAX_BYTES = 30 * 1024 * 1024;
    static final int START_LEAD = 900, MAX_QUEUE = 16;
    static final long ACTIVE_FOR = 6500, REMEMBER_FOR = 60 * 60 * 1000L;
    private static final int VERSION = 0x53433131; // SC11; incompatible with v1.0.
    private static final String DISCOVERY_PREFIX = "SC11:", ANSWER_PREFIX = "SC11-HERE:";
    private static final int POLL = 1, DOWNLOAD = 2, LEAVE = 3, SUGGEST = 4, CONTROL = 5;
    private static final int MAX_LISTENERS = 20, MAX_REMEMBERED = 80, MAX_REQUESTS = 5;
    final String code = String.format(Locale.ROOT, "%06d", new SecureRandom().nextInt(1_000_000));
    final LongSupplier clock;
    final ServerSocket tcp;
    final DatagramSocket udp;
    final ExecutorService workers = new ThreadPoolExecutor(6, 6, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(24));
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Semaphore transfers = new Semaphore(3);
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor();
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final Set<File> ownedAudio = new HashSet<>();
    private final File requestDirectory;
    private final ArrayDeque<Track> songs = new ArrayDeque<>();
    private final List<Request> pending = new ArrayList<>();
    private Track track;
    private boolean playing, locked;
    private long start, position, testAt;
    private int revision, trackNumber, requestNumber, uploads;
    private String controller = "", testTarget = "";
    private volatile boolean closed;

    Room(LongSupplier clock) throws IOException { this(clock, PORT, DISCOVERY, null); }
    Room(LongSupplier clock, File tempDir) throws IOException { this(clock, PORT, DISCOVERY, tempDir); }
    Room(LongSupplier clock, int port, int discovery) throws IOException { this(clock, port, discovery, null); }

    Room(LongSupplier clock, int port, int discovery, File tempDir) throws IOException {
        this.clock = clock;
        requestDirectory = tempDir;
        tcp = new ServerSocket();
        DatagramSocket d = null;
        try {
            tcp.setReuseAddress(true);
            tcp.bind(new InetSocketAddress(port));
            d = new DatagramSocket(discovery);
            udp = d;
        } catch (IOException e) {
            tcp.close();
            if (d != null) d.close();
            throw e;
        }
        new Thread(this::serve, "room-server").start();
        new Thread(this::discover, "room-discovery").start();
    }

    static final class Track {
        final int id;
        final String title;
        final File file;
        Track(int id, String title, File file) {
            this.id = id; this.title = title; this.file = file;
        }
    }

    static final class Request {
        final int id;
        final String title, memberId;
        private final File file;
        Request(int id, String title, String memberId, File file) {
            this.id = id; this.title = title; this.memberId = memberId; this.file = file;
        }
    }

    static final class Member {
        final String id, name;
        final int currentTrack, currentPercent, nextTrack, nextPercent;
        final long lastSeen;
        Member(String id, String name, int currentTrack, int currentPercent,
               int nextTrack, int nextPercent, long lastSeen) {
            this.id = id; this.name = name; this.currentTrack = currentTrack;
            this.currentPercent = currentPercent; this.nextTrack = nextTrack;
            this.nextPercent = nextPercent; this.lastSeen = lastSeen;
        }
    }

    static final class State {
        final int track, revision, phones, nextTrack;
        final String title, nextTitle, controller, testTarget;
        final boolean playing, locked;
        final long now, start, position, testAt;
        State(int track, String title, int revision, int phones, boolean playing, long now, long start, long position) {
            this(track, title, revision, phones, playing, now, start, position, 0, "", false, "", 0, "");
        }
        State(int track, String title, int revision, int phones, boolean playing, long now,
              long start, long position, int nextTrack, String nextTitle, boolean locked, String controller, long testAt, String testTarget) {
            this.track = track; this.title = title; this.revision = revision; this.phones = phones;
            this.playing = playing; this.now = now; this.start = start; this.position = position;
            this.nextTrack = nextTrack; this.nextTitle = nextTitle; this.locked = locked;
            this.controller = controller; this.testAt = testAt; this.testTarget = testTarget;
        }
        long at(long hostTime) { return position + (playing ? Math.max(0, hostTime - start) : 0); }
        void write(DataOutputStream w) throws IOException {
            w.writeInt(track); w.writeUTF(title); w.writeInt(revision); w.writeInt(phones);
            w.writeBoolean(playing); w.writeLong(now); w.writeLong(start); w.writeLong(position);
            w.writeInt(nextTrack); w.writeUTF(nextTitle); w.writeBoolean(locked); w.writeUTF(controller); w.writeLong(testAt); w.writeUTF(testTarget);
        }
        static State read(DataInputStream r) throws IOException {
            return new State(r.readInt(), r.readUTF(), r.readInt(), r.readInt(),
                    r.readBoolean(), r.readLong(), r.readLong(), r.readLong(),
                    r.readInt(), r.readUTF(), r.readBoolean(), r.readUTF(), r.readLong(), r.readUTF());
        }
    }

    synchronized State snapshot() { return snapshot(null); }

    private State snapshot(String memberId) {
        long now = clock.getAsLong();
        List<Member> connected = listeners();
        Track next = songs.peekFirst();
        return new State(track == null ? 0 : track.id, track == null ? "No track selected" : track.title,
                revision, connected.size() + 1, playing, now, start, position,
                next == null ? 0 : next.id, next == null ? "" : next.title, locked, memberView(controller, memberId), testAt, memberView(testTarget, memberId));
    }

    private String memberView(String value, String memberId) {
        return memberId == null || value.isEmpty() || value.equals("host") || value.equals(memberId)
                ? value : "other";
    }

    synchronized List<Member> listeners() {
        long now = clock.getAsLong();
        members.values().removeIf(m -> now - m.lastSeen > REMEMBER_FOR);
        if (!controller.isEmpty() && !isActive(controller)) controller = "";
        List<Member> connected = new ArrayList<>();
        for (Member member : members.values()) if (now - member.lastSeen <= ACTIVE_FOR) connected.add(member);
        return connected;
    }

    synchronized List<Member> recentListeners() {
        listeners(); // Trim expired entries and reclaim control from an absent guest.
        return new ArrayList<>(members.values());
    }

    synchronized boolean allReady() {
        if (track == null) return false;
        for (Member m : listeners()) {
            boolean readyNow = m.currentTrack == track.id && m.currentPercent == 100;
            boolean preparedAhead = m.nextTrack == track.id && m.nextPercent == 100;
            if (!readyNow && !preparedAhead) return false;
        }
        return true;
    }

    synchronized boolean isActive(String id) {
        Member m = members.get(id);
        return m != null && clock.getAsLong() - m.lastSeen <= ACTIVE_FOR;
    }

    synchronized void setLocked(boolean value) { locked = value; }

    synchronized boolean handoff(String memberId) {
        if (memberId == null) { controller = ""; return true; }
        if (!isActive(memberId)) return false;
        controller = memberId;
        return true;
    }

    synchronized void testSpeakers() { testSpeakers(null); }

    synchronized void testSpeakers(String memberId) {
        if (memberId != null && !memberId.isEmpty() && !memberId.equals("host") && !isActive(memberId)) return;
        testTarget = memberId == null ? "" : memberId;
        testAt = Math.max(testAt + 1, clock.getAsLong() + START_LEAD + 350);
    }

    synchronized void select(String title, File file) {
        setTrack(new Track(++trackNumber, clean(title, "Local audio", 100), file));
    }

    synchronized boolean enqueue(String title, File file) {
        if (closed || songs.size() >= MAX_QUEUE) return false;
        songs.addLast(new Track(++trackNumber, clean(title, "Local audio", 100), file));
        return true;
    }

    synchronized boolean advance() {
        if (songs.isEmpty()) return false;
        setTrack(songs.removeFirst());
        return true;
    }

    private void setTrack(Track value) {
        File previous = track == null ? null : track.file;
        track = value;
        playing = false; position = 0; start = clock.getAsLong(); revision++;
        if (previous != null && previous != value.file && ownedAudio.remove(previous)) previous.delete();
    }

    synchronized Track current() { return track; }

    synchronized List<Track> queue() { return new ArrayList<>(songs); }

    synchronized List<Request> requests() { return new ArrayList<>(pending); }

    synchronized boolean approve(int requestId) {
        for (Iterator<Request> i = pending.iterator(); i.hasNext();) {
            Request r = i.next();
            if (r.id != requestId) continue;
            if (!enqueue(r.title, r.file)) return false;
            i.remove();
            return true;
        }
        return false;
    }

    synchronized void reject(int requestId) {
        for (Iterator<Request> i = pending.iterator(); i.hasNext();) {
            Request r = i.next();
            if (r.id != requestId) continue;
            i.remove(); ownedAudio.remove(r.file); r.file.delete();
            break;
        }
    }

    synchronized void toggle() {
        if (track == null) return;
        long now = clock.getAsLong();
        if (playing) position += Math.max(0, now - start);
        playing = !playing;
        start = now + (playing ? START_LEAD : 0);
        revision++;
    }

    synchronized void seek(long ms) {
        if (track == null) return;
        position = Math.max(0, Math.min(Integer.MAX_VALUE, ms));
        start = clock.getAsLong() + (playing ? START_LEAD : 0);
        revision++;
    }

    private void serve() {
        while (!closed) {
            try {
                Socket client = tcp.accept();
                clients.add(client);
                if (closed) { clients.remove(client); client.close(); break; }
                try { workers.execute(() -> respond(client)); }
                catch (RejectedExecutionException e) { clients.remove(client); client.close(); }
            } catch (IOException e) { if (!closed) close(); }
        }
    }

    private void respond(Socket client) {
        try (Socket c = client; DataInputStream in = new DataInputStream(new BufferedInputStream(c.getInputStream()));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(c.getOutputStream()))) {
            c.setSoTimeout(3500);
            if (!isLocal(c.getInetAddress())) return;
            if (in.readInt() != VERSION) { refuse(out, "Update Sound Circle on both phones"); return; }
            if (!code.equals(in.readUTF())) { refuse(out, "Room code rejected"); return; }
            int op = in.readUnsignedByte();
            String memberId = in.readUTF();
            if (!memberId.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
                refuse(out, "Invalid listener ID");
                return;
            }
            if (op == POLL) poll(memberId, in, out);
            else if (op == LEAVE) {
                synchronized (this) {
                    members.remove(memberId);
                    if (controller.equals(memberId)) controller = "";
                }
                out.writeBoolean(true);
            } else if (op == DOWNLOAD || op == SUGGEST) {
                if (!transfers.tryAcquire()) { refuse(out, "Room is busy with other transfers"); return; }
                ScheduledFuture<?> budget = null;
                try {
                    // SO_TIMEOUT only limits reads. Close stalled writes too, without
                    // occupying a transfer slot forever when another phone goes offline.
                    budget = deadlines.schedule(() -> {
                        try { c.close(); } catch (IOException ignored) {}
                    }, 90, TimeUnit.SECONDS);
                    if (op == DOWNLOAD) download(memberId, in.readInt(), out);
                    else suggest(memberId, in, out);
                    out.flush();
                } catch (RejectedExecutionException ignored) { /* Room just ended. */ }
                finally {
                    if (budget != null) budget.cancel(false);
                    transfers.release();
                }
            }
            else if (op == CONTROL) control(memberId, in.readUnsignedByte(), in.readLong(), out);
            else refuse(out, "Unknown room action");
            out.flush();
        } catch (IOException ignored) { /* A peer may leave at any time. */ }
        finally { clients.remove(client); }
    }

    private void poll(String id, DataInputStream in, DataOutputStream out) throws IOException {
        String name = clean(in.readUTF(), "Listener", 30);
        int current = in.readInt(), percent = Math.min(100, in.readUnsignedByte());
        int next = in.readInt(), nextPercent = Math.min(100, in.readUnsignedByte());
        State state;
        synchronized (this) {
            int count = listeners().size();
            boolean known = members.containsKey(id);
            if (locked && !known) { refuse(out, "Room is locked"); return; }
            if ((!isActive(id) && count >= MAX_LISTENERS) ||
                    (!known && members.size() >= MAX_REMEMBERED)) {
                refuse(out, "Room is full");
                return;
            }
            members.put(id, new Member(id, name, current, percent, next, nextPercent, clock.getAsLong()));
            state = snapshot(id);
        }
        out.writeBoolean(true);
        state.write(out);
    }

    private void download(String memberId, int trackId, DataOutputStream out) throws IOException {
        InputStream source;
        int size;
        synchronized (this) {
            if (!isActive(memberId)) { refuse(out, "Join the room first"); return; }
            Track next = songs.peekFirst();
            Track t = track != null && track.id == trackId ? track : next != null && next.id == trackId ? next : null;
            long length = t == null ? 0 : t.file.length();
            if (length <= 0 || length > MAX_BYTES) {
                refuse(out, "Track is no longer available");
                return;
            }
            source = new FileInputStream(t.file);
            size = (int)length;
        }
        try (InputStream file = source) {
            out.writeBoolean(true);
            out.writeInt(size);
            copy(file, out, size);
        }
    }

    private void suggest(String memberId, DataInputStream in, DataOutputStream out) throws IOException {
        String title = clean(in.readUTF(), "Requested audio", 100);
        int size = in.readInt();
        if (size <= 0 || size > MAX_BYTES) { refuse(out, "Choose audio under 30 MB"); return; }
        synchronized (this) {
            if (!isActive(memberId)) { refuse(out, "Join the room first"); return; }
            if (requestDirectory == null) { refuse(out, "Requests are unavailable"); return; }
            if (pending.size() + uploads >= MAX_REQUESTS ||
                    ownedAudio.size() + uploads >= MAX_REQUESTS + MAX_QUEUE + 1) {
                refuse(out, "Request list is full");
                return;
            }
            uploads++;
        }
        File file = null;
        try {
            file = File.createTempFile("sc-audio-request-", ".media", requestDirectory);
            out.writeBoolean(true);
            out.flush();
            try (OutputStream dest = new FileOutputStream(file)) { copy(in, dest, size); }
            synchronized (this) {
                if (closed) { refuse(out, "Room ended before the upload finished"); return; }
                pending.add(new Request(++requestNumber, title, memberId, file));
                ownedAudio.add(file);
                file = null;
            }
            out.writeBoolean(true);
        } finally {
            synchronized (this) { uploads--; }
            if (file != null) file.delete();
        }
    }

    private void control(String id, int command, long argument, DataOutputStream out) throws IOException {
        synchronized (this) {
            if (!isActive(id) || !controller.equals(id)) {
                refuse(out, "Only the current controller can do that");
                return;
            }
            if (command == 1 && track != null) toggle();
            else if (command == 2 && track != null) seek(argument);
            else if (command == 3 && !songs.isEmpty()) {
                boolean resume = playing;
                advance();
                if (resume) toggle();
            }
            else { refuse(out, "Playback action is unavailable"); return; }
        }
        out.writeBoolean(true);
    }

    private static String clean(String value, String fallback, int max) {
        String text = value == null ? "" : value.replaceAll("\\p{Cntrl}", "").trim();
        return text.isEmpty() ? fallback : text.substring(0, Math.min(max, text.length()));
    }

    private static void refuse(DataOutputStream out, String message) throws IOException {
        out.writeBoolean(false); out.writeUTF(message); out.flush();
    }

    private void discover() {
        byte[] buf = new byte[32];
        while (!closed) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                udp.receive(p);
                String msg = new String(buf, 0, p.getLength(), StandardCharsets.US_ASCII);
                if (isLocal(p.getAddress()) && msg.equals(DISCOVERY_PREFIX + code)) {
                    byte[] reply = (ANSWER_PREFIX + code).getBytes(StandardCharsets.US_ASCII);
                    udp.send(new DatagramPacket(reply, reply.length, p.getAddress(), p.getPort()));
                }
            } catch (IOException e) { if (!closed) close(); }
        }
    }

    static boolean isLocal(InetAddress address) {
        return address instanceof Inet4Address &&
                (address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isLoopbackAddress());
    }

    static void copy(InputStream in, OutputStream out, long count) throws IOException {
        copy(in, out, count, progress -> {});
    }

    private static void copy(InputStream in, OutputStream out, long count, IntConsumer progress) throws IOException {
        byte[] bytes = new byte[16384];
        long left = count;
        int reported = -1;
        while (left > 0) {
            int n = in.read(bytes, 0, (int)Math.min(bytes.length, left));
            if (n < 0) throw new EOFException("Incomplete audio transfer");
            out.write(bytes, 0, n);
            left -= n;
            int percent = (int)((count - left) * 100 / count);
            if (percent != reported) { progress.accept(percent); reported = percent; }
        }
    }

    public void close() {
        closed = true;
        try { tcp.close(); } catch (IOException ignored) {}
        udp.close();
        for (Socket client : clients) try { client.close(); } catch (IOException ignored) {}
        clients.clear();
        workers.shutdownNow();
        deadlines.shutdownNow();
        synchronized (this) {
            for (File file : ownedAudio) file.delete();
            ownedAudio.clear();
            pending.clear();
            songs.clear();
            members.clear();
        }
    }

    static final class Peer {
        final InetAddress address;
        final int port;
        final String code, id;
        final SocketFactory sockets;
        Peer(InetAddress address, int port, String code) {
            this(address, port, code, SocketFactory.getDefault());
        }
        Peer(InetAddress address, int port, String code, SocketFactory sockets) {
            this(address, port, code, sockets, UUID.randomUUID().toString());
        }
        // A reconnection can use an updated network with the same room identity.
        Peer(InetAddress address, int port, String code, SocketFactory sockets, String id) {
            if (!isLocal(address) || !code.matches("[0-9]{6}")) throw new IllegalArgumentException("Invalid room invite");
            this.address = address; this.port = port; this.code = code; this.sockets = sockets; this.id = id;
        }
        Peer withSocketFactory(SocketFactory factory) {
            return sockets == factory ? this : new Peer(address, port, code, factory, id);
        }
        Socket connect() throws IOException {
            Socket s = sockets.createSocket();
            try {
                s.connect(new InetSocketAddress(address, port), 1800);
                s.setSoTimeout(4000);
                return s;
            } catch (IOException e) { s.close(); throw e; }
        }
        private void header(DataOutputStream out, int op) throws IOException {
            out.writeInt(VERSION); out.writeUTF(code); out.writeByte(op); out.writeUTF(id);
        }
        private void accepted(DataInputStream in) throws IOException {
            if (!in.readBoolean()) {
                String reason;
                try { reason = in.readUTF(); }
                catch (EOFException e) { reason = "Room rejected this app version or code. Update both phones and check the code."; }
                throw new IOException(reason);
            }
        }
        State poll() throws IOException { return poll("Listener", 0, 0, 0, 0); }
        State poll(String name, int currentTrack, int currentPercent, int nextTrack, int nextPercent) throws IOException {
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(s.getOutputStream());
                 DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()))) {
                header(out, POLL); out.writeUTF(clean(name, "Listener", 30));
                out.writeInt(currentTrack); out.writeByte(Math.max(0, Math.min(100, currentPercent)));
                out.writeInt(nextTrack); out.writeByte(Math.max(0, Math.min(100, nextPercent)));
                out.flush(); accepted(in);
                return State.read(in);
            }
        }
        void leave() throws IOException {
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(s.getOutputStream());
                 DataInputStream in = new DataInputStream(s.getInputStream())) {
                header(out, LEAVE); out.flush(); accepted(in);
            }
        }
        void download(int track, File dest) throws IOException { download(track, dest, progress -> {}); }
        void download(int track, File dest, IntConsumer progress) throws IOException {
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(s.getOutputStream());
                 DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()))) {
                header(out, DOWNLOAD); out.writeInt(track); out.flush(); accepted(in);
                int count = in.readInt();
                if (count <= 0 || count > MAX_BYTES) throw new IOException("Invalid file size");
                try (OutputStream file = new FileOutputStream(dest)) { copy(in, file, count, progress); }
            } catch (IOException e) { dest.delete(); throw e; }
        }
        void suggest(String title, File file) throws IOException {
            long size = file.length();
            if (size <= 0 || size > MAX_BYTES) throw new IOException("Choose audio under 30 MB");
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
                 DataInputStream in = new DataInputStream(s.getInputStream());
                 InputStream audio = new FileInputStream(file)) {
                header(out, SUGGEST); out.writeUTF(clean(title, "Requested audio", 100));
                out.writeInt((int)size); out.flush(); accepted(in);
                copy(audio, out, size); out.flush(); accepted(in);
            }
        }
        void control(String action, long value) throws IOException {
            int command;
            switch (action) {
                case "toggle": command = 1; break;
                case "seek": command = 2; break;
                case "next": command = 3; break;
                default: throw new IllegalArgumentException("Unknown playback action");
            }
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(s.getOutputStream());
                 DataInputStream in = new DataInputStream(s.getInputStream())) {
                header(out, CONTROL); out.writeByte(command); out.writeLong(value); out.flush(); accepted(in);
            }
        }
    }

    interface BindDiscovery { void bind(DatagramSocket socket) throws IOException; }

    static InetAddress find(String code, Collection<InetAddress> targets, int port) throws IOException {
        return find(code, targets, port, socket -> {});
    }

    static InetAddress find(String code, Collection<InetAddress> targets, int port, BindDiscovery bind) throws IOException {
        byte[] request = (DISCOVERY_PREFIX + code).getBytes(StandardCharsets.US_ASCII);
        try (DatagramSocket sock = new DatagramSocket()) {
            bind.bind(sock);
            sock.setBroadcast(true);
            long until = System.nanoTime() + 2_500_000_000L;
            byte[] buf = new byte[32];
            while (System.nanoTime() < until) {
                for (InetAddress dest : targets) {
                    try { sock.send(new DatagramPacket(request, request.length, dest, port)); }
                    catch (IOException ignored) { /* Try the next local interface. */ }
                }
                sock.setSoTimeout(500);
                try {
                    DatagramPacket packet = new DatagramPacket(buf, buf.length);
                    sock.receive(packet);
                    String answer = new String(buf, 0, packet.getLength(), StandardCharsets.US_ASCII);
                    if (isLocal(packet.getAddress()) && answer.equals(ANSWER_PREFIX + code)) return packet.getAddress();
                } catch (SocketTimeoutException ignored) {}
            }
        }
        throw new IOException("Room not found. Join the host’s Wi-Fi and check that both apps are up to date.");
    }
}
