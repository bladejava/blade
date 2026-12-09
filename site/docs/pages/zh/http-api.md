# HTTP API

每个 Java 方法同时也对应标准 HTTP 接口，方便其他语言或外部程序调用。

## 通过 HTTP 调用动作

```sh
curl "https://studio.example.com/api/tasks/list?done=false" -H "Authorization: Bearer $TOKEN"

curl https://studio.example.com/api/tasks/add -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" -H "Idempotency-Key: 4f1c" -d '{"title":"Buy clay"}'
```

读取方法是 `GET /api/{class}/{method}`，写入方法是 `POST /api/{class}/{method}`（请求体为 JSON 对象）。类名首字母小写：`Tasks` 里的 `add` 地址就是 `/api/tasks/add`。用 `path` 可给方法指定[自定义路径](webhooks.md)。

## 状态码与响应格式

| 状态码 | 含义 |
|---|---|
| 200 | 返回结果 |
| 204 | 方法返回 `void` |
| 202 | 仍在运行的长任务：`{"job":17,"state":"asking"}` |
| 400 | 输入有误，错误码 `invalid`；单个参数出错时会带上 `"field"` |
| 401、403 | 未登录（`unauthorized`）、无权限（`forbidden`） |
| 404 | `not_found`，例如 `Db.one` 查不到行 |
| 409 | 并发冲突（`conflict`），或唯一键重复（`duplicate`） |
| 429 | 请求过于频繁（`rate_limited`） |
| 500 | 程序内部错误（`failed`），详情按 `Request-Id` 在日志里查 |
| 503 | 请重试，或缺少必需设置（`unavailable`） |

所有错误都使用同一结构：

```json
{"error": "This seat is taken", "code": "duplicate", "field": "seat"}
```

`error` 给用户看，`code` 给程序判断，`field` 在单个参数有错时出现。抛出 `Problem` 并调用 `.code("slot_taken")` 可返回自定义错误码。

## 内置 Blade 接口

| 地址 | 作用 |
|---|---|
| `/health` | 数据库正常响应时返回 200 |
| `/openapi.json` | 全部方法的 OpenAPI 3.1 文档。线上仅管理员可见，本机默认开放 |
| `/mcp` | 把全部方法暴露为 [MCP](mcp.md) 工具 |
| `GET /api/blade/me` | 当前登录用户，未登录返回 `{"user":null}` |
| `POST /api/blade/signup` | 邮箱密码注册（`{"name","email","password","invite"?}`），签发会话 Cookie 并返回 `token` |
| `POST /api/blade/login` | 邮箱密码登录（`{"email","password"}`），返回 `token`（开启 2FA 时返回 `requires2fa: true`，再调 `POST /api/blade/login/2fa`） |
| `POST /api/blade/login/email` | 发送 6 位邮箱验证码与 Magic Link（`{"email","name"?,"invite"?}`） |
| `POST /api/blade/login/email/verify` | 校验邮箱验证码（`{"email","code"}`）或 Magic Link（`{"token"}`） |
| `GET /api/blade/jobs/{id}` | 查询任务详情 |
| `GET /api/blade/jobs/{id}/events` | 任务[实时事件流](progress.md) |
| `GET /api/blade/questions` | 等待当前用户回答的问题 |
| `POST /api/blade/files` | 上传文件原始字节，文件名放 `X-Filename`，把返回的 id 传给业务方法 |
| `POST /api/blade/login/{name}` | 无跳转页面的[自定义登录](own-login.md) |

## 请求规则

- 写入请求必须带 `Content-Type: application/json`。带 `Job` 参数的方法必须传 `Idempotency-Key`；同一个 key 传不同参数会被拒绝。
- 用 Cookie 鉴权时，浏览器必须来自同源；用 Token 鉴权不做此限制。
- 跨域浏览器请求默认被拒，除非通过 `BLADE_CORS_ORIGINS`（或 `/blade` 设置）配置允许的源；配置后自动支持 `OPTIONS` 预检与 `Access-Control-*` 响应头。
- 查询参数中的列表重复键名即可：`?tag=a&tag=b`。

## 下一步

- [API Token 与 MCP 鉴权](tokens.md)
- [类型与校验](types.md)
- [Webhook 与自定义路径](webhooks.md)
- [各项上限](limits.md)
