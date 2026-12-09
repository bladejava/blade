# Accept payments with Stripe

Take a payment with Stripe’s own page, and hear about it through a webhook. No library needed.

## Create a checkout session and verify webhooks

This class fits the [booking](booking.md) example:

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.*;
import static java.nio.charset.StandardCharsets.UTF_8;

class Stripe {
    record Pay(Secret key, Secret webhook, String site) implements Settings {}
    record Checkout(String url) {}
    record Event(String type, Data data) {}
    record Data(Session object) {}
    record Session(String client_reference_id, String payment_status) {}

    final HttpClient http = HttpClient.newHttpClient();

    String checkout(Bookings.Booking booking, String key) throws IOException, InterruptedException {
        var pay = Settings.get(Pay.class);
        var form = Map.of(
            "mode", "payment",
            "client_reference_id", "" + booking.id(),
            "success_url", pay.site() + "/bookings",
            "line_items[0][quantity]", "1",
            "line_items[0][price_data][currency]", "eur",
            "line_items[0][price_data][unit_amount]", booking.price().movePointRight(2).toBigInteger().toString(),
            "line_items[0][price_data][product_data][name]", "Booking " + booking.id());
        var request = HttpRequest.newBuilder(URI.create("https://api.stripe.com/v1/checkout/sessions"))
            .header("Authorization", "Bearer " + pay.key().value())
            .header("Idempotency-Key", key)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), UTF_8) + "=" + URLEncoder.encode(e.getValue(), UTF_8))
                .collect(Collectors.joining("&")))).build();
        var answer = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() != 200) throw new IOException("Stripe answered " + answer.statusCode());
        return Json.read(answer.body(), Checkout.class).url();
    }

    long paidBooking(Request request) {
        var parts = Arrays.asList(request.header("Stripe-Signature").split(","));
        var time = parts.stream().filter(p -> p.startsWith("t=")).findFirst().orElse("t=0").substring(2);
        var right = request.hmac(Settings.get(Pay.class).webhook(), time + "." + request.body());
        if (parts.stream().noneMatch(p -> MessageDigest.isEqual(p.getBytes(UTF_8), ("v1=" + right).getBytes(UTF_8))) || Long.parseLong(time) < Db.now().getEpochSecond() - 300)
            throw new Problem("Wrong signature.");
        var event = Json.read(request.body(), Event.class);
        if (!event.type().equals("checkout.session.completed") || !event.data().object().payment_status().equals("paid"))
            throw new Problem("Only paid checkouts.");
        return Long.parseLong(event.data().object().client_reference_id());
    }
}
```

## Configure Stripe keys on /blade

1. On `/blade`, fill in the form `Pay`: the secret key from Stripe, and your address without a slash at the end.
2. In Stripe, add a webhook to `https://your-address/api/bookings/paid` with the one event `checkout.session.completed`.
3. Put its signing secret into `webhook` in the same form.

Use Stripe’s test keys first.

## Why checkout uses retry with job.key()

Stripe ignores a second call with the same `Idempotency-Key`, so `job.retry(stripe::checkout, booking, job.key())` never makes two.

## Limits

- Stripe forgets a key after at least 24 hours. A `retry` is tried for a few minutes, so that is enough; a job you retry by hand days later may make a second page.
- Currencies without cents, such as yen, need no `movePointRight`.
- Ways to pay that take days send another event, `checkout.session.async_payment_succeeded`.

## Next steps

- [Build a booking app with payments](booking.md)
- [Webhooks and custom paths](webhooks.md)
- [Job steps (save, retry, once)](steps.md)
- [Runtime settings](settings.md)
