# Java API

Every public type in the package `dev.bladejava`.

| Type | Members |
|---|---|
| `@Read` | `value`, `about`, `role`, `path`, `limit` |
| `@Write` | `value`, `about`, `role`, `path`, `at`, `limit` |
| `@Pure` | On a method of yours that calls a library which only computes |
| `Who` | `USER`, `ANY_USER`, `GUEST`, `ADMIN`, `EVERYONE` |
| `Db` | `list(Type, sql, args...)`, `one(Type, sql, args...)`, `run(sql, args...)`, `page(Type, paging, sql, args...)`, `after(Type, paging, sql, args...)`, `now()` |
| `Paging` | A parameter for a `Page` or `Slice`. `Paging.page(page, size)`, `Paging.after(next, size)` in tests. See [database](database.md) |
| `Page`, `Slice` | `Page<T>(items, total, page, size)`, `Slice<T>(items, next)` |
| `Job` | See [Job](job-api.md) |
| `User` | `id()`, `name()`, `email()`, `admin()`, `has(role)`. A guest has an empty name and email |
| `Login` | `page(back, state)`, `person(request)`, `Login.Person(id, name)` |
| `OnSignUp` | `onSignUp(user)` — runs inside the sign-up write transaction (`Db`, `Settings.get`, `Mail.send` allowed) |
| `Upload` | `name()`, `type()`, `size()`, `bytes()`, `publicly()`, `isPublic()`, `delete()`, `Upload.of(name, type, bytes)` |
| `Request` | `body()`, `header(name)`, `query(name)`, `ip()`, `hmac(secret, text)` (parameter of any action; `@Write(EVERYONE)` with only `Request` is a webhook); `Request.of(body, name, value, ...)` |
| `Response` | `of(type, text or bytes)`, `redirect(url)`, then `status(code)`, `header(name, value)` |
| `Settings` | A record implements it. `Settings.get(Type)` |
| `Secret` | `new Secret(text)`, `value()`. Prints as `***` |
| `Mail` | `send(to, subject, text, args...)` |
| `Problem` | `new Problem(message)` 400, `Problem.at(field, message)`, `notFound`, `forbidden`, `conflict`; `.code("slot_taken")`. The caller reads it |
| `Json` | `write(value)`, `read(text, Type.class)` (matches `snake_case` JSON keys to `camelCase` fields). As a type it is any JSON |
| `Cache` | `Cache.of(maxEntries, ttl)` → `Cache<K, V>` with `get(key, loader)`, `getIfPresent(key)`, `put(key, value)`, `invalidate(key)`, `clear()` |
| `Blade` | `run(Object... instead)` for tests, `as(user).call(Type::action, args...)`, `port()`, `close()` |
| `Model` | For tests: `Model.of(turns...)`, `Model.says(text)`, `Model.calls(action, args...)` |

## Package imports

```java
import dev.bladejava.*;
import static dev.bladejava.Who.*;
```

## Annotation values

| Value | Example | Guide |
|---|---|---|
| `value` | `@Read(EVERYONE)` | [Who may call](who.md) |
| `role` | `@Write(role = "finance")` | [Who may call](who.md) |
| `about` | `@Read(about = "Free slots.")` | [Tools](tools.md) |
| `path` | `@Read(path = "/photo/{id}")` | [Own addresses](webhooks.md) |
| `@Prefix` | `@Prefix("/v1/photos") class Photos` | [Own addresses](webhooks.md) |
| `at` | `@Write(at = "0 9 * * *")` | [Schedules](schedules.md) |
| `limit` | `@Read(limit = "30/minute")` or `@Write(limit = "3/day")` | [Who may call](who.md) |

## In-process cache

Declare `final Cache<K, V> cache = Cache.of(maxEntries, Duration.ofMinutes(5));` on an action class for recomputable, read-heavy data such as pricing catalogs, JWKS keys, or external API metadata.

- **Bounded and thread-safe:** evicts least-recently-used entries past `maxEntries` and expires entries after `ttl`.
- **Restart and multi-instance boundary:** entries live only in one server's memory — they are lost on restart and are not shared or invalidated across multiple instances. Keep durable or strongly consistent business state in Postgres via `Db`.
- **In jobs:** call `Cache` from `@Read`, `@Write` without `Job`, `job.save`, or `job.retry` — never directly in a `Job` body, because a replay after restart starts with an empty cache.

## Next steps

- [Job API](job-api.md)
- [HTTP API](http-api.md)
- [Reads and writes](read-write.md)
