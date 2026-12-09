# Job steps (save, retry, once)

Three kinds of steps. Choose by what may happen when the server dies in the middle.

| Step | Use it for | Server dies in the middle |
|---|---|---|
| `save` | Your own database, reading too | It happened exactly once, because the change and its record are one transaction |
| `retry` | What may be repeated: reading from a service, an API that takes a key against repeats | Done again with the same arguments |
| `once` | What must not happen twice, at a service that takes no such key | A person says whether it happened |

## Choose save, retry or once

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

## Use retry with job.key() for idempotent APIs

Use `retry` and pass `job.key()`. Stripe and many others then ignore the second call, and nobody has to decide anything.

## When a step fails

| What happens | Result |
|---|---|
| A `Problem` from `save` or `retry` | Recorded and thrown into the body. You can catch it |
| Another exception in `retry` | Tried again after 1, 5, 25 and 125 seconds, then [stuck](stuck.md) |
| Any exception in `once` | Stuck, because an error does not say whether it happened |

If a service clearly refuses, return that as a value from `once` instead of throwing.

## Limits

- Steps take a reference to one of your own methods, written inside the call: `job.save(this::paid, invoice)`.
- At most 64 `retry` and `once` calls run at a time on one server.
- With `once`, the chance of paying twice is small, not zero. “Not happened” is offered only after the old server’s call must have ended, which makes the window small; a person can still answer it wrongly.

## Next steps

- [Durable jobs](jobs.md)
- [Stuck jobs and recovery](stuck.md)
- [Accept payments with Stripe](stripe.md)
