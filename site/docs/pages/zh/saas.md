# 做一个小团队 SaaS

客户一起用项目、文件和评论，用链接邀请别人。

## 创建项目、成员和评论表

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

## 在读写方法中校验成员权限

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

## 怎么拼起来的

- 每个读和写都查 `member`，权限就靠这一张表。
- 页面用 code 拼成链接，比如 `/join/{code}`，打开后调 `api.desk.join`。只能用一次。
- 文件就是 [Upload](files.md)，只有成员拿得到地址。

## 下一步可以扩展的功能

用[邮件](mail.md)发邀请，用 [Stripe](stripe.md) 收费，再写个[测试](tests.md)，让外人试着读项目。

## 限制

- 组织功能还没内置，这里是用一张表来做。
- 别人的新评论要等窗口重新获得焦点才出现，不是实时的。

## 继续阅读

- [访问控制和限流](who.md)
- [文件上传](files.md)
- [邮件发送](mail.md)
