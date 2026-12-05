package com.k2so.watcher.discovery;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Hostile or broken answers: never an exception, never a hang, never a wrong name. */
class PacketParsingTest {

    private static byte[] header(int flags, int qd, int an) {
        return new byte[]{0x12, 0x34, (byte) (flags >> 8), (byte) flags, 0, (byte) qd, (byte) (an >> 8), (byte) an, 0, 0, 0, 0};
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        int i = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, i, p.length);
            i += p.length;
        }
        return out;
    }

    @Test
    void selfPointingNameEndsInsteadOfLooping() {
        byte[] b = concat(header(0x8400, 0, 1), new byte[]{(byte) 0xC0, 0x0C, 0, 12, 0, 1, 0, 0, 0, 1, 0, 2, (byte) 0xC0, 0x18});
        assertTrue(MdnsNameProbe.parse(b, "1.0.0.127.in-addr.arpa").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> DnsWire.readName(new byte[]{(byte) 0xC0, 0x00}, 0));
    }

    @Test
    void pointerOrLabelPastTheEndIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> DnsWire.readName(new byte[]{(byte) 0xC0, 0x7F}, 0));
        assertThrows(IllegalArgumentException.class, () -> DnsWire.readName(new byte[]{5, 'a', 'b'}, 0));
        assertThrows(IllegalArgumentException.class, () -> DnsWire.skipName(new byte[]{9, 'a'}, 0));
    }

    @Test
    void hugeCountsWithAShortBodyEndQuickly() {
        byte[] b = header(0x8400, 0xFF, 0xFFFF);
        assertTrue(MdnsNameProbe.parse(b, "x").isEmpty());
        assertTrue(NetbiosNameProbe.parse(concat(header(0x8400, 0, 0xFFFF), new byte[]{0})).isEmpty());
    }

    @Test
    void queryInsteadOfAnswerIsIgnored() {
        byte[] b = concat(header(0x0000, 0, 1), new byte[]{0});
        assertTrue(MdnsNameProbe.parse(b, "x").isEmpty());
        assertTrue(NetbiosNameProbe.parse(b).isEmpty());
    }

    @Test
    void ptrForAnotherNameIsNotTheDeviceName() {
        byte[] ptr = concat(header(0x8400, 0, 1),
                new byte[]{8}, "_airplay".getBytes(), new byte[]{4}, "_tcp".getBytes(), new byte[]{5}, "local".getBytes(), new byte[]{0},
                new byte[]{0, 12, 0, 1, 0, 0, 0, 1, 0, 7, 5}, "spoof".getBytes(), new byte[]{0});
        assertEquals(Optional.empty(), MdnsNameProbe.parse(ptr, "54.30.40.10.in-addr.arpa"));
    }

    @Test
    void onlyIpLiteralsAreProbed() {
        assertTrue(new MdnsNameProbe(5353, 100).query("example.com").isEmpty());
        assertTrue(new NetbiosNameProbe(137, 100).query("example.com").isEmpty());
    }
}
