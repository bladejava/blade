# 自动生成的 TypeScript 客户端

`web/src/blade.ts` 根据你的 Java 方法自动生成，每个方法对应一个带类型的函数；旁边的 `blade.react.ts` 面向 React 与 TanStack Query。

## 在 React 中调用动作

```tsx
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "./blade"; // 根据 Java 方法自动生成
import { mutation, query } from "./blade.react";

export function Slots() {
  const slots = useQuery(query(api.bookings.slots));
  const book = useMutation(mutation(api.bookings.book));
  return slots.data?.map(slot =>
    <button key={slot.id} onClick={() => book.mutate({ slot: slot.id })}>{slot.startsAt}</button>);
}
```

上面对应 Java 类 `Bookings` 里的 `slots()` 和 `book(Job job, User me, long slot)`。`Job` 和 `User` 不用前端传，Blade 会自动补上。

| 名称 | 作用 |
|---|---|
| `api.bookings.book({ ... })` | 调用 `Bookings` 类的 `book` 方法 |
| `query(api.bookings.slots)` | 读取动作的 `queryOptions`，配合 `useQuery` 等 [TanStack Query](https://tanstack.com/query) 能力使用 |
| `mutation(api.bookings.book)` | 写入动作的 `mutationOptions`；成功后会自动刷新所有 Blade 查询 |
| `usePages(api.desk.comments, { projectId })` | [分页读取](database.md)：包含已加载的全部行以及 `fetchNextPage()` |
| `useJob(id)` | [实时跟踪长任务](progress.md)并与之对话 |
| `query(auth.me)` | 当前登录的用户 |

## 不用 React 时

`blade.ts` 零依赖，可以在任意前端框架、Node 或移动端应用里直接跑：

```ts
import { createClient } from "./blade";

const blade = createClient({ baseUrl: "https://studio.example.com", token: () => stored });
const slots = await blade.api.bookings.slots();
```

## 当方法改动时

`./blade run` 会自动重写这两个文件。如果页面和新的签名对不上，TypeScript 编译不过，`./blade check` 也会失败。

## 限制

- 不要手改 `blade.ts` 和 `blade.react.ts`。`blade.react.ts` 依赖 React 和 TanStack Query。
- 发布新版本后，浏览器里还没刷新的旧页面会在用户下次点击链接时自动重载。

## 下一步

- [数据加载与表单错误](forms.md)
- [实时任务进度](progress.md)
- [独立前端](separate-page.md)
- [blade.ts API](blade-ts-api.md)
