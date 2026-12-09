package dev.bladejava.internal.model;

import java.lang.System.Logger.Level;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/** Shared asynchronous and synchronous JSON POST sender for {@code BLADE_ALERT_URL}. */
public final class Alerts {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private Alerts() {}

    public static boolean send(URI url, Map<String, Object> json) {
        if (url == null) return false;
        try {
            var request = HttpRequest.newBuilder(url)
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JsonCodec.print(json), StandardCharsets.UTF_8))
                    .build();
            int status = HTTP.send(request, BodyHandlers.discarding()).statusCode();
            if (status < 300) return true;
            Logs.LOG.log(Level.WARNING, "BLADE_ALERT_URL answered {0}", status);
        } catch (Exception e) {
            Logs.LOG.log(Level.WARNING, "BLADE_ALERT_URL cannot be reached: {0}", String.valueOf(e));
        }
        return false;
    }

    public static void sendAsync(Optional<URI> url, Map<String, Object> json) {
        if (url == null || url.isEmpty()) return;
        URI target = url.get();
        Thread.ofVirtual().name("blade-alert").start(() -> send(target, json));
    }
}
