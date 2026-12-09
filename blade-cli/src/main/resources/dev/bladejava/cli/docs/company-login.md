# Google and OIDC login

Fill in two or three settings on `/blade` (or set the matching environment variables), and Blade activates Google or enterprise OpenID Connect login immediately using Nimbus `oauth2-oidc-sdk` with OIDC discovery, PKCE (`S256`), `nonce`, and JWKS ID token signature verification. No code and no restart.

## Enable Google login

| Setting | From where |
|---|---|
| `GOOGLE_CLIENT_ID` | Google Cloud console, an OAuth client of the type web application |
| `GOOGLE_CLIENT_SECRET` | The same place |

Set the authorized redirect URI in Google Cloud to:

```text
https://your-domain.example/api/blade/login/google/callback
```

Users sign in through `/api/blade/login/google` (shown automatically on the login page via `GET /api/blade/logins`).

## Enable enterprise OIDC login

Entra, Okta, Keycloak, Auth0, and any provider supporting OpenID Connect discovery (`/.well-known/openid-configuration`):

| Setting | What |
|---|---|
| `OIDC_URL` | Issuer URL of the identity provider (HTTPS required online) |
| `OIDC_CLIENT_ID` | Client ID registered for your app |
| `OIDC_CLIENT_SECRET` | Client secret |

Set the redirect URI in your identity provider to:

```text
https://your-domain.example/api/blade/login/oidc/callback
```

Users sign in through `/api/blade/login/oidc`. Changing `OIDC_URL` on `/blade` without supplying a new `OIDC_CLIENT_SECRET` automatically clears the old secret.

For an internal tool, also set `BLADE_SIGNUP=invite` (invite links only) or `BLADE_SIGNUP=closed` (existing accounts only).

## Limits

- One enterprise OIDC provider at a time (alongside Google and any custom `Login` classes).
- A Google or OIDC account is never merged with a password account by email address. A signed-in user can link a second provider from their account.
- An email address never makes anyone an admin. Grant admin rights and [roles](who.md) on `/blade`.

## Next steps

- [Login and sessions](login.md)
- [Custom login providers](own-login.md)
- [Runtime settings](settings.md)
