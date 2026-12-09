# 人工审批

`job.ask` 等一个「是」或「否」，等几分钟或几周都行，重启也不丢。

## 等待人工确认

```java
package studio;

import dev.bladejava.*;
import java.time.*;

class Expenses {
    @Write String expense(Job job, User me, String what, long euros) {
        if (euros > 100 && !job.ask("finance", "%s wants %d euros for %s. Pay?".formatted(me.name(), euros, what), Duration.ofDays(7)))
            return "Declined";
        job.save(this::approve, me.id(), what, euros);
        return "Approved";
    }

    void approve(long user, String what, long euros) {
        Db.run("insert into expense (owner, what, euros) values (?, ?, ?)", user, what, euros);
    }
}
```

| 写法 | 谁来回答 |
|---|---|
| `job.ask(question)` | 任何管理员 |
| `job.ask("finance", question)` | 有这个角色的任何人 |
| `job.ask(userId, question)` | 这个用户 |

三种都能在最后加一个 `Duration`。到时间没人答，就算「否」。

## 在哪回答

管理员在 `/blade` 看到待答的问题。你的页面用 `GET /api/blade/questions` 取当前用户的问题。通知走邮件，或者发到 `BLADE_ALERT_URL`。

## 限制

- 只能答是或否，要别的内容用 [hear](hear.md)。
- 两个人同时回答，一个算数，另一个收到 409。
- Agent 和令牌都不能回答。

## 继续阅读

- [外部事件](hear.md)
- [做一个内部审批应用](approvals.md)
- [持久化长任务](jobs.md)
