# 数据加载与表单错误

用 TanStack Query 展示数据并保持最新；写入失败时直接指出哪个字段有错。

## 加载数据

```tsx
import { useQuery } from "@tanstack/react-query";
import { api } from "./blade";
import { query } from "./blade.react";

export function Tasks() {
  const tasks = useQuery(query(api.tasks.list));
  return <ul>{tasks.data?.map(task => <li key={task.id}>{task.title}</li>)}</ul>;
}
```

通过 `useMutation(mutation(api.tasks.add))` 写入成功后，列表会自动重新拉取。

## 把错误直接显示在对应字段下

参数不对或抛出 `Problem` 时返回 400。响应带上 `"field"`，表单就知道把错误文案挂在哪个输入框下：

```json
{"error": "message", "code": "invalid", "field": "title"}
```

数据库单列上的 `check` 或 `unique` 约束触发时，也会把列名作为 `"field"` 返回，写在 SQL 里的规则会直接显示到对应输入框。

项目自带的 `ActionForm` 会自动把错误挂到同名字段下：

```tsx
const add = useMutation(mutation(api.tasks.add));

<ActionForm write={add} input={values => ({ title: values.title ?? "" })}>
  <TextField name="title" label="Title" />
  <Button type="submit" loading={add.isPending}>Add</Button>
</ActionForm>
```

不用 `ActionForm` 时，抛出的异常是带有 `code` 和 `field` 属性的 `BladeError`。

## 输入不合法时抛出 Problem

```java
package studio;

import dev.bladejava.*;

class Tasks {
    @Write void add(User me, String title) {
        if (title.isBlank()) throw Problem.at("title", "Give the task a title.");
        Db.run("insert into task (owner, title) values (?, ?)", me.id(), title);
    }
}
```

## 限制

- 其他人的改动不会实时推送到当前页面，会在下一次写入或窗口重新获得焦点时刷新。

## 下一步

- [自动生成的 TypeScript 客户端](blade-ts.md)
- [类型与校验](types.md)
- [HTTP API](http-api.md)
