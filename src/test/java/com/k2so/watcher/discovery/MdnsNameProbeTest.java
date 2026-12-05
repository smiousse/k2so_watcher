package com.k2so.watcher.discovery;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class MdnsNameProbeTest {

    private static void labels(ByteArrayOutputStream out, String name) {
        for (String l : name.split("\\.")) {
            byte[] b = l.getBytes(StandardCharsets.UTF_8);
            out.write(b.length);
            out.writeBytes(b);
        }
        out.write(0);
    }

    /** Copies the question and answers it with a PTR record pointing at {@code target}. */
    static byte[] ptrAnswer(byte[] req, String target) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(req[0]);
        out.write(req[1]);
        out.writeBytes(new byte[]{(byte) 0x84, 0, 0, 1, 0, 1, 0, 0, 0, 0}); // response, 1 question, 1 answer
        out.write(req, 12, req.length - 12);                                // question as asked
        out.writeBytes(new byte[]{(byte) 0xC0, 0x0C, 0, 12, (byte) 0x80, 1, 0, 0, 0, 120}); // ptr to question, PTR, IN, ttl
        ByteArrayOutputStream rdata = new ByteArrayOutputStream();
        labels(rdata, target);
        out.write(0);
        out.write(rdata.size());
        out.writeBytes(rdata.toByteArray());
        return out.toByteArray();
    }

    @Test
    void asksForTheReverseNameAndReturnsItWithoutLocal() throws Exception {
        try (FakeUdpResponder ha = new FakeUdpResponder(req -> ptrAnswer(req, "Marcels-iPhone.local"))) {
            MdnsNameProbe probe = new MdnsNameProbe(ha.port(), 1000);

            Optional<String> name = probe.query("127.0.0.1");

            assertEquals(Optional.of("Marcels-iPhone"), name);
            String asked = new String(ha.lastRequest, StandardCharsets.ISO_8859_1);
            assertTrue(asked.contains("in-addr"), "PTR question for 1.0.0.127.in-addr.arpa");
        }
    }

    @Test
    void silenceOrGarbageGivesNothing() throws Exception {
        try (FakeUdpResponder quiet = new FakeUdpResponder(req -> null)) {
            assertTrue(new MdnsNameProbe(quiet.port(), 300).query("127.0.0.1").isEmpty());
        }
        try (FakeUdpResponder junk = new FakeUdpResponder(req -> new byte[]{1, 2, 3})) {
            assertTrue(new MdnsNameProbe(junk.port(), 1000).query("127.0.0.1").isEmpty());
        }
    }

    @Test
    void answerWithAnotherIdIsIgnored() throws Exception {
        try (FakeUdpResponder wrong = new FakeUdpResponder(req -> {
            byte[] a = ptrAnswer(req, "spoof.local");
            a[0] ^= 0x55;
            return a;
        })) {
            assertTrue(new MdnsNameProbe(wrong.port(), 500).query("127.0.0.1").isEmpty());
        }
    }
}
