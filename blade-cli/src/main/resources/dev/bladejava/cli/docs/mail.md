# Transactional email

`Mail.send` is one line in a write. If the write fails, nothing is sent.

## Send an email in a write

```java
package studio;

import dev.bladejava.*;

class Invites {
    @Write void invite(User me, String email, String url) {
        Mail.send(email, "You are invited", "%s invites you. [Join](%s)", me.name(), url);
    }
}
```

The text is a constant with paragraphs, lists, bold and links. It goes out as text and as HTML. Arguments are shown as they are, so nobody can put a link into your mail with their name.

## Configure delivery (HTTP-first)

Blade writes every message to the `blade_mail` outbox table in Postgres and delivers it in the background using the first configured channel in this order:

| Priority | Channel | Settings on `/blade` or env | Notes |
|---|---|---|---|
| 1 (Recommended) | Resend HTTP API | `RESEND_API_KEY` (optional `MAIL_FROM`) | Sends `POST https://api.resend.com/emails` with pure JDK `HttpClient` |
| 2 | Cloudflare Email Worker / HTTP Mail API | `MAIL_API_URL` + optional `MAIL_API_KEY` | Posts JSON `{from, to, subject, html, text}` with optional Bearer token; HTTPS required online |
| 3 (Fallback) | Angus Mail SMTP | `SMTP_URL` | Works with Amazon SES, Postmark, Resend SMTP, or company SMTP; enforces verified TLS hostnames and refuses silent plaintext downgrade |
| Local default | None configured | Nothing | Mail stays in `blade_mail` and appears on `/blade` without sending |

No restart is needed when changing mail settings on `/blade`. Changing `MAIL_API_URL` without supplying a new `MAIL_API_KEY` clears the old key automatically so secrets are never sent to a different endpoint.

## Send email from a durable job

Put the line in a method of its own and call it with `save`:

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

## Limits

- Blade retries `429`, `5xx`, and network/SMTP failures with exponential backoff until the mail service accepts the message, so in rare cases a mail arrives twice. Permanent `4xx` HTTP errors are marked failed without leaking API keys.
- Sent and failed outbox rows are cleaned up automatically after 7 days.
- Online without any of `RESEND_API_KEY`, `MAIL_API_URL`, or `SMTP_URL` configured, Blade flags mail as a missing setting on `/blade`.

## Next steps

- [Runtime settings](settings.md)
- [Login and sessions](login.md)
- [Durable jobs](jobs.md)
