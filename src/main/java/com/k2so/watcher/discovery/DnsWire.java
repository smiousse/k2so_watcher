package com.k2so.watcher.discovery;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.concurrent.ThreadLocalRandom;

/** Small helpers shared by the mDNS and NetBIOS probes: one UDP exchange, DNS names. */
final class DnsWire {

    private static final Pattern IPV4 = Pattern.compile("(\\d{1,3}\\.){3}\\d{1,3}");

    private DnsWire() {
    }

    /** Only IP literals are probed: never a DNS lookup for some other string. */
    static boolean isIpv4(String ip) {
        return ip != null && IPV4.matcher(ip).matches();
    }

    /** True when the QR bit says the packet is an answer, not a query. */
    static boolean isResponse(byte[] b) {
        return b.length >= 12 && (u16(b, 2) & 0x8000) != 0;
    }

    static int newId() {
        return ThreadLocalRandom.current().nextInt(1, 0xFFFF);
    }

    static void u16(ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    static int u16(byte[] b, int pos) {
        if (pos + 1 >= b.length) {
            throw new IllegalArgumentException("truncated");
        }
        return ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
    }

    /** Sends {@code request} and returns the first answer carrying the same id, if any before the timeout. */
    static Optional<byte[]> exchange(String ip, int port, int timeoutMs, byte[] request) throws IOException {
        InetAddress target = InetAddress.getByName(ip);
        int id = u16(request, 0);
        long deadline = System.currentTimeMillis() + timeoutMs;
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.send(new DatagramPacket(request, request.length, target, port));
            byte[] buf = new byte[1500];
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return Optional.empty();
                }
                socket.setSoTimeout((int) left);
                DatagramPacket in = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(in);
                } catch (SocketTimeoutException e) {
                    return Optional.empty();
                }
                // only an answer from the device's own address and port, carrying our id
                if (in.getAddress().equals(target) && in.getPort() == port && in.getLength() >= 12 && u16(buf, 0) == id) {
                    return Optional.of(Arrays.copyOf(buf, in.getLength()));
                }
            }
        }
    }

    /** Position just after the (possibly compressed) name starting at {@code pos}. */
    static int skipName(byte[] b, int pos) {
        while (true) {
            if (pos >= b.length) {
                throw new IllegalArgumentException("truncated name");
            }
            int len = b[pos] & 0xFF;
            if ((len & 0xC0) == 0xC0) {
                return pos + 2;
            }
            if (len == 0) {
                return pos + 1;
            }
            pos += 1 + len;
        }
    }

    /** Reads a DNS name, following compression pointers (bounded, so a loop cannot hang). */
    static String readName(byte[] b, int pos) {
        StringBuilder name = new StringBuilder();
        for (int jumps = 0; jumps < 32; ) {
            if (pos >= b.length) {
                throw new IllegalArgumentException("truncated name");
            }
            int len = b[pos] & 0xFF;
            if ((len & 0xC0) == 0xC0) {
                pos = u16(b, pos) & 0x3FFF;
                jumps++;
                continue;
            }
            if (len == 0) {
                return name.toString();
            }
            if (pos + 1 + len > b.length) {
                throw new IllegalArgumentException("truncated label");
            }
            if (name.length() > 0) {
                name.append('.');
            }
            name.append(new String(b, pos + 1, len, StandardCharsets.UTF_8));
            pos += 1 + len;
        }
        throw new IllegalArgumentException("name pointer loop");
    }
}
