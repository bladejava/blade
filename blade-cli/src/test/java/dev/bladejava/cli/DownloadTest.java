package dev.bladejava.cli;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadTest {
    @TempDir
    Path dir;

    /** Takes the 30 seconds after which a quiet connection is given up. */
    @Test
    void aDownloadThatStopsInTheMiddleGoesOnWhereItStopped() throws Exception {
        var content = new byte[300_000];
        new Random(1).nextBytes(content);
        var whole = Files.write(dir.resolve("whole"), content);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            var range = exchange.getRequestHeaders().getFirst("Range");
            if (range == null) {
                exchange.sendResponseHeaders(200, content.length);
                exchange.getResponseBody().write(content, 0, 200_000);
                exchange.getResponseBody().flush();
                return; // and nothing more comes
            }
            int from = Integer.parseInt(range.replaceAll("\\D", ""));
            exchange.sendResponseHeaders(206, content.length - from);
            exchange.getResponseBody().write(Arrays.copyOfRange(content, from, content.length));
            exchange.close();
        });
        server.start();
        try {
            var target = dir.resolve("home").resolve("tool");
            Download.install(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/file"), Download.sha256(whole),
                    target, (file, into) -> Files.copy(file, into.resolve("file")), "");
            assertArrayEquals(content, Files.readAllBytes(target.resolve("file")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retriesTransientRateLimitAndSendsUserAgent() throws Exception {
        var content = "hello blade mirror".getBytes();
        var whole = Files.write(dir.resolve("small"), content);
        var attempts = new AtomicInteger();
        var ua = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            ua.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            if (attempts.incrementAndGet() <= 2) {
                exchange.sendResponseHeaders(429, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(200, content.length);
            exchange.getResponseBody().write(content);
            exchange.close();
        });
        server.start();
        try {
            var target = dir.resolve("home2").resolve("tool");
            Download.install(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/file"), Download.sha256(whole),
                    target, (file, into) -> Files.copy(file, into.resolve("file")), "");
            assertEquals(3, attempts.get());
            assertTrue(ua.get() != null && ua.get().startsWith("blade-cli/"), "User-Agent=" + ua.get());
            assertArrayEquals(content, Files.readAllBytes(target.resolve("file")));
        } finally {
            server.stop(0);
        }
    }
}
