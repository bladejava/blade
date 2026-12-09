# Webhook 与自定义路径

接收 Stripe 等外部回调，并在你指定的路径上返回 XML、重定向或文件。

## 接收带签名的 Webhook

只接收一个 `Request` 参数的 `@Write(EVERYONE)` 就是 Webhook，签名由方法自行校验：

```java
package studio;

import dev.bladejava.*;
import static dev.bladejava.Who.*;

class Forms {
    record Hook(Secret secret) implements Settings {}
    record Sent(String email) {}

    @Write(EVERYONE) void formSent(Request request) {
        var right = request.hmac(Settings.get(Hook.class).secret(), request.body());
        if (!right.equals(request.header("X-Signature"))) throw new Problem("Wrong signature.");
        var sent = Json.read(request.body(), Sent.class);
        Db.run("insert into lead (email) values (?) on conflict do nothing", sent.email());
    }
}
```

外部服务向 `POST /api/forms/formSent` 发送回调。第三方通常会重复推送同一事件，因此 SQL 务必写成幂等（重复执行不产生副作用）。

## 自定义路径与非 JSON 响应

```java
package studio;

import dev.bladejava.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Feed {
    record Post(long id, String title) {}

    @Read(value = EVERYONE, path = "/feed.xml") Response feed() {
        var xml = new StringBuilder("<rss version=\"2.0\"><channel><title>Studio</title>");
        for (var post : Db.list(Post.class, "select id, title from post order by id desc limit 20"))
            xml.append("<item><guid>").append(post.id()).append("</guid></item>");
        return Response.of("application/rss+xml", xml + "</channel></rss>");
    }

    @Read(value = EVERYONE, path = "/go/{id}") Response go(long id) {
        return Response.redirect(Db.one(String.class, "select url from link where id = ?", id));
    }

    @Write(path = "DELETE /v1/links/{id}") void removeLink(User me, long id) {
        Db.run("delete from link where id = ? and owner = ?", id, me.id());
    }
}
```

`Response.of(type, text or bytes)` 与 `Response.redirect(url)` 后面都可以继续链式调用 `.status(code)` 和 `.header(name, value)`。

在类上加 `@Prefix("/v1/links")` 可以为该类所有方法统一加前缀，方法上的 `path` 接着它往后写：`"/"`、`"/{id}"`、`"DELETE /{id}"`。

## 读取请求头、查询参数与 HMAC

`Request` 提供 `body()`、`header(name)`、`query(name)`、`ip()`、`hmac(secret, text)`。任何不带 `Job` 的普通动作也可以把 `Request` 作为参数接收。

## 限制

- Webhook 接收最大 1 MB 的任意 POST，不做同源校验、不限流，务必第一时间验签。
- Webhook 不能直接接收 `Job`。需要启动长任务请调 `Job.start`，需要唤醒等待中的任务请调 `Job.say`，见[等待外部事件](hear.md)。
- `/blade`、`/mcp`、`/health`、`/api/blade` 为框架保留路径。

## 下一步

- [接入 Stripe 收款](stripe.md)
- [等待外部事件](hear.md)
- [HTTP API](http-api.md)
