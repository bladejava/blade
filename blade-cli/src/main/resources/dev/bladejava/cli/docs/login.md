# Login and sessions

Sign-up and login with email and password, plus passwordless 6-digit email codes and Magic Links, work from the start. Write `User me`, and you have the person who is signed in.

## Read the signed-in user

```java
package studio;

import dev.bladejava.*;

class Profile {
    record Card(String name, String email, boolean admin) {}

    @Read Card card(User me) {
        return new Card(me.name(), me.email(), me.admin());
    }
}
```

`User` has `id()`, `name()`, `email()`, `admin()` and `has("finance")` for a role. On the page, `useQuery(query(auth.me))` gives the same person.

## Passwordless email code and Magic Link

Blade includes built-in email OTP and Magic Link sign-in with no extra code:

1. Call `auth.requestEmailCode({ email, name?, invite? })` (`POST /api/blade/login/email`). Blade rate-limits by IP and to 5 requests per hour per email address, creates a 6-digit code and a high-entropy one-time Magic Link valid for 10 minutes, and queues the email in `blade_mail`. Only the newest code counts; older unused Magic Links keep working until used or expired, so nobody can lock a user out by requesting codes.
2. Call `auth.verifyEmailCode({ email, code })` or `auth.verifyEmailCode({ token })` (`POST /api/blade/login/email/verify`).
   - There is no GET endpoint that consumes a Magic Link token, so email security scanners cannot pre-consume one-time links.
   - Five wrong 6-digit code guesses invalidate the code, but not its Magic Link.
   - After 10 wrong codes for one address within the hour, every code for that address is refused with 429 `rate_limited`; the Magic Link still signs in, and a successful sign-in clears the count.
   - New emails automatically create a verified passwordless account and run `OnSignUp` in the same transaction; existing accounts sign in and mark their email verified.
   - Accounts with TOTP 2FA enabled receive `requires2fa: true` and finish through `/api/blade/login/2fa`.

## Configure login on /blade

| What you want | What you do on `/blade` |
|---|---|
| Email + password, or email 6-digit code / Magic Link | Nothing (configure [mail](mail.md) to deliver emails online) |
| Only people you invite | `BLADE_SIGNUP=invite` |
| Close new sign-ups (existing users can still sign in) | `BLADE_SIGNUP=closed` |
| Block disposable email domains | `BLADE_BLOCKED_EMAIL_DOMAINS` (comma-separated, matches subdomains too) |
| Google (`GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET`) or company OIDC (`OIDC_URL` / `OIDC_CLIENT_ID` / `OIDC_CLIENT_SECRET`) | See [Google and company login](company-login.md) |
| GitHub, WeChat, a code by SMS | See [a login of your own](own-login.md) |
| Two-factor login | See [2FA](2fa.md) |
| Let people try before they sign up | See [guests](who.md) |

## Run code when a new user signs up

Implement `OnSignUp` in any class of your project. Blade discovers it automatically and runs `onSignUp(User)` inside the same database write transaction whenever a new user signs up (by email/password, passwordless email code/Magic Link, or first-time external `Login`). If it throws, the account creation rolls back with it.

```java
package studio;

import dev.bladejava.*;

class WelcomeBonus implements OnSignUp {
    @Override
    public void onSignUp(User user) {
        Db.run("insert into wallet(owner, credits) values(?, ?)", user.id(), 100);
        if (!user.email().isEmpty()) {
            Mail.send(user.email(), "Welcome", "Hi %s, 100 starter credits are ready.", user.name());
        }
    }
}
```

`onSignUp` follows transaction rules: `Db`, `Settings.get`, and `Mail.send` are allowed; network calls and threads are refused at startup.

## The first admin

On your own computer, the first account. Online, whoever opens the link that the log shows while there is no admin. It works once.

It needs no invite on your own computer, also with `BLADE_SIGNUP=invite`.

## A forgotten password

With [mail](mail.md) set up, users can sign in directly with an email code or Magic Link, or reset a password with a one-time link created on `/blade`.

## Limits

- Passwords have at least 10 characters and are stored with PBKDF2-HMAC-SHA256, 600,000 rounds. One fewer than the processors is hashed at a time, so the server keeps answering; others wait up to 10 seconds, then get 429.
- Email 6-digit codes and Magic Links expire after 10 minutes and work once. A code dies after 5 wrong guesses, and an address takes no codes after 10 wrong ones in an hour; its Magic Links still work. One address gets at most 5 emails an hour.
- A session ends after 30 days without use. A new password ends all other sessions.
- Too many attempts from one IP address are refused. Too many wrong passwords for one account only get slower, so nobody can lock out somebody else.
- Accounts are never joined by address across external providers: a Google account and a password account with the same address are two. A signed-in user can add a second way to sign in.
- Without mail nobody has proven an address, so invite people with a link, never by address.
- Passkeys and organisations come after 3.0.

## Next steps

- [Access control and rate limits](who.md)
- [Two-factor login](2fa.md)
- [Google and OIDC login](company-login.md)
- [Custom login providers](own-login.md)
- [API tokens and MCP auth](tokens.md)
