# Token limits

Strangers can sign up, so model calls have a daily limit from the start.

| Limit | Unless you change it |
|---|---|
| The whole program | 2 million tokens a day |
| One user | A tenth of that, 200,000 |
| All guests together | The same as one user |
| One `think` | 50 model calls |

Change `MODEL_TOKENS_PER_DAY` on `/blade`.

## What happens when the daily budget is reached

Jobs wait for the next day and then go on. `BLADE_ALERT_URL` gets a message.

## Add per-user and global rate limits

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

## Limits

- Tokens are counted, not money. Set a limit at the provider as well.
- Music, images and video are your own HTTP calls and are not counted. Use `limit`.

## Next steps

- [Access control and rate limits](who.md)
- [Model calls](models.md)
- [Limits](limits.md)
