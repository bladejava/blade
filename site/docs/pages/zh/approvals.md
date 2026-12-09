# 做一个内部审批应用

员工提交，该批的人点头，结果留底。给公司内部用。

## 创建审批表

```sql
create table expense (
    id     bigint generated always as identity primary key,
    person bigint not null,
    what   text not null,
    euros  bigint not null,
    status text not null default 'ASKED'
);
```

## 处理申请和审批

```java
package studio;

import dev.bladejava.*;
import java.time.*;
import java.util.*;

class Expenses {
    record Expense(long id, String name, String what, long euros, String status) {}

    @Write String expense(Job job, User me, String what, long euros) {
        var id = job.save(this::add, me.id(), what, euros);
        var question = "%s: %d euros for %s. Approve?".formatted(me.name(), euros, what);
        var yes = job.ask("lead", question, Duration.ofDays(7))
            && (euros < 1000 || job.ask("finance", question, Duration.ofDays(7)));
        return job.save(this::close, id, yes ? "APPROVED" : "DECLINED", me.email());
    }

    @Read List<Expense> myExpenses(User me) {
        return Db.list(Expense.class, """
            select e.id, u.name, e.what, e.euros, e.status from expense e join users u on u.id = e.person
            where e.person = ? order by e.id desc""", me.id());
    }

    @Read(role = "finance") List<Expense> allExpenses(User me) {
        return Db.list(Expense.class, """
            select e.id, u.name, e.what, e.euros, e.status from expense e join users u on u.id = e.person
            where e.person <> ? order by e.id desc""", me.id());
    }

    long add(long person, String what, long euros) {
        return Db.one(Long.class, "insert into expense (person, what, euros) values (?, ?, ?) returning id", person, what, euros);
    }

    String close(long id, String status, String email) {
        Mail.send(email, "Your expense", "Expense %s: **%s**", id, status);
        return Db.one(String.class, "update expense set status = ? where id = ? returning status", status, id);
    }
}
```

## 在 /blade 上配置权限

1. `BLADE_SIGNUP=invite`，外人不能注册。
2. 有的话，接上[企业登录](company-login.md)。
3. 分配 `lead` 和 `finance` 两个角色。页面会列出代码里用到的角色。
4. 配好[邮件](mail.md)，有待批的会通知。

## 限制

- 七天没人批，就算不同意。
- 有这个角色的人都能批，包括批自己的。
- 给审计用的操作记录在 3.0 之后做。

## 继续阅读

- [人工审批](ask.md)
- [访问控制和限流](who.md)
- [Google 和企业 OIDC 登录](company-login.md)
- [导出数据到 Excel](excel.md)
