package com.k2so.watcher.discovery;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Asks a Windows (or Samba) machine for its name with a NetBIOS node status request
 * (NBSTAT) to UDP port 137, and returns its unique workstation name.
 */
public class NetbiosNameProbe {

    private static final int NBSTAT = 0x21;

    private final int port;
    private final int timeoutMs;

    public NetbiosNameProbe(int port, int timeoutMs) {
        this.port = port;
        this.timeoutMs = timeoutMs;
    }

    public Optional<String> query(String ip) {
        if (!DnsWire.isIpv4(ip)) {
            return Optional.empty();
        }
        try {
            return DnsWire.exchange(ip, port, timeoutMs, request()).flatMap(NetbiosNameProbe::parse);
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static byte[] request() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DnsWire.u16(out, DnsWire.newId());
        DnsWire.u16(out, 0);
        DnsWire.u16(out, 1);
        out.writeBytes(new byte[6]);
        byte[] wildcard = new byte[16];
        wildcard[0] = '*';
        out.write(32);
        for (byte c : wildcard) {                 // first-level encoding: each nibble as 'A'..'P'
            out.write('A' + ((c >> 4) & 0x0F));
            out.write('A' + (c & 0x0F));
        }
        out.write(0);
        DnsWire.u16(out, NBSTAT);
        DnsWire.u16(out, 1);
        return out.toByteArray();
    }

    /** The unique workstation name from a node status answer; anything malformed gives nothing. */
    static Optional<String> parse(byte[] b) {
        try {
            return parseUnchecked(b);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<String> parseUnchecked(byte[] b) {
        if (!DnsWire.isResponse(b) || DnsWire.u16(b, 6) < 1) {
            return Optional.empty();
        }
        int pos = DnsWire.skipName(b, 12);
        if (DnsWire.u16(b, pos) != NBSTAT) {
            return Optional.empty();
        }
        pos += 10;                                // type, class, ttl, rdlength
        if (pos >= b.length) {
            return Optional.empty();
        }
        int count = b[pos++] & 0xFF;
        for (int i = 0; i < count && pos + 18 <= b.length; i++, pos += 18) {
            int suffix = b[pos + 15] & 0xFF;
            int flags = DnsWire.u16(b, pos + 16);
            boolean group = (flags & 0x8000) != 0;
            if (suffix == 0x00 && !group) {
                String name = new String(b, pos, 15, StandardCharsets.US_ASCII).trim();
                return name.isEmpty() ? Optional.empty() : Optional.of(name);
            }
        }
        return Optional.empty();
    }
}
