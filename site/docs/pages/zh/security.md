# 默认安全防护

哪些防护由 Blade 自动兜底，哪些仍需你来写。

## Blade 内置的安全防护

| 风险 | Blade 的做法 |
|---|---|
| SQL 注入 | SQL 必须是编译期常量 |
| 漏写权限检查 | 程序拒绝启动 |
| 跨站请求伪造（CSRF） | 校验 `Sec-Fetch-Site` 或 `Origin`，且写入必须为 JSON |
| 网页被恶意嵌套 | 响应头默认禁止 iframe 嵌入 |
| Cookie 被窃取 | 默认 `HttpOnly`、`SameSite=Lax`，线上强制 `Secure` |
| 密码暴力破解 | 限频与渐进降速，并内置 [2FA](2fa.md) |
| 危险文件上传 | 仅常见图片、PDF、音视频在浏览器内联打开，其余强制下载 |
| 备份泄露密钥 | 所有密钥字段用 `BLADE_SECRET` 加密存储 |
| 日志泄露敏感信息 | 入参、返回值与密钥永不打进日志 |

## 你仍需要把关的地方

- 写一条[测试](tests.md)，验证第二个用户改不了第一个用户的资源。读取动作的越权测试会在每次测试里自动帮你跑。
- 在每个 [Webhook](webhooks.md) 里严格校验签名（普通动作也可接收 `Request` 读取请求头与原始正文）。
- 凡是会花钱或不可撤回的[模型工具](tools.md)，前面务必加 `ask`。
- 把 `BLADE_SECRET` 和数据库备份分开保存。
- 上线前设置 `BLADE_2FA=admin`。

## 下一步

- [访问权限与限流](who.md)
- [登录与会话](login.md)
- [启动检查](startup-checks.md)
- [环境变量](environment.md)
