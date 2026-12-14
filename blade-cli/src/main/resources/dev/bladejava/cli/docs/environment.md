# Environment variables

Three variables a server needs, a few for special cases, and everything that is set on `/blade`.

## Required server variables

| Variable | What |
|---|---|
| `DATABASE_URL` | `postgres://user:password@host/name` |
| `BLADE_URL` | The public address |
| `BLADE_SECRET` | 32 characters that encrypt keys. `new,old` changes it |

On your own computer none is needed. In a container without `BLADE_URL`, Blade stops and says so.

## Optional variables

| Variable | What |
|---|---|
| `PORT` | 9000 unless set |
| `BLADE_PROXIES` | How many proxies are in front, when it is not one |
| `BLADE_IP_HEADER` | Trusted proxy IP header such as `CF-Connecting-IP` or `X-Real-IP` (only used when `BLADE_PROXIES >= 1`; falls back to `X-Forwarded-For`) |
| `BLADE_MAX_JOBS_PER_USER` | Max running jobs per non-admin user, 4 unless set (1–1000) |
| `BLADE_MAX_JOBS_CONCURRENT` | Max concurrent `retry` and `once` calls on one server, 64 unless set (1–4096) |
| `BLADE_JOB_RETENTION_DAYS` | Days before `DONE` jobs and their steps are deleted, 30 unless set (`0` disables deletion) |
| `BLADE_DB_CONNECTIONS` | Database connections of one server, 16 unless set (1–1000) |
| `BLADE_DB_STATEMENT_SECONDS` | Seconds before a database statement is ended, 30 unless set (`0` never); changes to the tables have no limit |
| `MAIL_FROM` | Optional sender address for Resend and HTTP Mail API (defaults to `noreply@<BLADE_URL host>`) |
| `BLADE_FORCE_DB` | Lets one SQL file through, see [change tables](tables.md) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | Where [traces](logs.md) go |
| `BLADE_DOWNLOAD` | Mirror URL or local directory for Blade CLI, Java 27, and Node downloads |
| `BLADE_MIRROR` | Maven Central mirror URL for Java dependencies |

## Settings managed on /blade

A change counts from the next call. A variable of the same name fixes a setting; the page then cannot change it.

| Setting | What |
|---|---|
| `RESEND_API_KEY` | Priority 1 [mail](mail.md) via Resend HTTP API |
| `MAIL_API_URL`, `MAIL_API_KEY` | Priority 2 [mail](mail.md) via Cloudflare Email Worker or generic JSON HTTP mail gateway |
| `SMTP_URL` | Priority 3 [mail](mail.md) fallback via Angus Mail SMTP |
| `MODEL`, `MODEL_URL`, `MODEL_KEY` | [Models](models.md) |
| `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, `GEMINI_API_KEY`, `OPENROUTER_API_KEY`, `DEEPSEEK_API_KEY` | Keys for models |
| `MODEL_TOKENS_PER_DAY` | [Limit on spending](spending.md), 2 million |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | [Google login](company-login.md) |
| `OIDC_URL`, `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET` | [Company OIDC login](company-login.md) |
| `BLADE_SIGNUP` | `open` (default), `invite` (invite links only), or `closed` (existing users only) |
| `BLADE_BLOCKED_EMAIL_DOMAINS` | Comma-separated email domains blocked at sign-up (case-insensitive, matches subdomains too) |
| `BLADE_2FA` | `admin` or `all`, see [2FA](2fa.md) |
| `BLADE_CORS_ORIGINS` | Comma-separated browser origins allowed for cross-origin requests (empty = same-origin only) |
| `BLADE_ALERT_URL` | Gets a POST for [stuck jobs](stuck.md) and new errors |
| `BLADE_FILES_GB` | Space for [files](files.md), 10 |
| `S3_ENDPOINT`, `S3_BUCKET`, `S3_REGION`, `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`, `S3_PUBLIC_URL` | Built-in S3/R2 object storage for [files](files.md) (`S3_REGION` defaults to `auto`; `S3_PUBLIC_URL` serves public files via CDN) |
| `BLADE_JOB_DAYS` | Days that finished [jobs](jobs.md) keep arguments and results, 90 |
| Your own records | See [settings](settings.md) |
| `at` and `limit` of each method | See [schedules](schedules.md) and [who may call](who.md) |

## Next steps

- [Runtime settings](settings.md)
- [Docker](docker.md)
- [Limits](limits.md)
