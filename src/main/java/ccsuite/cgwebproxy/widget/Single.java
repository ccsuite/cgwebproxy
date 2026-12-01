package ccsuite.cgwebproxy.widget;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** One card per user: the first process holds a loopback port; a second one connects, which makes the first show its card, and exits. */
final class Single {
    static final int PORT = 48987;
    static volatile Runnable onShow = () -> { };

    static boolean claim() {
        try {
            var server = new ServerSocket(PORT, 4, InetAddress.getLoopbackAddress());
            Thread.ofPlatform().daemon().name("cgw-single").start(() -> {
                try { while (true) { try (var s = server.accept()) { onShow.run(); } } } catch (IOException e) { /* closed at exit */ }
            });
            return true;
        } catch (IOException taken) {
            try (var s = new Socket(InetAddress.getLoopbackAddress(), PORT)) { /* the connection itself is the message */ } catch (IOException e) { /* nothing listening after all */ }
            return false;
        }
    }
}
