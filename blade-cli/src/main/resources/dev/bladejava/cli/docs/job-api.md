# Job API

Every method of `Job`, what it is for, and what happens when the server dies in the middle.

| Method | For | Killed in the middle |
|---|---|---|
| `save(method, args...)` | Your own database, reading too | Exactly once: it and its record are one transaction |
| `retry(method, args...)` | What may be repeated | Done again with the same arguments |
| `once(method, args...)` | What must not happen twice, at a service that takes no key | Stuck until a person says whether it happened |
| `ask(question)` | A yes or no from an admin | Still waiting after the restart |
| `ask("finance", question)` | From anyone with that role | Still waiting |
| `ask(userId, question)` | From one user | Still waiting |
| `sleep(duration)` | Time | Wakes at the recorded time |
| `think(question, "tool", ...)` | A model answers with text | Goes on after the last recorded model call |
| `think(Type, question, "tool", ...)` | A model answers with a record | The same |
| `model("deepseek/...").think(...)` | Another model for one call | The same |
| `hear(duration)` | The next message of the user, as an `Optional` | Still listening |
| `hear(Type, key, duration)` | News from outside, as an `Optional` | Still listening |
| `now()` | The time | The same value again |
| `key()` | A unique text for an API that ignores repeats | The same value again |

Each `ask` also takes a `Duration` at the end. No answer in time is a no.

## Static methods

| Method | For |
|---|---|
| `Job.start(key, this::method, args...)` | Start a job from a transaction. The same key starts it once. It runs as the caller, or as nobody when a webhook or the clock started it |
| `Job.start(key, userId, this::method, args...)` | The same, run as that user, such as the one `logins` finds for a webhook |
| `Job.say(key, value)` | Pass news to a job that hears this key. Part of the transaction |
| `Job.show(text)` | Inside `retry`: text for whoever is watching. Not recorded |

## States

| State | Meaning |
|---|---|
| `working` | A step is running |
| `asking` | Waits for a yes or no |
| `listening` | Waits for a message |
| `sleeping` | Waits for a time |
| `unset` | Waits for a setting |
| `stuck` | Waits for an admin or better code |
| `done`, `failed` | Ended |

## Next steps

- [Durable jobs](jobs.md)
- [Job steps (save, retry, once)](steps.md)
- [Stuck jobs and recovery](stuck.md)
- [Limits](limits.md)
