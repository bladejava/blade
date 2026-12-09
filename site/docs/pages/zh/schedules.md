# 定时任务

`@Write(at = "0 9 * * *")` 到点跑一次，有几台服务器都一样。

## 用 cron 表达式定义定时任务

```java
package studio;

import dev.bladejava.*;

class Cleanup {
    @Write(at = "*/10 * * * *") void expire() {
        Db.run("update booking set status = 'EXPIRED' where status = 'TO_PAY' and to_pay_at < now() - interval '1 day'");
    }
}
```

五段分别是分、时、日、月、星期，按 UTC。北京时间早上九点写 `0 1 * * *`。

## 常见定时写法

- **要调别的服务，或者很久**：加 `Job` 参数，见[长任务](jobs.md)。
- **不发版就改时间**：在 `/blade` 改。改过以后以页面为准，有按钮可以恢复成代码里的。

## 限制

- 方法没有参数，或只有 `Job`。手动调用只有管理员可以。
- 没有服务器在跑而错过的，只补一次，不按错过的次数补。

## 继续阅读

- [持久化长任务](jobs.md)
- [运行时设置](settings.md)
- [多台服务器](several-servers.md)
