# What is Blade

Blade for Java is a full-stack framework: database, login, API, page, long jobs and deployment in one project that your agent writes.

## What you write

Tables in SQL, methods in Java, pages in React. A method is the API:

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Notes {
    record Note(long id, String text) {}

    @Read List<Note> notes(User me) {
        return Db.list(Note.class, "select id, text from note where owner = ? order by id desc", me.id());
    }

    @Write void add(User me, String text) {
        Db.run("insert into note (owner, text) values (?, ?)", me.id(), text);
    }
}
```

There is no main method and nothing to register. Blade finds the classes that have such methods, and creates each with its constructor without arguments.

## What is there from the start

- [Login](login.md), [files](files.md), [mail](mail.md), [settings](settings.md) and a page for admins at `/blade`
- [Jobs](jobs.md) that take days, ask a person and go on after a restart
- [Models and tools](models.md), and [MCP](mcp.md) for agents outside
- A `Dockerfile`, so [deploying](docker.md) is `git push`

## When not to use it

- You want serverless functions. Blade is one program on a server.
- You want another database. It works with Postgres 16 or newer only.
- You want dependency injection, an ORM or page templates. They are not planned: use `new`, SQL and React.

## Next steps

- [Installation and first app](install.md)
- [Project layout](project.md)
- [Working with coding agents](agents.md)
