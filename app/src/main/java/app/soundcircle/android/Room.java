package app.soundcircle.android;

import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import javax.net.SocketFactory;

/** One invite-only LAN room. Never serves files other than the currently selected track. */
final class Room implements Closeable {
    static final int PORT = 48273, DISCOVERY = 48274, MAX_BYTES = 30 * 1024 * 1024;
    static final int START_LEAD = 900;
    final String code = String.format(Locale.ROOT, "%06d", new SecureRandom().nextInt(1_000_000));
    final LongSupplier clock;
    final ServerSocket tcp;
    final DatagramSocket udp;
    final ExecutorService workers = new ThreadPoolExecutor(6, 6, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(24));
    final Map<String, Long> members = new HashMap<>();
    private Track track;
    private boolean playing;
    private long start, position;
    private int revision;
    private int trackNumber;
    private volatile boolean closed;

    Room(LongSupplier clock) throws IOException { this(clock, PORT, DISCOVERY); }

    Room(LongSupplier clock, int port, int discovery) throws IOException {
        this.clock = clock;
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
            this.id = id;
            this.title = title;
            this.file = file;
        }
    }

    static final class State {
        final int track, revision, phones;
        final String title;
        final boolean playing;
        final long now, start, position;
        State(int track, String title, int revision, int phones, boolean playing, long now, long start, long position) {
            this.track = track; this.title = title; this.revision = revision; this.phones = phones;
            this.playing = playing; this.now = now; this.start = start; this.position = position;
        }
        long at(long hostTime) { return position + (playing ? Math.max(0, hostTime - start) : 0); }
        void write(DataOutputStream w) throws IOException {
            w.writeInt(track); w.writeUTF(title); w.writeInt(revision); w.writeInt(phones);
            w.writeBoolean(playing); w.writeLong(now); w.writeLong(start); w.writeLong(position);
        }
        static State read(DataInputStream r) throws IOException {
            return new State(r.readInt(), r.readUTF(), r.readInt(), r.readInt(),
                    r.readBoolean(), r.readLong(), r.readLong(), r.readLong());
        }
    }

    synchronized State snapshot() {
        long now = clock.getAsLong();
        members.values().removeIf(t -> now - t > 6500);
        return new State(track == null ? 0 : track.id, track == null ? "No track selected" : track.title,
                revision, members.size() + 1, playing, now, start, position);
    }

    synchronized void select(String title, File file) {
        track = new Track(++trackNumber, title, file);
        playing = false; position = 0; start = clock.getAsLong(); revision++;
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
        position = Math.max(0, ms);
        start = clock.getAsLong() + (playing ? START_LEAD : 0);
        revision++;
    }

    private void serve() {
        while (!closed) {
            try {
                Socket client = tcp.accept();
                try { workers.execute(() -> respond(client)); }
                catch (RejectedExecutionException e) { client.close(); }
            } catch (IOException e) { if (!closed) close(); }
        }
    }

    private void respond(Socket client) {
        try (Socket c = client; DataInputStream in = new DataInputStream(new BufferedInputStream(c.getInputStream()));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(c.getOutputStream()))) {
            c.setSoTimeout(3500);
            if (!isLocal(c.getInetAddress())) return;
            if (in.readInt() != 0x53433130 || !code.equals(in.readUTF())) { out.writeBoolean(false); return; }
            int op = in.readUnsignedByte();
            if (op == 1 || op == 3) {
                String id = in.readUTF();
                if (id.length() != 36) { out.writeBoolean(false); return; }
                synchronized (this) {
                    if (op == 3) members.remove(id);
                    else if (members.size() < 20 || members.containsKey(id)) members.put(id, clock.getAsLong());
                }
                out.writeBoolean(true);
                if (op == 1) snapshot().write(out);
            } else if (op == 2) {
                int id = in.readInt();
                Track t;
                synchronized (this) { t = track; }
                if (t == null || t.id != id || t.file.length() > MAX_BYTES) { out.writeBoolean(false); return; }
                try (InputStream file = new FileInputStream(t.file)) {
                    out.writeBoolean(true); out.writeInt((int)t.file.length());
                    copy(file, out, t.file.length());
                }
            } else out.writeBoolean(false);
            out.flush();
        } catch (IOException ignored) { /* A peer may leave at any time. */ }
    }

    private void discover() {
        byte[] buf = new byte[32];
        while (!closed) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                udp.receive(p);
                String msg = new String(buf, 0, p.getLength(), java.nio.charset.StandardCharsets.US_ASCII);
                if (isLocal(p.getAddress()) && msg.equals("SC10:" + code)) {
                    byte[] reply = ("HERE:" + code).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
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
        byte[] bytes = new byte[16384];
        while (count > 0) {
            int n = in.read(bytes, 0, (int)Math.min(bytes.length, count));
            if (n < 0) throw new EOFException("Incomplete audio transfer");
            out.write(bytes, 0, n);
            count -= n;
        }
    }

    public void close() {
        closed = true;
        try { tcp.close(); } catch (IOException ignored) {}
        udp.close();
        workers.shutdownNow();
    }

    static final class Peer {
        final InetAddress address;
        final int port;
        final String code, id = UUID.randomUUID().toString();
        final SocketFactory sockets;
        Peer(InetAddress address, int port, String code) {
            this(address, port, code, SocketFactory.getDefault());
        }
        Peer(InetAddress address, int port, String code, SocketFactory sockets) {
            if (!isLocal(address) || !code.matches("[0-9]{6}")) throw new IllegalArgumentException("Invalid room invite");
            this.address = address; this.port = port; this.code = code; this.sockets = sockets;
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
            out.writeInt(0x53433130); out.writeUTF(code); out.writeByte(op);
        }
        State poll() throws IOException { return membership(1); }
        void leave() throws IOException { membership(3); }
        private State membership(int op) throws IOException {
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(s.getOutputStream());
                 DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()))) {
                header(out, op); out.writeUTF(id); out.flush();
                if (!in.readBoolean()) throw new IOException("Room code rejected");
                return op == 1 ? State.read(in) : null;
            }
        }
        void download(int track, File dest) throws IOException {
            try (Socket s = connect(); DataOutputStream out = new DataOutputStream(s.getOutputStream());
                 DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()))) {
                header(out, 2); out.writeInt(track); out.flush();
                if (!in.readBoolean()) throw new IOException("Track changed");
                int count = in.readInt();
                if (count <= 0 || count > MAX_BYTES) throw new IOException("Invalid file size");
                try (OutputStream file = new FileOutputStream(dest)) { copy(in, file, count); }
            } catch (IOException e) { dest.delete(); throw e; }
        }
    }

    interface BindDiscovery { void bind(DatagramSocket socket) throws IOException; }

    static InetAddress find(String code, Collection<InetAddress> targets, int port) throws IOException {
        return find(code, targets, port, socket -> {});
    }

    static InetAddress find(String code, Collection<InetAddress> targets, int port, BindDiscovery bind) throws IOException {
        byte[] request = ("SC10:" + code).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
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
                    String answer = new String(buf, 0, packet.getLength(), java.nio.charset.StandardCharsets.US_ASCII);
                    if (isLocal(packet.getAddress()) && answer.equals("HERE:" + code)) return packet.getAddress();
                } catch (SocketTimeoutException ignored) {}
            }
        }
        throw new IOException("Room not found. Join the host's Wi-Fi and try again.");
    }
}
