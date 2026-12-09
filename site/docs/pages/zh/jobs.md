# 持久任务

把第一个参数写成 `Job` 的 `@Write` 可以运行好几天，服务器重启后自动接着跑。

## 编写一个持久任务

```java
package studio;

import dev.bladejava.*;
import java.time.*;

class Trials {
    @Write void startTrial(Job job, User me) {
        job.save(this::open, me.id());
        job.sleep(Duration.ofDays(14));
        job.save(this::close, me.id(), me.email());
    }

    void open(long user) {
        Db.run("insert into trial (owner) values (?) on conflict do nothing", user);
    }

    void close(long user, String email) {
        Db.run("update trial set ended = true where owner = ?", user);
        Mail.send(email, "Your trial has ended", "Choose a plan to go on.");
    }
}
```

## 重启后如何重放

重启后方法会从头执行，但已经做完的步骤不会再跑一遍——Blade 直接从 Postgres 里拿出当时的记录返回。处于等待状态的任务不占内存。

因此任务方法体本身只负责做分支判断；取当前时间、随机数、调网络、读写文件与 `Db` 都要放进[步骤](steps.md)里。`job.now()` 返回稳定时间，`job.key()` 返回稳定的唯一键，重启后重放完全一致。

## 调用方拿到什么

如果任务在 1 秒内跑完，直接返回结果；否则返回 202 和 `{"job":17,"state":"sleeping"}`，前端可以[实时跟踪进度](progress.md)。

## 在普通写入里启动长任务

```java
package studio;

import dev.bladejava.*;

class Shop {
    @Write void buy(User me, long item) {
        var order = Db.one(Long.class, "insert into orders (buyer, item) values (?, ?) returning id", me.id(), item);
        Job.start("ship-" + order, this::ship, order);
    }

    @Write(Who.ADMIN) void ship(Job job, long order) {
        job.save(this::shipped, order);
    }

    void shipped(long order) {
        Db.run("update orders set shipped = true where id = ?", order);
    }
}
```

启动任务属于同一笔数据库事务，相同的 key 只会启动一次。

## 限制

- 单个任务最多 10,000 步、结果累计 20 MB。
- 非管理员单用户最多 4 个同时运行、100 个未结束任务（可用 `BLADE_MAX_JOBS_PER_USER` 调整）。
- `DONE` 任务及其步骤默认 30 天后清理（`BLADE_JOB_RETENTION_DAYS`）；保留的已结束任务 90 天后清除入参与结果（`BLADE_JOB_DAYS`），幂等键永久保留防止重复执行。
- 用户可以随时取消自己的任务，但无法在 `once` 步骤中途强停。
- 通过 HTTP 调用必须带 `Idempotency-Key`（`blade.ts` 会自动带）。需要本地复现线上任务时可用 `./blade replay <job-id>`。

## 下一步

- [任务步骤（save、retry、once）](steps.md)
- [人工审批](ask.md)
- [实时任务进度](progress.md)
- [Job API](job-api.md)
