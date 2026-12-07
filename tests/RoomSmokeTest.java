package app.soundcircle.android;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public class RoomSmokeTest {
    static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        AtomicLong clock = new AtomicLong(10000);
        File audio = File.createTempFile("circle-host", ".wav"), guest = File.createTempFile("circle-guest", ".wav");
        byte[] bytes = new byte[92000];
        new Random(31).nextBytes(bytes);
        Files.write(audio.toPath(), bytes);
        try (Room room = new Room(clock::get, 0, 0)) {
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
        } finally { audio.delete();guest.delete(); }
        System.out.println("PASS: discovery, code check, join, transfer, scheduled start, pause, seek, leave and timeout");
    }
}
