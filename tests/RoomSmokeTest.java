package app.soundcircle.android;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.SocketFactory;

public class RoomSmokeTest {
    static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    interface NetworkStep { void run() throws IOException; }

    static void rejected(NetworkStep step, String reason) throws IOException {
        try {
            step.run();
            throw new AssertionError("Incorrectly accepted: " + reason);
        } catch (IOException e) {
            expect(e.getMessage().contains(reason), "Expected " + reason + ", got " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        AtomicLong clock = new AtomicLong(10000);
        File audio = File.createTempFile("circle-host", ".wav"), guest = File.createTempFile("circle-guest", ".wav");
        File requests = Files.createTempDirectory("circle-requests").toFile();
        byte[] bytes = new byte[92000];
        new Random(31).nextBytes(bytes);
        Files.write(audio.toPath(), bytes);
        try (Room room = new Room(clock::get, 0, 0, requests)) {
            InetAddress loopback = InetAddress.getByName("127.0.0.1");
            expect(Room.find(room.code, Collections.singletonList(loopback), room.udp.getLocalPort()).equals(loopback), "UDP discovery");
            Room.Peer p = new Room.Peer(loopback, room.tcp.getLocalPort(), room.code);
            String wrong = room.code.equals("000000") ? "111111" : "000000";
            try {
                new Room.Peer(loopback,room.tcp.getLocalPort(),wrong).poll();
                throw new AssertionError("Wrong code was accepted");
            } catch (IOException expected) {}
            expect(p.poll().phones == 2 && p.poll().track == 0, "Join and membership");
            room.select("Night Drive", audio);
            Room.State selected = p.poll();
            expect(!selected.playing && selected.title.equals("Night Drive"), "Track metadata");
            p.download(selected.track, guest);
            expect(Arrays.equals(bytes, Files.readAllBytes(guest.toPath())), "Transfer integrity");
            room.toggle();
            Room.State playing = p.poll();
            expect(playing.start == 10900 && playing.at(10800)==0 && playing.at(11200)==300, "Scheduled shared clock");
            clock.set(11200);
            room.toggle();
            expect(p.poll().at(12500)==300 && !p.poll().playing, "Pause freezes playback");
            room.seek(1000);
            expect(p.poll().position==1000, "Seek updates the guest");
            p.leave();
            expect(room.snapshot().phones == 1, "Guest can leave");
            p.poll();
            clock.addAndGet(7000);
            expect(room.snapshot().phones == 1, "Stale listeners time out");
            expect(room.recentListeners().size() == 1, "Reconnect roster retains timed-out listener");

            // Locking permits the same listener to reconnect, but not a new ID with a known code.
            room.setLocked(true);
            Room.Peer fresh = new Room.Peer(loopback, room.tcp.getLocalPort(), room.code);
            rejected(fresh::poll, "Room is locked");
            rejected(() -> fresh.download(selected.track, guest), "Join the room first");
            rejected(() -> fresh.suggest("Unsolicited audio", audio), "Join the room first");
            Room.Peer reconnected = p.withSocketFactory(SocketFactory.getDefault());
            expect(reconnected.id.equals(p.id) && reconnected.poll().phones == 2, "Locked-room reconnect");
            room.setLocked(false);
            fresh.poll();

            // A queued track is available for preloading without changing what everyone hears.
            expect(room.enqueue("Encore", audio), "Can queue audio");
            Room.State withNext = p.poll();
            expect(withNext.track == selected.track && withNext.nextTrack != withNext.track &&
                    withNext.nextTitle.equals("Encore"), "Next-track metadata");
            List<Integer> transfer = new ArrayList<>();
            p.download(withNext.nextTrack, guest, transfer::add);
            expect(transfer.size() > 2 && transfer.get(transfer.size() - 1) == 100, "Transfer reports byte progress");
            expect(Arrays.equals(bytes, Files.readAllBytes(guest.toPath())), "Preload integrity");
            p.poll("First Listener", selected.track, 100, withNext.nextTrack, 100);
            fresh.poll("Second Listener", selected.track, 53, withNext.nextTrack, 100);
            expect(!room.allReady() && room.listeners().get(1).currentPercent == 53, "Readiness reflects transfer state");
            fresh.poll("Second Listener", selected.track, 100, withNext.nextTrack, 100);
            expect(room.allReady(), "Both listeners are ready");

            // Only the current delegated guest can control playback.
            expect(room.handoff(p.id), "Handoff succeeds for connected guest");
            expect(p.poll().controller.equals(p.id), "Delegated client recognizes itself");
            expect(fresh.poll().controller.equals("other"), "Controller identity private from other guests");
            rejected(() -> fresh.control("toggle", 0), "Only the current controller");
            p.control("toggle", 0);
            expect(room.snapshot().playing, "Guest can start playback");
            p.control("seek", 400);
            expect(room.snapshot().position == 400, "Guest can seek");
            p.control("next", 0);
            expect(room.snapshot().track == withNext.nextTrack && room.snapshot().playing, "Guest advances without pausing");
            room.handoff(null);
            rejected(() -> p.control("toggle", 0), "Only the current controller");

            // Speaker tests use the host clock and optionally target just one phone.
            room.testSpeakers(p.id);
            Room.State test = p.poll();
            expect(test.testAt > clock.get() && test.testTarget.equals(p.id), "Targeted sync marker");
            expect(fresh.poll().testTarget.equals("other"), "Other guests ignore targeted tests");
            room.testSpeakers();
            expect(fresh.poll().testAt > test.testAt && fresh.poll().testTarget.isEmpty(), "All-speaker test marker");
            room.testSpeakers("host");
            expect(room.snapshot().testTarget.equals("host") && p.poll().testTarget.equals("host"), "Host-only test");

            // Guest audio is stored privately, reviewed and only exposed after host approval.
            p.suggest("Guest song", audio);
            Room.Request suggestion = room.requests().get(0);
            expect(suggestion.memberId.equals(p.id) && suggestion.title.equals("Guest song"), "Guest song request");
            expect(room.snapshot().nextTrack == 0, "Request approval required");
            expect(room.approve(suggestion.id) && room.requests().isEmpty(), "Host approves request");
            Room.State approved = p.poll();
            expect(approved.nextTitle.equals("Guest song"), "Approved song is queued");
            p.download(approved.nextTrack, guest);
            expect(Arrays.equals(bytes, Files.readAllBytes(guest.toPath())), "Requested song transfer");
            p.suggest("Dismiss this", audio);
            room.reject(room.requests().get(0).id);
            expect(room.requests().isEmpty() && requests.list().length == 1, "Reject deletes uploaded file");

            try (Socket older = new Socket(loopback, room.tcp.getLocalPort());
                 DataOutputStream out = new DataOutputStream(older.getOutputStream());
                 DataInputStream in = new DataInputStream(older.getInputStream())) {
                older.setSoTimeout(2500);
                out.writeInt(0x53433130);
                out.flush();
                expect(!in.readBoolean() && in.readUTF().contains("Update Sound Circle"), "Old protocol gets update response");
            }
        } finally {
            audio.delete(); guest.delete();
            expect(requests.list().length == 0, "Room close deletes request cache");
            requests.delete();
        }
        System.out.println("PASS: room basics, locking and reconnect, preloading and transfer readiness, control handoff, speaker test, reviewed song requests, and version mismatch");
    }
}
