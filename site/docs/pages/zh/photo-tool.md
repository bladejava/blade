# 做一个付费照片工具站

不注册就上传，免费看带水印的预览，付一次钱，下载高清。

## 创建照片表

```sql
create table photo (
    id      bigint generated always as identity primary key,
    owner   bigint not null,
    big     uuid not null,
    preview uuid not null,
    paid    boolean not null default false
);
```

## 上传、处理与解锁原图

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

`Images` 负责调图片模型。下面的地址和字段只是例子，以你用的服务为准：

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

要等很久才出结果的服务，照[音乐和图片模型](music-images.md)隔一会儿再问。

## 用 Stripe 收取单次费用

照 [Stripe](stripe.md) 建付款页，带上照片的 id。Webhook 里执行：

```sql
update photo set paid = true where id = ?
```

## 预渲染工具页以支持搜索收录

把每个工具页列进 `web/prerender.txt`，打开就是[完整 HTML](prerender.md)。上千个来自数据库的页面，用 `blade new photo --api`，前面配 [Next.js](separate-page.md)。

## 限制

- 一张照片最大 25 MB。所有访客加起来只有一个用户的文件空间，访客多就把文件放 [S3](s3.md)。
- 访客 30 天不来就会删除，付款前请让他们注册。
- 容器镜像里可能没有字体，画水印要自己加一个。

## 继续阅读

- [调用音乐和图片模型](music-images.md)
- [用 Stripe 收款](stripe.md)
- [访问控制和限流](who.md)
- [用 S3 存大文件](s3.md)
