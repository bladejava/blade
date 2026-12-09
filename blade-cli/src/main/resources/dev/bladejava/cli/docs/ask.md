# Human approvals

`job.ask` waits for a yes or no, for minutes or weeks, also through a restart.

## Wait for a yes or no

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

| Write | Who answers |
|---|---|
| `job.ask(question)` | Any admin |
| `job.ask("finance", question)` | Anyone with that role |
| `job.ask(userId, question)` | That user |

Each takes a `Duration` at the end. No answer in time is a no.

## Where they answer

Admins see open questions on `/blade`. Your page gets the questions for its user from `GET /api/blade/questions`. People are told by mail, or through `BLADE_ALERT_URL`.

## Limits

- The answer is yes or no. For anything else use [hear](hear.md).
- Of two people who answer at the same time, one wins and the other gets 409.
- No agent and no token can answer.

## Next steps

- [External events](hear.md)
- [Build an internal approvals app](approvals.md)
- [Durable jobs](jobs.md)
