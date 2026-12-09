# Generated TypeScript client

`web/src/blade.ts` is generated from your Java methods: a typed function for each. Beside it, `blade.react.ts` is for React.

## Call actions from React

```tsx
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "./blade"; // generated from the Java methods
import { mutation, query } from "./blade.react";

export function Slots() {
  const slots = useQuery(query(api.bookings.slots));
  const book = useMutation(mutation(api.bookings.book));
  return slots.data?.map(slot =>
    <button key={slot.id} onClick={() => book.mutate({ slot: slot.id })}>{slot.startsAt}</button>);
}
```

This belongs to a Java class `Bookings` with `slots()` and `book(Job job, User me, long slot)`. `Job` and `User` are not arguments of the function; Blade fills them in.

| Name | What it does |
|---|---|
| `api.bookings.book({ ... })` | Calls the method `book` of the class `Bookings` |
| `query(api.bookings.slots)` | The `queryOptions` of a read, for `useQuery` and the rest of [TanStack Query](https://tanstack.com/query) |
| `mutation(api.bookings.book)` | The `mutationOptions` of a write. After it succeeds, every Blade query loads again |
| `usePages(api.desk.comments, { projectId })` | [A page at a time](database.md): all rows so far, and `fetchNextPage()` for more |
| `useJob(id)` | [Follows a job](progress.md) and talks to it |
| `query(auth.me)` | The person who is signed in |

## Without React

`blade.ts` has no dependencies and runs in any framework, in Node and in a phone app:

```ts
import { createClient } from "./blade";

const blade = createClient({ baseUrl: "https://studio.example.com", token: () => stored });
const slots = await blade.api.bookings.slots();
```

## When a method changes

`./blade run` writes the file again. A page that no longer fits does not compile, and `./blade check` fails.

## Limits

- Do not edit the two files. `blade.react.ts` needs React and TanStack Query.
- After a release, an open page that is older than the server loads anew at the next click.

## Next steps

- [Data loading and form errors](forms.md)
- [Live job progress](progress.md)
- [Separate frontend](separate-page.md)
- [blade.ts API](blade-ts-api.md)
