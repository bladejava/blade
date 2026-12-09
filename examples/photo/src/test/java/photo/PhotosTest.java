package photo;

import dev.bladejava.Blade;
import dev.bladejava.Problem;
import dev.bladejava.Secret;
import dev.bladejava.Upload;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PhotosTest {
    static class FalseModel extends Model {
        @Override
        Upload removeBackground(Upload photo) {
            return Upload.of("cutout.png", "image/png", photo.bytes());
        }
    }

    private final Blade blade = Blade.run(new Photos(new FalseModel(), new Stripe()), new Photos.Shop(2, 20, 500),
            new Stripe.StripeConfig(new Secret("sk_test_photo"), new Secret("whsec_test_photo"), "http://127.0.0.1"));
    private final String owner = blade.signIn("Owner"); // the first user is the admin
    private final String ann = blade.signIn("Ann");

    @AfterEach
    void close() {
        blade.close();
    }

    @Test
    void theFirstPhotosAreFreeAndThenPeoplePay() throws Exception {
        blade.as(ann).call(Photos::removeBackground, photo());
        assertEquals(1, left());
        blade.as(ann).call(Photos::removeBackground, photo());
        assertEquals(0, left());
        assertThrows(Problem.class, () -> blade.as(ann).call(Photos::removeBackground, photo()));

        var news = paymentBy(2);
        assertEquals(204, tell(news, sign(news)));
        assertEquals(204, tell(news, sign(news))); // Stripe says it twice
        assertEquals(20, left());
    }

    @Test
    void aPaymentNobodySignedIsRefused() throws Exception {
        assertEquals(400, tell(paymentBy(2), "t=" + Instant.now().getEpochSecond() + ",v1=00"));
        assertEquals(2, left());
    }

    @Test
    void aFileThatIsNoPhotoCostsNothing() {
        var text = Upload.of("photo.jpg", "image/jpeg", "not a photo".getBytes(StandardCharsets.UTF_8));
        assertThrows(Problem.class, () -> blade.as(ann).call(Photos::removeBackground, text));
        assertEquals(2, left());
    }

    private int left() {
        return blade.as(ann).call(Photos::account).left();
    }

    static Upload photo() throws IOException {
        return Upload.of("photo.png", "image/png", Picture.png(new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB)));
    }

    private static String paymentBy(long person) {
        return """
                {"type":"checkout.session.completed","data":{"object":{"id":"cs_test_1","payment_status":"paid",
                "metadata":{"person":"%d","photos":"20"}}}}""".formatted(person);
    }

    private static String sign(String news) throws Exception {
        var time = Instant.now().getEpochSecond();
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("whsec_test_photo".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "t=" + time + ",v1=" + HexFormat.of().formatHex(mac.doFinal((time + "." + news).getBytes(StandardCharsets.UTF_8)));
    }

    private int tell(String news, String signature) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + blade.port() + "/api/photos/paid"))
                    .header("Content-Type", "application/json").header("Stripe-Signature", signature)
                    .POST(BodyPublishers.ofString(news)).build(), BodyHandlers.discarding()).statusCode();
        }
    }
}
