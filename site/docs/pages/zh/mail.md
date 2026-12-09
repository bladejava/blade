# 邮件发送

在写方法里写一行 `Mail.send`。写入失败，邮件就不发。

## 在写方法中发送邮件

```java
package studio;

import dev.bladejava.*;

class Invites {
    @Write void invite(User me, String email, String url) {
        Mail.send(email, "You are invited", "%s invites you. [Join](%s)", me.name(), url);
    }
}
```

正文是常量，可以有段落、列表、粗体和链接，发出去带纯文本和 HTML 两种。参数原样显示，谁也没法用自己的名字往你的邮件里塞链接。

## 配置发信渠道（HTTP 优先）

Blade 会把每封邮件随业务事务写入 Postgres 的 `blade_mail` 发件箱表，并在后台按以下优先级自动投递：

| 优先级 | 渠道 | `/blade` 设置或环境变量 | 说明 |
|---|---|---|---|
| 1（推荐） | Resend HTTP API | `RESEND_API_KEY`（可选 `MAIL_FROM`） | 使用纯 JDK `HttpClient` 发送 `POST https://api.resend.com/emails` |
| 2 | Cloudflare Email Worker / 通用 HTTP Mail API | `MAIL_API_URL` + 可选 `MAIL_API_KEY` | 发送 JSON `{from, to, subject, html, text}` 并按需附带 Bearer Token；线上模式要求 `https://` |
| 3（兜底） | Angus Mail SMTP | `SMTP_URL` | 兼容 Amazon SES、Postmark、Resend SMTP 与企业邮箱；强制校验证书主机名并拒绝静默降级为明文 |
| 本机默认 | 均未配置 | 无需配置 | 邮件保留在 `blade_mail`，直接在 `/blade` 后台查看，不实际发出 |

在 `/blade` 修改邮件设置后立即生效，无需重启。若修改了 `MAIL_API_URL` 且未同时提交新的 `MAIL_API_KEY`，系统会自动清空旧密钥，防止把旧密钥发往新地址。

## 在长任务中发送邮件

把这一行放进单独的方法，用 `save` 调：

```java
package studio;

import dev.bladejava.*;
import java.time.*;

class Welcome {
    @Write void welcome(Job job, User me) {
        job.sleep(Duration.ofDays(3));
        job.save(this::tip, me.email());
    }

    void tip(String email) {
        Mail.send(email, "Three days in", "You can invite your team on the **People** page.");
    }
}
```

## 限制

- 遇到 `429`、`5xx` 或网络 / SMTP 临时故障会自动按指数退避重试，直到邮局接收为止，因此极少数情况下同一封邮件会送达两次。永久性的 `4xx` HTTP 错误会标记失败并记录脱敏报错，绝不泄露密钥。
- 已发送与失败的发件箱记录会在 7 天后自动清理。
- 线上模式下如果 `RESEND_API_KEY`、`MAIL_API_URL`、`SMTP_URL` 三者都未配置，`/blade` 会提示缺少邮件配置。

## 继续阅读

- [运行时设置](settings.md)
- [登录和会话](login.md)
- [持久化长任务](jobs.md)
