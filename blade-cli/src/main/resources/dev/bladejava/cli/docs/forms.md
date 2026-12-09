# Data loading and form errors

TanStack Query shows data and keeps it fresh. A failed write says which field is wrong.

## Load data

```tsx
import { useQuery } from "@tanstack/react-query";
import { api } from "./blade";
import { query } from "./blade.react";

export function Tasks() {
  const tasks = useQuery(query(api.tasks.list));
  return <ul>{tasks.data?.map(task => <li key={task.id}>{task.title}</li>)}</ul>;
}
```

After a write through `useMutation(mutation(api.tasks.add))` the list loads again by itself.

## Show errors at their fields

A wrong argument and a `Problem` answer 400. With `"field"`, the form knows where to show the text:

```json
{"error": "message", "code": "invalid", "field": "title"}
```

A `check` or a `unique` on one column sends the column as `"field"` too, so a rule you wrote once in SQL shows at its input.

The project's `ActionForm` puts it under the field of that name:

```tsx
const add = useMutation(mutation(api.tasks.add));

<ActionForm write={add} input={values => ({ title: values.title ?? "" })}>
  <TextField name="title" label="Title" />
  <Button type="submit" loading={add.isPending}>Add</Button>
</ActionForm>
```

Without it, the error that is thrown is a `BladeError` with `code` and `field`.

## Throw Problem on invalid input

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

## Limits

- Changes by other people are not shown live. They appear at the next write, or when the window gets the focus.

## Next steps

- [Generated TypeScript client](blade-ts.md)
- [Types and validation](types.md)
- [HTTP API](http-api.md)
