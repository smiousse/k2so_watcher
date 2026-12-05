package com.k2so.watcher.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.function.Function;

/** Answers one UDP request on 127.0.0.1 with bytes built from the request. */
final class FakeUdpResponder implements AutoCloseable {

    private final DatagramSocket socket;
    private final Thread thread;
    volatile byte[] lastRequest;

    FakeUdpResponder(Function<byte[], byte[]> answer) throws IOException {
        socket = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        thread = new Thread(() -> {
            try {
                byte[] buf = new byte[1500];
                DatagramPacket in = new DatagramPacket(buf, buf.length);
                socket.receive(in);
                byte[] req = java.util.Arrays.copyOf(in.getData(), in.getLength());
                lastRequest = req;
                byte[] out = answer.apply(req);
                if (out != null) {
                    socket.send(new DatagramPacket(out, out.length, in.getSocketAddress()));
                }
            } catch (IOException ignored) {
                // closed
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    @Override
    public void close() {
        socket.close();
    }
}
