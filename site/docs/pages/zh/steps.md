# 任务步骤（save、retry、once）

三种步骤，按「做到一半断了会怎样」来选。

| 步骤 | 用在 | 做到一半断了 |
|---|---|---|
| `save` | 自己的数据库，读也算 | 正好做一次，因为改动和记录在同一个事务里 |
| `retry` | 可以重复的事：读别的服务，或对方接口认防重 key | 用同样的参数再做一次 |
| `once` | 不能做两次，而对方又不认防重 key | 由人来说做没做成 |

## 选择合适的步骤类型

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Payouts {
    final Bank bank = new Bank();

    @Write(Who.ADMIN) void payOut(Job job, long invoice) {
        var amount = job.save(this::amount, invoice);
        var rate = job.retry(bank::rate);
        var number = job.once(bank::pay, invoice, amount * rate);
        job.save(this::paid, invoice, number);
    }

    long amount(long invoice) {
        return Db.one(Long.class, "select amount from invoice where id = ?", invoice);
    }

    void paid(long invoice, String number) {
        Db.run("update invoice set paid = ? where id = ?", number, invoice);
    }
}

class Bank { // calls the bank over HTTP
    long rate() { return 1; }
    String pay(long invoice, long amount) { return "P-" + invoice; }
}
```

## 幂等接口使用 retry 加 job.key()

用 `retry`，把 `job.key()` 传过去。Stripe 等很多服务会忽略第二次调用，不用人来判断。

## 步骤出错时

| 情况 | 结果 |
|---|---|
| `save`、`retry` 里抛 `Problem` | 记下来并抛给方法体，可以捕获 |
| `retry` 里的其他异常 | 隔 1、5、25、125 秒再试，还不行就[卡住](stuck.md) |
| `once` 里的任何异常 | 卡住，因为报错不等于没做成 |

对方明确拒绝时，让 `once` 把它当返回值，不要抛异常。

## 限制

- 步骤要传自己方法的引用，直接写在调用里：`job.save(this::paid, invoice)`。
- 一台服务器同时最多跑 64 个 `retry` 和 `once`。
- 用 `once` 时，付两次的可能很小，但不是零。只有旧服务器那次调用一定已经结束，才会给出「没做成」这个选项，所以窗口很小；人也还是可能答错。

## 继续阅读

- [持久化长任务](jobs.md)
- [任务卡住与恢复](stuck.md)
- [用 Stripe 收款](stripe.md)
