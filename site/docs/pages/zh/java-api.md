# Java API

`dev.bladejava` 包下的全部公开类型。

| 类型 | 成员 |
|---|---|
| `@Read` | `value`、`about`、`role`、`path`、`limit` |
| `@Write` | `value`、`about`、`role`、`path`、`at`、`limit` |
| `@Pure` | 标在你自己写的、只做纯计算的库包装方法上 |
| `Who` | `USER`、`ANY_USER`、`GUEST`、`ADMIN`、`EVERYONE` |
| `Db` | `list(Type, sql, args...)`、`one(Type, sql, args...)`、`run(sql, args...)`、`page(Type, paging, sql, args...)`、`after(Type, paging, sql, args...)`、`now()` |
| `Paging` | `Page` 或 `Slice` 的入参。测试中用 `Paging.page(page, size)`、`Paging.after(next, size)`。见[数据库查询](database.md) |
| `Page`、`Slice` | `Page<T>(items, total, page, size)`、`Slice<T>(items, next)` |
| `Job` | 见 [Job API](job-api.md) |
| `User` | `id()`、`name()`、`email()`、`admin()`、`has(role)`。访客的姓名与邮箱为空 |
| `Login` | `page(back, state)`、`person(request)`、`Login.Person(id, name)` |
| `OnSignUp` | `onSignUp(user)` — 在新用户注册的同一写事务内执行（允许 `Db`、`Settings.get`、`Mail.send`） |
| `Upload` | `name()`、`type()`、`size()`、`bytes()`、`publicly()`、`isPublic()`、`delete()`、`Upload.of(name, type, bytes)` |
| `Request` | `body()`、`header(name)`、`query(name)`、`ip()`、`hmac(secret, text)`（任意动作均可接收；仅收 `Request` 的 `@Write(EVERYONE)` 是 Webhook）；`Request.of(body, name, value, ...)` |
| `Response` | `of(type, text or bytes)`、`redirect(url)`，可链式调用 `status(code)`、`header(name, value)` |
| `Settings` | 用 record 实现。通过 `Settings.get(Type)` 读取 |
| `Secret` | `new Secret(text)`、`value()`。打印时脱敏为 `***` |
| `Mail` | `send(to, subject, text, args...)` |
| `Problem` | `new Problem(message)` 400、`Problem.at(field, message)`、`notFound`、`forbidden`、`conflict`；`.code("slot_taken")`。调用方可读 |
| `Json` | `write(value)`、`read(text, Type.class)`（自动把 `snake_case` 键匹配到 `camelCase` 字段）。作为类型时代表任意 JSON |
| `Cache` | `Cache.of(maxEntries, ttl)` → `Cache<K, V>`，支持 `get(key, loader)`、`getIfPresent(key)`、`put(key, value)`、`invalidate(key)`、`clear()` |
| `Blade` | 测试用 `run(Object... instead)`、`as(user).call(Type::action, args...)`、`port()`、`close()` |
| `Model` | 测试用 `Model.of(turns...)`、`Model.says(text)`、`Model.calls(action, args...)` |

## 常用导入

```java
import dev.bladejava.*;
import static dev.bladejava.Who.*;
```

## 注解参数

| 参数 | 示例 | 指南 |
|---|---|---|
| `value` | `@Read(EVERYONE)` | [访问权限与限流](who.md) |
| `role` | `@Write(role = "finance")` | [访问权限与限流](who.md) |
| `about` | `@Read(about = "Free slots.")` | [模型工具](tools.md) |
| `path` | `@Read(path = "/photo/{id}")` | [Webhook 与自定义路径](webhooks.md) |
| `@Prefix` | `@Prefix("/v1/photos") class Photos` | [Webhook 与自定义路径](webhooks.md) |
| `at` | `@Write(at = "0 9 * * *")` | [定时任务](schedules.md) |
| `limit` | `@Read(limit = "30/minute")` 或 `@Write(limit = "3/day")` | [访问权限与限流](who.md) |

## 进程内缓存

在动作类上声明 `final Cache<K, V> cache = Cache.of(maxEntries, Duration.ofMinutes(5));`，适合缓存可重算、读多写少的数据（如价格目录、JWKS 公钥、外部接口元数据）。

- **有界且线程安全：** 超过 `maxEntries` 按 LRU 淘汰，超过 `ttl` 自动过期。
- **重启与多实例边界：** 数据只存在当前服务器内存里——重启清空，多实例之间不共享也不跨节点失效。需要持久化或强一致的业务状态请用 `Db` 存进 Postgres。
- **在长任务里：** 只能在 `@Read`、不带 `Job` 的 `@Write`、`job.save` 或 `job.retry` 中调用 `Cache`，绝不要在 `Job` 方法体里直接调，因为重启重放时缓存是空的。

## 下一步

- [Job API](job-api.md)
- [HTTP API](http-api.md)
- [读和写](read-write.md)
