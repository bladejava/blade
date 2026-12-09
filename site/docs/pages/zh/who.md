# 访问权限与限流

每个方法都要写明谁能调用：已登录用户、访客、管理员、特定角色，或所有人。

## 声明谁能调用每个动作

```java
package studio;

import dev.bladejava.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Invoices {
    record Invoice(long id, String customer, boolean paid) {}

    @Read List<Invoice> invoices(User me) { // 默认仅已登录用户
        return Db.list(Invoice.class, "select id, customer, paid from invoice where owner = ?", me.id());
    }

    @Read(EVERYONE) long paidSoFar() {
        return Db.one(Long.class, "select count(*) from invoice where paid");
    }

    @Write(role = "finance") void markPaid(User me, long id) {
        Db.run("update invoice set paid = true, paid_by = ? where id = ?", me.id(), id);
    }

    @Write(ADMIN) void remove(long id) {
        Db.run("delete from invoice where id = ?", id);
    }
}
```

| 写法 | 谁能调 |
|---|---|
| 不写 | `USER`：已登录用户，方法必须接收 `User` 并在查询里使用它 |
| `ANY_USER` | 任意已登录用户（返回内容对所有人都相同） |
| `role = "finance"` | 拥有该角色的用户以及管理员（角色在 `/blade` 分配） |
| `ADMIN` | 管理员 |
| `GUEST` | 未注册先试用，稍后再注册 |
| `EVERYONE` | 无需登录，不能接 `User` 或 `Job` |

## 允许未注册访客先试用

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

访客会拿到一个没有名字的 `User`，靠 Cookie 维持身份。等他真正注册时，原 `id` 以及试用期间产生的数据都会完整保留。

## 单用户与全局限流

`limit` 在 `@Read` 和 `@Write` 上都支持。`limit = "3/day"` 按用户与 IP 分别计数；`"3/day, 500/day for all"` 同时加全站总上限。超限时返回 `429`（`rate_limited`）。管理员可以在 `/blade` 随时修改限流数字。

## 限制

- 启动时会检查是否忘了用 `User`；`where` 条件写漏会在[测试](tests.md)里抓出来——每次测试都会自动让陌生用户重跑每个 `USER` 读取方法，如果拿到同样结果直接报失败。
- 带 `Job` 的 `GUEST` 方法必须写 `for all` 总限流，否则拒绝启动。
- 所有访客共享相当于 1 个用户的模型额度与文件配额；没有进行中任务的访客 30 天未访问会被清理。
- 未登录返回 401，无权限返回 403。

## 下一步

- [登录与会话](login.md)
- [模型额度上限](spending.md)
- [默认安全防护](security.md)
