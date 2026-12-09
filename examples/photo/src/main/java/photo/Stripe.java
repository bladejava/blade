package photo;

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
import java.util.Optional;
import java.util.stream.Collectors;

/** The two things we need from Stripe: a page to pay on, and the news that somebody did. Start with a test key, sk_test_... */
class Stripe {
    record StripeConfig(Secret key, Secret webhookSecret, String successUrl) implements Settings {}

    record Payment(String id, long person, int photos) {}

    record Page(String url) {}
    record Kind(String type) {}
    record Event(Data data) {}
    record Data(Session object) {}
    record Session(String id, String payment_status, Bought metadata) {} // named as Stripe names it
    record Bought(String person, String photos) {}

    /** False until somebody has filled in the settings on /blade. */
    boolean isConnected() {
        try {
            return Settings.get(StripeConfig.class) != null;
        } catch (RuntimeException notFilledIn) {
            return false;
        }
    }

    /** The address where this person pays for one pack. With the same key Stripe answers with the same page. */
    String checkout(long person, String key) throws IOException, InterruptedException {
        var config = Settings.get(StripeConfig.class);
        var shop = Settings.get(Photos.Shop.class);
        var form = Map.of(
                "mode", "payment",
                "metadata[person]", String.valueOf(person),
                "metadata[photos]", String.valueOf(shop.packPhotos()),
                "success_url", config.successUrl(),
                "line_items[0][quantity]", "1",
                "line_items[0][price_data][currency]", "usd",
                "line_items[0][price_data][unit_amount]", String.valueOf(shop.packCents()),
                "line_items[0][price_data][product_data][name]", shop.packPhotos() + " photos");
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

    /** What was paid for, or empty for other news. See https://docs.stripe.com/webhooks#verify-manually. */
    Optional<Payment> payment(Request request) {
        var config = Settings.get(StripeConfig.class);
        var signature = request.header("Stripe-Signature"); // t=1492774577,v1=5257a869...
        var time = part(signature, "t=");
        var expected = request.hmac(config.webhookSecret(), time + "." + request.body());
        boolean isOld = Long.parseLong(time) < Db.now().getEpochSecond() - 300;
        if (isOld || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), part(signature, "v1=").getBytes(StandardCharsets.UTF_8))) {
            throw new Problem("The signature is wrong");
        }
        if (!Json.read(request.body(), Kind.class).type().equals("checkout.session.completed")) return Optional.empty();
        var session = Json.read(request.body(), Event.class).data().object();
        return session.payment_status().equals("paid")
                ? Optional.of(new Payment(session.id(), Long.parseLong(session.metadata().person()), Integer.parseInt(session.metadata().photos())))
                : Optional.empty();
    }

    private static String part(String signature, String name) {
        for (var part : signature.split(",")) {
            if (part.startsWith(name)) return part.substring(name.length());
        }
        throw new Problem("The signature is wrong");
    }
}
