# Reads and writes

`@Read` and `@Write` turn a method into an API that the page, other programs and agents can call.

## Define @Read and @Write methods

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Tasks {
    record Task(long id, String title, boolean done) {}

    @Read List<Task> list(User me) {
        return Db.list(Task.class, "select id, title, done from task where owner = ? order by id", me.id());
    }

    @Write Task add(User me, String title) {
        if (title.isBlank()) throw new Problem("Give the task a title.");
        return Db.one(Task.class, "insert into task (owner, title) values (?, ?) returning id, title, done", me.id(), title);
    }

    @Write void finish(User me, long id) {
        Db.run("update task set done = true where id = ? and owner = ?", id, me.id());
    }
}
```

| | `@Read` | `@Write` |
|---|---|---|
| Address | `GET /api/tasks/list` | `POST /api/tasks/add` with a JSON object |
| Database | Reads only. Each statement stands alone | One transaction: all or nothing |
| Libraries and network | Allowed | Not allowed, except through `@Pure` |
| Takes long | No | With `Job` as its first parameter, see [jobs](jobs.md) |

## Common action patterns

- **An error the caller can fix:** `throw new Problem("...")` answers 400 with your text, `Problem.at("title", "...")` names the input, and `Problem.notFound`, `Problem.forbidden` and `Problem.conflict` answer 404, 403 and 409. `.code("slot_taken")` lets a program tell it apart. Any other exception answers 500 with a general text; the details are in the log.
- **Somebody changed it in the meantime:** `if (Db.run("update task set title = ?, version = version + 1 where id = ? and version = ?", title, id, version) == 0) throw Problem.conflict("Changed by someone else");`
- **No login needed:** `@Read(EVERYONE)`. See [who may call](who.md).
- **Say more than the name does:** `@Write(about = "Closes the task. It can not be opened again.")`. People and models read it.
- **A library that only computes** inside a write: put the call in a method of your own with `@Pure`.

## Limits

- A write may run twice, when two collide: Blade runs it again, up to five times, then answers 503. So no network, files or threads in it.
- Fields of these classes are `final` and hold nothing that changes. That belongs in the database.
- A JSON body has at most 1 MB and 64 levels.

## Next steps

- [Types and validation](types.md)
- [Access control and rate limits](who.md)
- [Database queries](database.md)
- [Durable jobs](jobs.md)
- [HTTP API](http-api.md)
