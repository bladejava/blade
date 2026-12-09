# Two-factor login

Users turn it on in their account, with an authenticator app. You can demand it.

## Require two-factor login

| `BLADE_2FA` on `/blade` | Who needs it |
|---|---|
| not set | Whoever turned it on |
| `admin` | All admins |
| `all` | Everyone |

There is no code to write. Codes are TOTP, so Google Authenticator, 1Password and others work. Each user also gets ten recovery codes.

## Limits

- A code works once. After five wrong ones the next try waits, longer each time.
- A new password by mail does not skip it.
- The keys are encrypted with `BLADE_SECRET`. A copy of the database without it cannot check any code.
- Passkeys come after 3.0.

## Next steps

- [Login and sessions](login.md)
- [Security defaults](security.md)
