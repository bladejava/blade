package photo;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The real program with the real model, killed with -9 while it works. Needs data/ormbg.onnx, which the program downloads at its first photo. */
class KillTest {
    private final String server = System.getenv("DATABASE_URL"); // postgres://user:password@host:port/name
    private final URI database = URI.create(server);
    private final String name = "photo_kill_" + UUID.randomUUID().toString().substring(0, 8);
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void aPhotoIsFinishedAndChargedOnceWhenTheServerIsKilledWhileItWorks() throws Exception {
        assumeTrue(Files.exists(Path.of("data", "ormbg.onnx")), "The model is not here");
        try (var admin = connect(database.getPath().substring(1))) {
            run(admin, "create database " + name);
            try (var tables = connect(name)) {
                for (int millis : new int[] {0, 400, 900}) killAfter(millis, tables);
            } finally {
                run(admin, "drop database " + name + " with (force)");
            }
        }
    }

    private void killAfter(int millis, Connection tables) throws Exception {
        int port = freePort();
        var program = start(port);
        try {
            var url = "http://127.0.0.1:" + port;
            while (!isUp(url)) Thread.sleep(50);
            var guest = http.send(HttpRequest.newBuilder(URI.create(url + "/api/photos/account")).build(), BodyHandlers.discarding())
                    .headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
            var upload = http.send(post(url + "/api/blade/files", guest).header("Content-Type", "image/jpeg")
                    .POST(BodyPublishers.ofFile(Path.of("web", "public", "samples", "dog.jpg"))).build(), BodyHandlers.ofString()).body();
            var id = upload.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
            int charged = number(tables, "select count(*) from credit");
            http.sendAsync(post(url + "/api/photos/removeBackground", guest).header("Content-Type", "application/json")
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .POST(BodyPublishers.ofString("{\"photo\":\"" + id + "\"}")).build(), BodyHandlers.discarding());
            while (number(tables, "select count(*) from credit") == charged) Thread.sleep(5);
            Thread.sleep(millis);
            program.destroyForcibly().waitFor();
            assertEquals(1, number(tables, "select count(*) from photo where cutout is null"), "It was killed too late to prove anything");
            System.out.printf("kill -9  %3d ms after the charge, photo not finished%n", millis);

            long killed = System.nanoTime();
            program = start(port);
            while (number(tables, "select count(*) from photo where cutout is null") > 0) Thread.sleep(50);
            System.out.printf("restart  photo finished after %d s, charged %d time%n", (System.nanoTime() - killed) / 1_000_000_000,
                    number(tables, "select count(*) from credit") - charged);
            assertEquals(charged + 1, number(tables, "select count(*) from credit"));
        } finally {
            program.destroyForcibly().waitFor();
        }
    }

    private Process start(int port) throws IOException {
        var java = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "--enable-native-access=ALL-UNNAMED",
                "-cp", System.getProperty("java.class.path"), "dev.bladejava.Blade").redirectErrorStream(true)
                .redirectOutput(Path.of("target", "kill.log").toFile());
        java.environment().put("DATABASE_URL", server.substring(0, server.lastIndexOf('/') + 1) + name);
        java.environment().put("PORT", String.valueOf(port));
        return java.start();
    }

    private boolean isUp(String url) throws InterruptedException {
        try {
            return http.send(HttpRequest.newBuilder(URI.create(url + "/health")).build(), BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException e) {
            return false;
        }
    }

    private static HttpRequest.Builder post(String url, String cookie) {
        var uri = URI.create(url);
        return HttpRequest.newBuilder(uri).header("Origin", "http://" + uri.getAuthority()).header("Cookie", cookie);
    }

    private static int freePort() throws IOException {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private Connection connect(String name) throws SQLException {
        var login = database.getUserInfo().split(":", 2);
        return DriverManager.getConnection("jdbc:postgresql://" + database.getHost() + ":" + database.getPort() + "/" + name, login[0], login[1]);
    }

    private static void run(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int number(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        } catch (SQLException e) {
            if (e.getSQLState().equals("42P01")) return 0; // the program has not made its tables yet
            throw e;
        }
    }
}
