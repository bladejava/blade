package studio;

import dev.bladejava.Blade;
import dev.bladejava.Json;
import dev.bladejava.Request;
import dev.bladejava.Secret;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookingsTest {
    static class FalseStripe extends Stripe {
        @Override
        String checkout(Bookings.Booking booking, String key) {
            return "https://pay.example/" + booking.id();
        }

        @Override
        long paidBooking(Request request) {
            return Long.parseLong(request.body());
        }
    }

    record Reply(int status, String body) {}

    private final Blade blade = Blade.run(
            new Bookings(new FalseStripe()),
            new Stripe.StripeConfig(new Secret("sk_test_studio"), new Secret("whsec_test_studio"), "http://127.0.0.1"));
    private final String studio = blade.signIn("Studio"); // the first user is the admin
    private final String ann = blade.signIn("Ann");
    private final String bob = blade.signIn("Bob");

    @BeforeEach
    void addSlots() {
        for (int day = 10; day < 14; day++) {
            assertEquals(200, post(studio, "addSlot", "{\"startsAt\":\"" + Instant.now().plus(Duration.ofDays(day)) + "\",\"price\":\"80.00\"}").status());
        }
    }

    @AfterEach
    void close() {
        blade.close();
    }

    @Test
    void aGuestAsksTheStudioAcceptsAndTheGuestPays() {
        assertEquals(202, book(ann, 1).status());
        assertEquals(new Reply(409, "{\"error\":\"This slot is taken.\",\"code\":\"slot_taken\"}"), book(bob, 1));
        blade.answer(true);
        assertEquals("\"TO_PAY\"", book(ann, 1).body());
        assertEquals("TO_PAY https://pay.example/1", booking(ann));
        assertEquals(204, post("", "paid", "1").status());
        assertEquals("PAID https://pay.example/1", booking(ann));
        blade.advance(Duration.ofDays(2));
        assertEquals("PAID https://pay.example/1", booking(ann));
    }

    @Test
    void aSlotIsFreeAgainWhenTheStudioDeclinesOrNobodyPays() {
        book(ann, 1);
        blade.answer(false);
        assertEquals("\"DECLINED\"", book(ann, 1).body());

        assertEquals(202, book(bob, 1).status());
        blade.answer(true);
        blade.advance(Duration.ofHours(25));
        assertEquals("EXPIRED https://pay.example/2", booking(bob));
        assertTrue(get("", "slots").contains("\"id\":1,"));

        post("", "paid", "2"); // a payment that came too late
        assertEquals("REFUND https://pay.example/2", booking(bob));
    }

    @Test
    void aGuestHoldsAtMostThreeSlots() {
        for (int slot = 1; slot <= 3; slot++) assertEquals(202, book(ann, slot).status());
        assertEquals(new Reply(409, "{\"error\":\"You already hold three slots.\",\"code\":\"too_many_held\"}"), book(ann, 4));
    }

    @Test
    void aRealStripeWebhookWithSnakeCasePayloadMarksTheBookingPaid() throws Exception {
        var webhookSecret = "whsec_real_snake_test";
        // Uses the real Stripe.paidBooking(Request) — only checkout is stubbed.
        var realWebhookStripe = new Stripe() {
            @Override
            String checkout(Bookings.Booking booking, String key) {
                return "https://pay.example/" + booking.id();
            }
        };
        try (var realBlade = Blade.run(
                new Bookings(realWebhookStripe),
                new Stripe.StripeConfig(new Secret("sk_test_studio"), new Secret(webhookSecret), "http://127.0.0.1"))) {
            var admin = realBlade.signIn("Studio");
            var guest = realBlade.signIn("Ann");
            var addSlot = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + realBlade.port() + "/api/bookings/addSlot"))
                    .header("Authorization", "Bearer " + admin)
                    .header("Content-Type", "application/json")
                    .POST(BodyPublishers.ofString("{\"startsAt\":\"" + Instant.now().plus(Duration.ofDays(10)) + "\",\"price\":\"80.00\"}")));
            assertEquals(200, addSlot.status());

            var ask = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + realBlade.port() + "/api/bookings/book"))
                    .header("Authorization", "Bearer " + guest)
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", "stripe-snake-1")
                    .POST(BodyPublishers.ofString("{\"slot\":1}")));
            assertEquals(202, ask.status());
            realBlade.answer(true);

            // Real Stripe checkout.session.completed webhook payload using snake_case fields
            String payload = """
                    {
                      "id": "evt_1TestSnakeCase",
                      "object": "event",
                      "type": "checkout.session.completed",
                      "data": {
                        "object": {
                          "id": "cs_test_123",
                          "client_reference_id": "1",
                          "payment_intent": "pi_3SnakeTest",
                          "payment_status": "paid"
                        }
                      }
                    }""";
            long ts = Instant.now().getEpochSecond();
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(webhookSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            String sig = java.util.HexFormat.of().formatHex(mac.doFinal((ts + "." + payload).getBytes(java.nio.charset.StandardCharsets.UTF_8)));

            // Bad signature is refused
            var bad = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + realBlade.port() + "/api/bookings/paid"))
                    .header("Stripe-Signature", "t=" + ts + ",v1=0000")
                    .POST(BodyPublishers.ofString(payload)));
            assertEquals(400, bad.status(), bad.body());

            // Valid Stripe signature + snake_case payload marks booking PAID
            var ok = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + realBlade.port() + "/api/bookings/paid"))
                    .header("Stripe-Signature", "t=" + ts + ",v1=" + sig)
                    .POST(BodyPublishers.ofString(payload)));
            assertEquals(204, ok.status(), ok.body());

            var bookingsJson = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + realBlade.port() + "/api/bookings/bookings"))
                    .header("Authorization", "Bearer " + guest).GET()).body();
            assertTrue(bookingsJson.contains("\"status\":\"PAID\""), bookingsJson);
        }
    }

    private Reply book(String token, int slot) {
        return post(token, "book", "{\"slot\":" + slot + "}");
    }

    /** The newest one. */
    private String booking(String token) {
        var newest = get(token, "bookings").replaceFirst("\\[(\\{.*?}).*", "$1");
        var booking = Json.read(newest, Bookings.Booking.class);
        return booking.status() + " " + booking.payUrl().orElse("");
    }

    private String get(String token, String action) {
        return send(request(token, action).GET()).body();
    }

    /** With the body as the key, so that the same call again asks for the first one's result. */
    private Reply post(String token, String action, String json) {
        return send(request(token, action).header("Content-Type", "application/json").header("Idempotency-Key", json).POST(BodyPublishers.ofString(json)));
    }

    private HttpRequest.Builder request(String token, String action) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + blade.port() + "/api/bookings/" + action));
        return token.isEmpty() ? request : request.header("Authorization", "Bearer " + token);
    }

    private static Reply send(HttpRequest.Builder request) {
        try (var http = HttpClient.newHttpClient()) {
            var response = http.send(request.build(), BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
