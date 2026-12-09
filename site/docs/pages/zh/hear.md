# 外部事件

任务可以等用户的下一句话，也可以等别的服务传来的消息。

## 等待第三方 Webhook 事件

任务按一个 key 等着，[Webhook](webhooks.md) 用同一个 key 把消息传进来：

```java
package studio;

import dev.bladejava.*;
import java.time.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Parcels {
    record Delivered(String parcel, String signedBy) {}
    record Carrier(Secret secret) implements Settings {}

    @Write(ADMIN) String follow(Job job, String parcel) {
        Optional<Delivered> news = job.hear(Delivered.class, "parcel-" + parcel, Duration.ofDays(14));
        return news.map(n -> "Signed by " + n.signedBy()).orElse("Lost");
    }

    @Write(EVERYONE) void delivered(Request request) {
        var right = request.hmac(Settings.get(Carrier.class).secret(), request.body());
        if (!right.equals(request.header("X-Signature"))) throw new Problem("Wrong signature.");
        var news = Json.read(request.body(), Delivered.class);
        Job.say("parcel-" + news.parcel(), news);
    }
}
```

`Job.say` 是 Webhook 事务的一部分。还没人等的时候消息先到了，会保留 30 天。

## 等待用户下一条消息

`job.hear(Duration.ofDays(1))` 给出启动任务的用户的下一句话，到时间没有就是空的 `Optional`。页面用 `useJob(id).say(text)` 发。见[对话](conversations.md)。

## 限制

- 先验签名再 `Job.say`，Webhook 谁都能调。
- 任务没在听的时候，用户说的话会排队。

## 继续阅读

- [Webhook 和自定义路径](webhooks.md)
- [多轮对话](conversations.md)
- [人工审批](ask.md)
