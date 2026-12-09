# Blade 是什么

Blade for Java 是一个全栈框架：数据库、登录、接口、页面、长任务和部署都在同一个项目里，交给你的 Agent 来写。

## 你要写什么

SQL 写表，Java 写方法，React 写页面。一个方法就是一个接口：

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

没有 `main` 方法，什么也不用注册。Blade 自动找到带有这些方法的类，用无参构造器把它们建出来。

## 开箱自带什么

- [登录](login.md)、[文件](files.md)、[邮件](mail.md)、[设置](settings.md)，以及给管理员看的 `/blade` 后台
- 能跑几天、能问人、重启还能接着跑的[长任务](jobs.md)
- [模型与工具](models.md)，以及给外部 Agent 用的 [MCP](mcp.md)
- 自带 `Dockerfile`，[上线](docker.md)就是 `git push`

## 什么时候不适合用

- 想要 Serverless 函数。Blade 是跑在服务器上的单个程序。
- 想用别的数据库。它只支持 Postgres 16 及以上版本。
- 想要依赖注入、ORM 或服务端页面模板。这些都不会做：直接用 `new`、SQL 和 React。

## 下一步

- [安装与第一个应用](install.md)
- [项目结构](project.md)
- [配合编程 Agent 使用](agents.md)
