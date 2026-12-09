# 调用音乐和图片模型

音乐、图片、视频没有统一协议。写一个类去调它的接口，没做好就过一会儿再问。

## 在长任务中轮询异步媒体 API

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;

class Songs {
    final Music music = new Music();

    @Write String song(Job job, User me, String idea) {
        var id = job.retry(music::start, idea, job.key());
        while (!job.retry(music::ready, id)) job.sleep(Duration.ofSeconds(10));
        return job.retry(music::url, id);
    }
}

class Music { // the addresses and fields are an example; take them from your service
    record MusicKeys(Secret key) implements Settings {}
    record Song(String id, String status, String url) {}
    record Order(String prompt) {}

    final HttpClient http = HttpClient.newHttpClient();

    String start(String idea, String key) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create("https://api.music.example/songs"))
            .header("Idempotency-Key", key).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(new Order(idea))))).id();
    }

    boolean ready(String id) throws IOException, InterruptedException { return get(id).status().equals("done"); }

    String url(String id) throws IOException, InterruptedException { return get(id).url(); }

    Song get(String id) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create("https://api.music.example/songs/" + id)));
    }

    Song send(HttpRequest.Builder request) throws IOException, InterruptedException {
        var key = Settings.get(MusicKeys.class).key().value();
        var answer = http.send(request.header("Authorization", "Bearer " + key).build(), HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() >= 300) throw new IOException("The music service answered " + answer.statusCode());
        return Json.read(answer.body(), Song.class);
    }
}
```

中途重启会接着做，不会重复下单。

## 对方不认防重 key

这时 `retry` 可能下两次单。把第一行换成 `once`：调用途中断了，由[人来确认](stuck.md)那一次成没成。

## 将生成结果保存到 Postgres

这类服务给的地址往往会失效。在 `retry` 里把内容下载下来，用 `Upload.of` 存成[文件](files.md)。

## 限制

- **Suno 没有公开自助的官方接口**。到 2026 年 11 月只有小范围合作申请（Digital Music News，2026-07-03）。请用有官方接口的服务。
- 这些调用不算在 [token 上限](spending.md)里，请在方法上写 `limit`。
- 对方生成失败时，状态永远不会是 `done`。请判断失败状态，抛 `Problem`。

## 继续阅读

- [做一个付费照片工具站](photo-tool.md)
- [任务步骤（save、retry、once）](steps.md)
- [运行时设置](settings.md)
