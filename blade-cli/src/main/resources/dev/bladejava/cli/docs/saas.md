# Build a team SaaS

Customers share projects, files and comments, and invite others with a link.

## Create project, member and comment tables

```sql
create table project (
    id   bigint generated always as identity primary key,
    name text not null
);
create table member (
    project bigint not null references project on delete cascade,
    person  bigint not null,
    primary key (project, person)
);
create table invite (
    code    uuid primary key,
    project bigint not null references project on delete cascade
);
create table comment (
    id      bigint generated always as identity primary key,
    project bigint not null references project on delete cascade,
    person  bigint not null,
    text    text not null,
    file    uuid
);
```

## Enforce membership in reads and writes

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Desk {
    record Project(long id, String name) {}
    record Comment(long id, String name, String text, Optional<Upload> file) {}

    @Read List<Project> projects(User me) {
        return Db.list(Project.class, """
            select p.id, p.name from project p join member m on m.project = p.id
            where m.person = ? order by p.name""", me.id());
    }

    @Write long addProject(User me, String name) {
        var id = Db.one(Long.class, "insert into project (name) values (?) returning id", name);
        Db.run("insert into member (project, person) values (?, ?)", id, me.id());
        return id;
    }

    @Read List<Comment> comments(User me, long project) {
        return Db.list(Comment.class, """
            select c.id, u.name, c.text, c.file from comment c join users u on u.id = c.person
            where c.project = ? and exists (select from member where project = c.project and person = ?)
            order by c.id""", project, me.id());
    }

    @Write void comment(User me, long project, String text, Optional<Upload> file) {
        mustBelong(me, project);
        Db.run("insert into comment (project, person, text, file) values (?, ?, ?, ?)", project, me.id(), text, file);
    }

    @Write UUID inviteTo(User me, long project) {
        mustBelong(me, project);
        return Db.one(UUID.class, "insert into invite (code, project) values (?, ?) returning code", UUID.randomUUID(), project);
    }

    @Write void join(User me, UUID code) {
        var project = Db.one(Long.class, "delete from invite where code = ? returning project", code);
        Db.run("insert into member (project, person) values (?, ?) on conflict do nothing", project, me.id());
    }

    void mustBelong(User me, long project) {
        if (Db.one(Long.class, "select count(*) from member where project = ? and person = ?", project, me.id()) == 0)
            throw new Problem("You are not in this project.");
    }
}
```

## How it fits together

- Every read and write checks `member`. That is the whole permission system.
- The page makes a link from the code, such as `/join/{code}`, and calls `api.desk.join`. It works once.
- Files are [uploads](files.md). Only members get their address.

## Features to add next

[Mail](mail.md) for invitations, [Stripe](stripe.md) for plans, a [test](tests.md) in which a stranger tries to read a project.

## Limits

- Organisations are not built in yet. This is how to do them with a table.
- New comments by others appear when the window gets the focus, not live.

## Next steps

- [Access control and rate limits](who.md)
- [File uploads](files.md)
- [Transactional email](mail.md)
