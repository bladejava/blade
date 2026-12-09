package studio;

import dev.bladejava.Db;
import dev.bladejava.Json;
import dev.bladejava.Problem;
import dev.bladejava.Request;
import dev.bladejava.Secret;
import dev.bladejava.Settings;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.stream.Collectors;

/** The two things the studio needs from Stripe. */
class Stripe {
    record StripeConfig(Secret key, Secret webhookSecret, String successUrl) implements Settings {}

    record Page(String url) {}
    record Event(String type, Data data) {}
    record Data(Session object) {}
    record Session(String clientReferenceId) {}

    /** The address where the guest pays. With the same key Stripe answers with the same page. */
    String checkout(Bookings.Booking booking, String key) throws IOException, InterruptedException {
        var config = Settings.get(StripeConfig.class);
        var form = Map.of(
                "mode", "payment",
                "client_reference_id", String.valueOf(booking.id()),
                "success_url", config.successUrl(),
                "line_items[0][quantity]", "1",
                "line_items[0][price_data][currency]", "eur",
                "line_items[0][price_data][unit_amount]", booking.price().movePointRight(2).toBigIntegerExact().toString(),
                "line_items[0][price_data][product_data][name]", "Studio, " + booking.startsAt());
        var request = HttpRequest.newBuilder(URI.create("https://api.stripe.com/v1/checkout/sessions"))
                .header("Authorization", "Bearer " + config.key().value())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Idempotency-Key", key)
                .POST(BodyPublishers.ofString(form.entrySet().stream()
                        .map(field -> encode(field.getKey()) + "=" + encode(field.getValue())).collect(Collectors.joining("&"))));
        try (var http = HttpClient.newHttpClient()) {
            var response = http.send(request.build(), BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IOException("Stripe answered " + response.statusCode());
            return Json.read(response.body(), Page.class).url();
        }
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    /** The booking that was paid. See https://docs.stripe.com/webhooks#verify-manually. */
    long paidBooking(Request request) {
        var config = Settings.get(StripeConfig.class);
        var signature = request.header("Stripe-Signature"); // t=1492774577,v1=5257a869...
        var time = part(signature, "t=");
        var expected = request.hmac(config.webhookSecret(), time + "." + request.body());
        boolean isOld = Long.parseLong(time) < Db.now().getEpochSecond() - 300;
        if (isOld || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), part(signature, "v1=").getBytes(StandardCharsets.UTF_8))) {
            throw new Problem("The signature is wrong");
        }
        var event = Json.read(request.body(), Event.class);
        return event.type().equals("checkout.session.completed") ? Long.parseLong(event.data().object().clientReferenceId()) : 0;
    }

    private static String part(String signature, String name) {
        for (var part : signature.split(",")) {
            if (part.startsWith(name)) return part.substring(name.length());
        }
        throw new Problem("The signature is wrong");
    }
}
