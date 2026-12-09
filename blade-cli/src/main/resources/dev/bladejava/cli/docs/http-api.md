# HTTP API

Every method is also plain HTTP, for other languages and programs.

## Invoke actions over HTTP

```sh
curl "https://studio.example.com/api/tasks/list?done=false" -H "Authorization: Bearer $TOKEN"

curl https://studio.example.com/api/tasks/add -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" -H "Idempotency-Key: 4f1c" -d '{"title":"Buy clay"}'
```

A read is `GET /api/{class}/{method}`, a write `POST /api/{class}/{method}` with a JSON object. The class starts with a small letter: `add` in `Tasks` is at `/api/tasks/add`. A `path` gives a method [its own address](webhooks.md).

## Status codes and response format

| Status | Meaning |
|---|---|
| 200 | The result |
| 204 | The method returns `void` |
| 202 | A job that takes longer: `{"job":17,"state":"asking"}` |
| 400 | Wrong input, code `invalid`, with `"field"` when one argument is wrong |
| 401, 403 | Not signed in (`unauthorized`), not allowed (`forbidden`) |
| 404 | `not_found`, such as `Db.one` without a row |
| 409 | Somebody else was faster (`conflict`), or the key is taken (`duplicate`) |
| 429 | Too many calls (`rate_limited`) |
| 500 | A mistake in the program (`failed`). The details are in the log, under the `Request-Id` |
| 503 | Try again, or a setting is missing (`unavailable`) |

Every error has the same shape:

```json
{"error": "This seat is taken", "code": "duplicate", "field": "seat"}
```

`error` is for people, `code` is for programs, and `field` is there when one argument is wrong. A `Problem` with `.code("slot_taken")` sends its own code.

## Built-in Blade endpoints

| Address | What |
|---|---|
| `/health` | 200 when the database answers |
| `/openapi.json` | All methods, OpenAPI 3.1. For admins, and open on your own computer |
| `/mcp` | All methods as [MCP](mcp.md) tools |
| `GET /api/blade/me` | Who is signed in, or `{"user":null}` |
| `POST /api/blade/signup` | Sign up with `{"name","email","password","invite"?}`; sets session cookie and returns `token` |
| `POST /api/blade/login` | Sign in with `{"email","password"}`; returns `token` (or `requires2fa: true` before `POST /api/blade/login/2fa`) |
| `POST /api/blade/login/email` | Send a 6-digit email code and Magic Link (`{"email","name"?,"invite"?}`) |
| `POST /api/blade/login/email/verify` | Verify email code (`{"email","code"}`) or Magic Link (`{"token"}`) |
| `GET /api/blade/jobs/{id}` | A job |
| `GET /api/blade/jobs/{id}/events` | Its [events](progress.md) |
| `GET /api/blade/questions` | Questions for this user |
| `POST /api/blade/files` | A file as raw bytes, its name in `X-Filename`. Pass the id to a method |
| `POST /api/blade/login/{name}` | [A login of your own](own-login.md) without a page |

## Request rules

- Writes need `Content-Type: application/json`. A method with `Job` needs an `Idempotency-Key`; the same key with other arguments is refused.
- With a cookie, a browser must come from your own address. With a token there is no such check.
- Cross-origin browser calls are refused unless allowed via `BLADE_CORS_ORIGINS` (or `/blade` settings), which enables `OPTIONS` preflight and `Access-Control-*` headers for listed origins.
- A list in an address repeats its name: `?tag=a&tag=b`.

## Next steps

- [API tokens and MCP auth](tokens.md)
- [Types and validation](types.md)
- [Webhooks and custom paths](webhooks.md)
- [Limits](limits.md)
