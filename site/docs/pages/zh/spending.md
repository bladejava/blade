# 用量上限

陌生人也能注册，所以模型用量一开始就有每日上限。

| 上限 | 默认值 |
|---|---|
| 整个程序 | 每天 200 万 token |
| 单个用户 | 它的十分之一，20 万 |
| 所有访客加起来 | 和一个用户一样 |
| 一次 `think` | 50 次模型调用 |

在 `/blade` 改 `MODEL_TOKENS_PER_DAY`。

## 达到每日额度后的行为

任务等到第二天接着做，`BLADE_ALERT_URL` 会收到消息。

## 同时限制调用频次

```java
package studio;

import dev.bladejava.*;
import static dev.bladejava.Who.*;

class Names {
    @Write(value = GUEST, limit = "3/day, 500/day for all")
    String name(Job job, User me, String idea) {
        return job.think("A short name for: " + idea);
    }
}
```

## 限制

- 这里算的是 token，不是钱。在厂商那边也设一个上限。
- 音乐、图片、视频是你自己调的 HTTP，不计在内，请用 `limit`。

## 继续阅读

- [访问控制和限流](who.md)
- [模型调用](models.md)
- [各项上限](limits.md)
