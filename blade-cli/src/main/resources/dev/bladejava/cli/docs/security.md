# Security defaults

What Blade does by itself, and what is left for you.

## Protections built into Blade

| Danger | What Blade does |
|---|---|
| SQL injection | SQL must be a constant |
| Forgotten permission | The program does not start |
| Requests from other sites | Refused, by `Sec-Fetch-Site` or `Origin`. Writes need JSON |
| Your page inside another page | Every answer forbids it |
| Stolen cookies | `HttpOnly`, `SameSite=Lax`, and `Secure` online |
| Guessed passwords | Tries are counted and slowed down. [2FA](2fa.md) is there |
| Bad uploads | Only known image, PDF, video and sound types open in the browser |
| Keys in a copy of the database | Encrypted with `BLADE_SECRET` |
| Data in logs | Arguments, results and secrets are never logged |

## Checks you still write

- Write a [test](tests.md) in which a second user tries to change what belongs to the first. Reads are tried by a stranger in every test without you.
- Check the signature in every [webhook](webhooks.md).
- Put `ask` in front of [tools](tools.md) that cost money or cannot be undone.
- Keep `BLADE_SECRET` somewhere else than the database backup.
- Set `BLADE_2FA=admin`.

## Next steps

- [Access control and rate limits](who.md)
- [Login and sessions](login.md)
- [Startup checks](startup-checks.md)
- [Environment variables](environment.md)
