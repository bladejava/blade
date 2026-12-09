# Build a paid photo tool

Upload without an account, see a free preview with a watermark, pay once, download the full size.

## Create the photo table

```sql
create table photo (
    id      bigint generated always as identity primary key,
    owner   bigint not null,
    big     uuid not null,
    preview uuid not null,
    paid    boolean not null default false
);
```

## Upload, process and unlock photos

```java
package studio;

import dev.bladejava.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import java.util.List;
import static dev.bladejava.Who.*;

class Photos {
    record Photo(long id, Upload preview, boolean paid) {}

    final Images images = new Images();

    @Write(value = GUEST, limit = "3/day, 500/day for all")
    long edit(Job job, User me, Upload photo, String wish) {
        var big = job.retry(images::edit, photo, wish, job.key());
        var preview = job.retry(this::watermark, big);
        return job.save(this::keep, me.id(), big, preview);
    }

    @Read(GUEST) List<Photo> photos(User me) {
        return Db.list(Photo.class, "select id, preview, paid from photo where owner = ? order by id desc", me.id());
    }

    @Read(GUEST) Upload fullSize(User me, long id) {
        return Db.one(Upload.class, "select big from photo where id = ? and owner = ? and paid", id, me.id());
    }

    long keep(long owner, Upload big, Upload preview) {
        return Db.one(Long.class, "insert into photo (owner, big, preview) values (?, ?, ?) returning id", owner, big, preview);
    }

    Upload watermark(Upload big) throws IOException {
        var from = ImageIO.read(new ByteArrayInputStream(big.bytes()));
        int width = 800, height = from.getHeight() * width / from.getWidth();
        var small = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = small.createGraphics();
        g.drawImage(from, 0, 0, width, height, null);
        g.setColor(new Color(255, 255, 255, 150));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 64));
        g.drawString("PREVIEW", 40, height / 2);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(small, "jpg", out);
        return Upload.of("preview.jpg", "image/jpeg", out.toByteArray());
    }
}
```

`Images` calls the image model. The address and the fields here are an example; take them from your service:

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.util.Base64;

class Images {
    record ImageKeys(Secret key) implements Settings {}
    record Edit(String prompt, String image) {}
    record Edited(String image) {}

    final HttpClient http = HttpClient.newHttpClient();

    Upload edit(Upload photo, String wish, String key) throws IOException, InterruptedException {
        var body = Json.write(new Edit(wish, Base64.getEncoder().encodeToString(photo.bytes())));
        var answer = http.send(HttpRequest.newBuilder(URI.create("https://api.images.example/edit"))
            .header("Authorization", "Bearer " + Settings.get(ImageKeys.class).key().value())
            .header("Idempotency-Key", key).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() != 200) throw new IOException("The image service answered " + answer.statusCode());
        return Upload.of("photo.png", "image/png", Base64.getDecoder().decode(Json.read(answer.body(), Edited.class).image()));
    }
}
```

A service that answers later is asked again in a loop, as in [music and images](music-images.md).

## Charge once with Stripe

Make a checkout as in [Stripe](stripe.md), with the id of the photo. The webhook then runs:

```sql
update photo set paid = true where id = ?
```

## Prerender landing pages for SEO

List each tool page in `web/prerender.txt`. It is then [full HTML from the start](prerender.md). For thousands of pages from the database, use `blade new photo --api` with [Next.js in front](separate-page.md).

## Limits

- A photo may have up to 25 MB. All guests together have the file space of one user, so for many visitors keep the files in [S3](s3.md).
- Guests who do not come back for 30 days are deleted. Ask for an account before they pay.
- The image a container starts from may have no fonts. Add one for the watermark.

## Next steps

- [Call music and image models](music-images.md)
- [Accept payments with Stripe](stripe.md)
- [Access control and rate limits](who.md)
- [Store large files in S3](s3.md)
