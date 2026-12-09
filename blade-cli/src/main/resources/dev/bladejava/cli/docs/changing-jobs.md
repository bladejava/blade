# Job versioning

Open jobs go on with the new code, so their steps must stay the same.

## What is safe

| Change | Open jobs |
|---|---|
| The inside of a method that a step calls | Go on |
| A new step at the end | Go on |
| Renaming a method that a step has called | Stuck |
| A new step in the middle, or another order | Stuck |
| Other arguments for a step that is done | Stuck |

A step is recognised by its position, and must have the same kind, method and arguments as before.

## Add a new action for breaking changes

Leave the old action for the open jobs and write a new one next to it:

```java
package studio;

import dev.bladejava.*;
import java.time.*;

class Trials {
    @Write void startTrial(Job job, User me) { // open jobs end here; remove it when none are left
        job.sleep(Duration.ofDays(14));
        job.save(this::close, me.id());
    }

    @Write void startTrial2(Job job, User me) { // the page calls this one now
        job.sleep(Duration.ofDays(11));
        job.save(this::remind, me.email());
        job.sleep(Duration.ofDays(3));
        job.save(this::close, me.id());
    }

    void remind(String email) {
        Mail.send(email, "Three days left", "Your trial ends in three days.");
    }

    void close(long user) {
        Db.run("update trial set ended = true where owner = ?", user);
    }
}
```

`./blade check` compares jobs with the last release and names what would get stuck.

## Limits

- Servers whose code does not fit leave the job to others. If no code fits, the job is stuck until one does.

## Next steps

- [Stuck jobs and recovery](stuck.md)
- [Multiple servers](several-servers.md)
