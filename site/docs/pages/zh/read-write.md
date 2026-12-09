# 读和写

`@Read` 和 `@Write` 把一个普通 Java 方法变成可供页面、外部程序和 Agent 调用的接口。

## 定义 @Read 与 @Write 方法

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
| 地址 | `GET /api/tasks/list` | `POST /api/tasks/add`，请求体为 JSON 对象 |
| 数据库 | 只读，每条语句独立 | 单笔事务：全成或全回滚 |
| 第三方库与网络 | 允许 | 不允许，纯计算库除外（标 `@Pure`） |
| 耗时较长 | 不支持 | 把第一个参数写成 `Job`，见[持久任务](jobs.md) |

## 常用写法

- **调用方可自行修正的错误：** `throw new Problem("...")` 返回 400 和你的文案；`Problem.at("title", "...")` 指定出错字段；`Problem.notFound`、`Problem.forbidden`、`Problem.conflict` 分别返回 404、403、409；链式调用 `.code("slot_taken")` 可附带程序可判断的错误码。其他异常一律返回 500 通用提示，详情记在日志里。
- **并发防覆盖：** `if (Db.run("update task set title = ?, version = version + 1 where id = ? and version = ?", title, id, version) == 0) throw Problem.conflict("Changed by someone else");`
- **无需登录：** `@Read(EVERYONE)`，见[访问权限与限流](who.md)。
- **写清补充说明：** `@Write(about = "Closes the task. It can not be opened again.")`，人与模型都会读它。
- **写入里调用纯计算库：** 把调用放进你自己写的 `@Pure` 方法里。

## 限制

- 两个写入事务冲突时，Blade 会自动重跑最多 5 次，仍失败返回 503。因此普通 `@Write` 里不能发网络请求、写文件或起线程。
- 动作类里的字段必须是 `final` 且不可变；业务状态统一放数据库。
- JSON 请求体上限 1 MB，嵌套深度上限 64 层。

## 下一步

- [类型与校验](types.md)
- [访问权限与限流](who.md)
- [数据库查询](database.md)
- [持久任务](jobs.md)
- [HTTP API](http-api.md)
