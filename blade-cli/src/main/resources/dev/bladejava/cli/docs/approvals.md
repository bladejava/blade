# Build an internal approvals app

Employees ask, the right people say yes, and the result is kept. For a tool inside a company.

## Create the request table

```sql
create table expense (
    id     bigint generated always as identity primary key,
    person bigint not null,
    what   text not null,
    euros  bigint not null,
    status text not null default 'ASKED'
);
```

## Handle requests and approvals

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

## Configure access on /blade

1. `BLADE_SIGNUP=invite`, so that strangers cannot sign up.
2. [Company login](company-login.md), if there is one.
3. Give the roles `lead` and `finance`. The page lists the roles that your code names.
4. [Mail](mail.md), so that people hear about open questions.

## Limits

- No answer within seven days is a no.
- Anyone with the role may answer, also for their own expense.
- A log of who did what, for audits, comes after 3.0.

## Next steps

- [Human approvals](ask.md)
- [Access control and rate limits](who.md)
- [Google and OIDC login](company-login.md)
- [Export data to Excel](excel.md)
