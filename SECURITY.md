# Security

## Reporting a vulnerability

Do not open a public issue. Use [Report a vulnerability](https://github.com/bladejava/blade/security/advisories/new) on GitHub so only maintainers can read it. Include the Blade version, Java version, a minimal reproduction, and the request or scenario that triggers the issue.

## Scope

Blade serves authenticated full-stack web applications and MCP endpoints over HTTP behind a TLS-terminating reverse proxy (`BLADE_URL` + `BLADE_PROXIES`), or locally on `127.0.0.1`.

We treat the following as security vulnerabilities:

- Bypassing authentication, `@Read` / `@Write` / `Who` / role checks, or `@InPerson` session requirements (e.g. a personal API token accessing account/admin endpoints).
- Session fixation, CSRF, login-binding bypass, or cross-origin credential leakage.
- Cross-site scripting, header injection, or framing bypass on served responses.
- SQL injection, bypassing startup validation, or destructive migrations bypassing `Tables` / `Losses` checks.
- Leaking secrets (`Secret`, settings encryption keys, passwords, recovery codes) in logs, errors, `blade_call`, or API responses.
- Bypassing JSON parsing limits, upload size/quota limits, or rate limits.
- Leaking unexpected exception details to callers.
- Supply-chain integrity failures (e.g. wrapper installing a `blade-cli.jar` that does not match its SHA-256).

## Out of scope

- Unsafe logic written by an application's own action methods (for example, forgetting to filter by `me.id()` in a `@Read(ANY_USER)` query).
- Misconfigured external reverse proxies or exposing a local dev instance (`127.0.0.1`) directly to the public internet without `BLADE_URL`.
- Prompt injection causing an authorized MCP client or AI model to call a tool that the user's token is explicitly permitted to invoke.
