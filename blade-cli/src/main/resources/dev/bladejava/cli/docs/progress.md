# Live job progress

A page can follow a job: its steps, its question and the text a model is writing.

## Track a job with useJob

```tsx
import { useJob } from "./blade.react";

export function Answer({ job }: { job: number }) {
  const { shown, state, question, say } = useJob(job);
  return <p>{state}: {shown}</p>;
}
```

A write that starts a job answers `{ job, state }`; `isJobRef(result)` tells. Without React, `jobs.watch(id, progress => ...)` does the same and returns how to stop. The HTTP side is:

| Address | What |
|---|---|
| `GET /api/blade/jobs/{id}` | The job as it is now |
| `GET /api/blade/jobs/{id}/events` | What happens, as server-sent events |

## Subscribe to SSE events directly

```tsx
import { useEffect, useState } from "react";

export function Answer({ job }: { job: number }) {
  const [text, setText] = useState("");
  useEffect(() => {
    const events = new EventSource(`/api/blade/jobs/${job}/events`);
    events.addEventListener("show", e => setText(t => t + e.data));
    events.addEventListener("retry", () => setText(""));
    return () => events.close();
  }, [job]);
  return <p>{text}</p>;
}
```

| Event | What it has |
|---|---|
| `step` | `index`, `kind`, `name`, `state`, `attempt` |
| `show` | Text, from a model or from `Job.show(text)` inside a `retry` |
| `retry` | Forget the text shown so far |
| `state` | `state`, `result`, `error`, `question` |

## Limits

- Only the user who started a job and admins see it. Only admins see one that a webhook or the clock started.
- After a reconnect the recorded steps come again, the shown text does not.

## Next steps

- [Durable jobs](jobs.md)
- [Generated TypeScript client](blade-ts.md)
- [Multi-turn conversations](conversations.md)
