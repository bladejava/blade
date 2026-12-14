# 环境变量

服务器必需的三个变量、几个特殊场景可选项，以及所有能在 `/blade` 里在线修改的设置。

## 服务器必需变量

| 变量 | 作用 |
|---|---|
| `DATABASE_URL` | `postgres://user:password@host/name` |
| `BLADE_URL` | 公网访问地址 |
| `BLADE_SECRET` | 至少 32 字符，用于加密密钥。轮换时写成 `new,old` |

在本机开发一个也不用设。在线上容器里如果缺 `BLADE_URL`，Blade 会拒绝启动并提示。

## 可选变量

| 变量 | 作用 |
|---|---|
| `PORT` | 未设时默认 `9000` |
| `BLADE_PROXIES` | 前置反向代理层数（不是 1 层时设置） |
| `BLADE_IP_HEADER` | 受信任的代理 IP 头，如 `CF-Connecting-IP` 或 `X-Real-IP`（仅在 `BLADE_PROXIES >= 1` 时生效；默认回退 `X-Forwarded-For`） |
| `BLADE_MAX_JOBS_PER_USER` | 每个非管理员用户同时运行中的任务上限，默认 4（1–1000） |
| `BLADE_MAX_JOBS_CONCURRENT` | 单台服务器同时执行的 `retry` 与 `once` 上限，默认 64（1–4096） |
| `BLADE_JOB_RETENTION_DAYS` | `DONE` 状态任务及其步骤保留多少天后清理，默认 30（`0` 关闭清理） |
| `BLADE_DB_CONNECTIONS` | 单台服务器的数据库连接数，默认 16（1–1000） |
| `BLADE_DB_STATEMENT_SECONDS` | 单条数据库语句的超时秒数，默认 30（`0` 不限）；表结构迁移不受限 |
| `MAIL_FROM` | 可选发件人地址，用于 Resend 与 HTTP Mail API（默认 `noreply@<BLADE_URL 主机名>`） |
| `BLADE_FORCE_DB` | 放行一个破坏性 SQL 迁移文件，见[表结构迁移](tables.md) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | [链路追踪](logs.md)上报地址 |
| `BLADE_DOWNLOAD` | Blade CLI、Java 27 与 Node 的下载镜像或本地目录 |
| `BLADE_MIRROR` | Java 依赖的 Maven 中央仓库镜像地址 |

## 在 /blade 中管理的设置

修改后从下一次调用起生效。如果设置了同名环境变量，该设置会被环境变量锁定，页面上无法覆盖。

| 设置 | 作用 |
|---|---|
| `RESEND_API_KEY` | 优先级 1 [发邮件](mail.md)：Resend HTTP API |
| `MAIL_API_URL`、`MAIL_API_KEY` | 优先级 2 [发邮件](mail.md)：Cloudflare Email Worker 或通用 JSON HTTP 邮件网关 |
| `SMTP_URL` | 优先级 3 [发邮件](mail.md)兜底：Angus Mail SMTP |
| `MODEL`、`MODEL_URL`、`MODEL_KEY` | [模型配置](models.md) |
| `ANTHROPIC_API_KEY`、`OPENAI_API_KEY`、`GEMINI_API_KEY`、`OPENROUTER_API_KEY`、`DEEPSEEK_API_KEY` | 各模型厂商密钥 |
| `MODEL_TOKENS_PER_DAY` | [每日额度上限](spending.md)，默认 200 万 |
| `GOOGLE_CLIENT_ID`、`GOOGLE_CLIENT_SECRET` | [Google 登录](company-login.md) |
| `OIDC_URL`、`OIDC_CLIENT_ID`、`OIDC_CLIENT_SECRET` | [企业单点登录](company-login.md) |
| `BLADE_SIGNUP` | `open`（默认）、`invite`（仅受邀注册）或 `closed`（关闭新注册，放行已有用户） |
| `BLADE_BLOCKED_EMAIL_DOMAINS` | 注册时屏蔽的邮箱域名，逗号分隔（不区分大小写，同时匹配子域名） |
| `BLADE_2FA` | `admin` 或 `all`，见[两步验证](2fa.md) |
| `BLADE_CORS_ORIGINS` | 允许跨域请求的浏览器 Origin 列表，逗号分隔（留空即仅同源） |
| `BLADE_ALERT_URL` | 有[卡住的任务](stuck.md)或新报错时向此地址发 POST 告警 |
| `BLADE_FILES_GB` | [文件存储](files.md)总配额（GB），默认 10 |
| `S3_ENDPOINT`、`S3_BUCKET`、`S3_REGION`、`S3_ACCESS_KEY_ID`、`S3_SECRET_ACCESS_KEY`、`S3_PUBLIC_URL` | 内置 S3/R2 对象存储（见[文件上传](files.md)；`S3_REGION` 默认 `auto`，`S3_PUBLIC_URL` 用于公开文件 CDN） |
| `BLADE_JOB_DAYS` | 已结束[任务](jobs.md)保留入参与结果的天数，默认 90 |
| 你自己的设置 record | 见[运行时设置](settings.md) |
| 每个方法的 `at` 和 `limit` | 见[定时任务](schedules.md)与[访问权限与限流](who.md) |

## 下一步

- [运行时设置](settings.md)
- [Docker 部署](docker.md)
- [各项上限](limits.md)
