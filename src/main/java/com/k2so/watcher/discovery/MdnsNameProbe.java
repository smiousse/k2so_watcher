package com.k2so.watcher.discovery;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Asks a device for its name with a unicast mDNS reverse lookup
 * ({@code PTR d.c.b.a.in-addr.arpa}) sent straight to its port 5353. Apple devices,
 * printers, Chromecasts and many smart-home devices answer, across VLANs too.
 */
public class MdnsNameProbe {

    private static final int PTR = 12;

    private final int port;
    private final int timeoutMs;

    public MdnsNameProbe(int port, int timeoutMs) {
        this.port = port;
        this.timeoutMs = timeoutMs;
    }

    public Optional<String> query(String ip) {
        if (!DnsWire.isIpv4(ip)) {
            return Optional.empty();
        }
        String[] o = ip.split("\\.");
        String question = o[3] + "." + o[2] + "." + o[1] + "." + o[0] + ".in-addr.arpa";
        try {
            return DnsWire.exchange(ip, port, timeoutMs, request(question)).flatMap(b -> parse(b, question));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static byte[] request(String qname) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DnsWire.u16(out, DnsWire.newId());
        DnsWire.u16(out, 0);       // standard query
        DnsWire.u16(out, 1);       // one question
        out.writeBytes(new byte[6]);
        for (String label : qname.split("\\.")) {
            byte[] b = label.getBytes(StandardCharsets.US_ASCII);
            out.write(b.length);
            out.writeBytes(b);
        }
        out.write(0);
        DnsWire.u16(out, PTR);
        DnsWire.u16(out, 1);       // IN
        return out.toByteArray();
    }

    /** The PTR answer for {@code question}; anything malformed or unrelated gives nothing. */
    static Optional<String> parse(byte[] b, String question) {
        try {
            if (!DnsWire.isResponse(b)) {
                return Optional.empty();
            }
            int questions = DnsWire.u16(b, 4);
            int answers = DnsWire.u16(b, 6);
            int pos = 12;
            for (int i = 0; i < questions; i++) {
                pos = DnsWire.skipName(b, pos) + 4;
            }
            for (int i = 0; i < answers; i++) {
                String owner = DnsWire.readName(b, pos);
                pos = DnsWire.skipName(b, pos);
                int type = DnsWire.u16(b, pos);
                int rdLength = DnsWire.u16(b, pos + 8);
                int rdata = pos + 10;
                if (type == PTR && owner.equalsIgnoreCase(question)) {
                    String name = DnsWire.readName(b, rdata);
                    return Optional.of(name.replaceFirst("\\.?local\\.?$", "")).filter(s -> !s.isBlank());
                }
                pos = rdata + rdLength;
            }
            return Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
