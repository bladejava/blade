# 多轮对话

一个 job 就是一场对话：`think`、`hear`、再 `think`。重启不丢。

## 用一条长任务承载多轮对话

```java
package studio;

import dev.bladejava.*;
import java.time.*;
import java.util.*;

class Tutor {
    @Write void lesson(Job job, User me, String question) {
        for (var q = Optional.of(question); q.isPresent(); q = job.hear(Duration.ofDays(1)))
            job.think(q.get());
    }
}
```

同一个 job 里的 `think` 接着同一场对话往下说。`hear` 等下一句，一天没有新消息，任务就结束。

## 在页面发送后续消息

`useJob(id).say(text)` 发下一句，回答[边写边显示](progress.md)。

## 配置系统提示词

写进 `src/main/resources/think/tutor/lesson.md`，按类名和方法名命名：

```md
You help children with fractions. Ask one question at a time. Never give the answer away.
```

## 限制

- 一个任务最多 10,000 步、20 MB 结果。
- 模型还在写时发的消息会排队。

## 继续阅读

- [外部事件](hear.md)
- [模型工具](tools.md)
- [做一个客服 Agent](support-agent.md)
