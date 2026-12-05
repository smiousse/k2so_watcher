package com.k2so.watcher.discovery;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class NetbiosNameProbeTest {

    private static void name(ByteArrayOutputStream out, String n, int suffix, int flags) {
        byte[] b = String.format("%-15s", n).getBytes(StandardCharsets.US_ASCII);
        out.writeBytes(b);
        out.write(suffix);
        out.write(flags >> 8);
        out.write(flags & 0xFF);
    }

    /** NBSTAT answer listing a group name first, then the workstation name. */
    static byte[] nbstatAnswer(byte[] req) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(req[0]);
        out.write(req[1]);
        out.writeBytes(new byte[]{(byte) 0x84, 0, 0, 0, 0, 1, 0, 0, 0, 0});
        out.write(req, 12, 34);                                  // the encoded '*' name
        out.writeBytes(new byte[]{0, 0x21, 0, 1, 0, 0, 0, 0});    // NBSTAT, IN, ttl 0
        ByteArrayOutputStream rdata = new ByteArrayOutputStream();
        rdata.write(3);
        name(rdata, "WORKGROUP", 0x00, 0x8400);                   // group
        name(rdata, "PC-MARCEL", 0x00, 0x0400);                   // workstation
        name(rdata, "PC-MARCEL", 0x20, 0x0400);                   // file server
        rdata.writeBytes(new byte[6]);                            // MAC
        out.write(rdata.size() >> 8);
        out.write(rdata.size() & 0xFF);
        out.writeBytes(rdata.toByteArray());
        return out.toByteArray();
    }

    @Test
    void returnsTheWorkstationNameNotTheGroup() throws Exception {
        try (FakeUdpResponder pc = new FakeUdpResponder(NetbiosNameProbeTest::nbstatAnswer)) {
            NetbiosNameProbe probe = new NetbiosNameProbe(pc.port(), 1000);

            assertEquals(Optional.of("PC-MARCEL"), probe.query("127.0.0.1"));
            assertEquals(0x21, pc.lastRequest[12 + 34 + 1], "asks for NBSTAT");
        }
    }

    @Test
    void silenceOrShortAnswerGivesNothing() throws Exception {
        try (FakeUdpResponder quiet = new FakeUdpResponder(req -> null)) {
            assertTrue(new NetbiosNameProbe(quiet.port(), 300).query("127.0.0.1").isEmpty());
        }
        try (FakeUdpResponder junk = new FakeUdpResponder(req -> new byte[]{req[0], req[1], 0, 0})) {
            assertTrue(new NetbiosNameProbe(junk.port(), 1000).query("127.0.0.1").isEmpty());
        }
    }
}
