# Durable jobs

A `@Write` with a `Job` as its first parameter may take days. It goes on after a restart.

## Write a durable job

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

## How replay works after a restart

After a restart the method runs again from the top. Steps that are done are not done again: Blade answers them from its record in Postgres. Waiting costs no memory.

So the body only decides. The clock, random values, the network, files and `Db` go into [steps](steps.md). `job.now()` gives the time and `job.key()` a unique text, the same again after a restart.

## What the caller gets

The result, if it is there within a second. Otherwise 202 with `{"job":17,"state":"sleeping"}`. The page can [follow it](progress.md).

## Start one from a write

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

The start is part of the transaction, and the same key starts it only once.

## Limits

- 10,000 steps and 20 MB of results for one job.
- A user who is not an admin has at most 4 running and 100 open jobs.
- Arguments and results are deleted 90 days after the end, the setting `BLADE_JOB_DAYS`. Keys stay, so nothing is done twice.
- Users can stop their own jobs, but not in the middle of a `once`.
- A call over HTTP needs an `Idempotency-Key`. `blade.ts` sends one.

## Next steps

- [Job steps (save, retry, once)](steps.md)
- [Human approvals](ask.md)
- [Live job progress](progress.md)
- [Job API](job-api.md)
