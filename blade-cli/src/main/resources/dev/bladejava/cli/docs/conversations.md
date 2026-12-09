# Multi-turn conversations

One job is one conversation: `think`, `hear`, `think`. It survives a restart.

## Keep a conversation in one job

```java
package studio;

import dev.bladejava.*;
import java.time.*;
import java.util.*;

class Tutor {
    @Write void lesson(Job job, User me, String question) {
        for (var q = Optional.of(question); q.isPresent(); q = job.hear(Duration.ofDays(1)))
            job.think(q.get());
    }
}
```

Each `think` in a job goes on with the same conversation. `hear` waits for the next message. After a day without one, the job ends.

## Send follow-up messages from the page

`useJob(id).say(text)` sends the next message. The answer comes [as it is written](progress.md).

## Set the system prompt

Write it into `src/main/resources/think/tutor/lesson.md`, the names of the class and the action:

```md
You help children with fractions. Ask one question at a time. Never give the answer away.
```

## Limits

- 10,000 steps and 20 MB of results for one job.
- A message sent while the model is still writing waits its turn.

## Next steps

- [External events](hear.md)
- [Model tools](tools.md)
- [Build a support agent](support-agent.md)
