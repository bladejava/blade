# 用 Stripe 收款

用 Stripe 的付款页收钱，付完由 Webhook 通知。不需要额外的库。

## 发起结账并验证 Webhook 签名

这个类配合[预约](booking.md)示例使用：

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

## 在 /blade 配置 Stripe 密钥

1. 在 `/blade` 填 `Pay` 表单：Stripe 的 secret key，和你的网址，结尾不带斜杠。
2. 在 Stripe 加一个 Webhook，地址 `https://你的网址/api/bookings/paid`，只选 `checkout.session.completed`。
3. 把它的 signing secret 填进同一张表单的 `webhook`。

先用 Stripe 的测试密钥。

## 为什么用 retry 加 job.key()

同一个 `Idempotency-Key` 再来一次，Stripe 会忽略，所以 `job.retry(stripe::checkout, booking, job.key())` 不会建出两个付款页。

## 限制

- Stripe 的 key 至少保留 24 小时。`retry` 只会试几分钟，够用；隔几天再手动重试，可能会多建一个付款页。
- 日元这类没有分的货币，不用 `movePointRight`。
- 要几天才到账的付款方式，通知的是另一个事件 `checkout.session.async_payment_succeeded`。

## 继续阅读

- [做一个带付款的预约应用](booking.md)
- [Webhook 和自定义路径](webhooks.md)
- [任务步骤（save、retry、once）](steps.md)
- [运行时设置](settings.md)
