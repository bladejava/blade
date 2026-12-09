# 实时任务进度

页面可以实时跟踪长任务：每个步骤、等待回答的问题，以及模型正在生成的流式文本。

## 用 useJob 跟踪任务

```tsx
import { useJob } from "./blade.react";

export function Answer({ job }: { job: number }) {
  const { shown, state, question, say } = useJob(job);
  return <p>{state}: {shown}</p>;
}
```

启动长任务的写入会返回 `{ job, state }`，用 `isJobRef(result)` 判断。不用 React 时，调用 `jobs.watch(id, progress => ...)` 即可，返回值用于停止订阅。对应的 HTTP 接口：

| 地址 | 作用 |
|---|---|
| `GET /api/blade/jobs/{id}` | 任务当前状态 |
| `GET /api/blade/jobs/{id}/events` | 实时事件流（SSE） |

## 直接订阅 SSE 事件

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

| 事件 | 包含字段 |
|---|---|
| `step` | `index`、`kind`、`name`、`state`、`attempt` |
| `show` | 文本，来自模型流式输出，或在 `retry` 中调用的 `Job.show(text)` |
| `retry` | 清空此前已显示的流式文本 |
| `state` | `state`、`result`、`error`、`question` |

## 限制

- 只有发起该任务的用户和管理员能查看；由 Webhook 或定时触发的任务仅管理员可见。
- 断线重连后会重新推送已记录的步骤，但不会重放此前已流式展示过的 `show` 文本。

## 下一步

- [持久任务](jobs.md)
- [自动生成的 TypeScript 客户端](blade-ts.md)
- [多轮对话](conversations.md)
