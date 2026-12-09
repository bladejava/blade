# Access control and rate limits

Every method says who may call it: signed-in users, guests, admins, people with a role, or everyone.

## Set who may call each action

```java
package studio;

import dev.bladejava.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Invoices {
    record Invoice(long id, String customer, boolean paid) {}

    @Read List<Invoice> invoices(User me) { // signed in, the default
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

| Write | Who |
|---|---|
| nothing | `USER`: signed in. The method must take a `User` and use it |
| `ANY_USER` | Anyone signed in, when the answer is the same for all |
| `role = "finance"` | Users with that role, and admins. Roles are given on `/blade` |
| `ADMIN` | Admins |
| `GUEST` | Try first, sign up later |
| `EVERYONE` | No login, no `User` and no `Job` |

## Allow guests before sign-up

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

A visitor becomes a `User` without a name, kept by a cookie. When they sign up, they keep the same `id` and everything they made.

## Add per-user and global rate limits

`limit` works on both `@Read` and `@Write`. `limit = "3/day"` counts for each user and each IP address; `"3/day, 500/day for all"` also puts a lid on the whole. Beyond the limit the caller gets `429` (`rate_limited`). An admin can change the numbers on `/blade`.

## Limits

- Startup notices when you forget the user. A wrong `where` is caught by the [tests](tests.md): each `USER` read is made again by a stranger, and the test fails when the stranger gets the same answer.
- A `GUEST` method with a `Job` must have a limit `for all`, or the program does not start.
- All guests together have the model tokens and file space of one user. Guests without an open job are deleted after 30 days away.
- Not signed in answers 401, not allowed 403.

## Next steps

- [Login and sessions](login.md)
- [Token limits](spending.md)
- [Security defaults](security.md)
