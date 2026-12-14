# MCP server

Your methods are MCP tools. Your coding agent is connected in the project, and your users can connect theirs online with built-in OAuth 2.1.

## Connect local coding agents

Nothing to type. `blade new` writes the settings of Claude Code, Codex and Gemini. They start `blade mcp`, which finds the running program, whatever its port, and authenticates with the local secret in `data/mcp-secret`. The agent acts as the first admin, so sign up on the page once.

## Connect Claude or ChatGPT online (OAuth 2.1)

Blade includes a built-in OAuth 2.1 authorization server for `/mcp` powered by Nimbus `oauth2-oidc-sdk`:

- Discovery metadata at `/.well-known/oauth-protected-resource` (and `/.well-known/oauth-protected-resource/mcp`) and `/.well-known/oauth-authorization-server`.
- Dynamic Client Registration (`POST /oauth/register`) and Client ID Metadata Documents (fetched over HTTPS from public addresses only, max 64 KB). A registered client that holds no live code or token is forgotten 30 days after it registered.
- Browser consent at `GET/POST /oauth/authorize` displaying the callback domain, mandatory PKCE (`S256`), single-use authorization codes exchanged at `POST /oauth/token`, and token revocation at `POST /oauth/revoke`.
- Users manage and revoke authorized MCP clients via `/api/blade/oauth/apps` (and `/blade/account`).

Users paste your product URL into Claude or ChatGPT, sign in, and click Allow. See [tokens and MCP sign-in](tokens.md).

## Describe tools with @Write(about = ...)

```java
package studio;

import dev.bladejava.*;
import java.time.*;

class Rooms {
    @Write(about = "Book a room for one day. Fails when it is taken.") void bookRoom(User me, long room, LocalDate day) {
        Db.run("insert into stay (room, day, guest) values (?, ?, ?)", room, day, me.id());
    }
}
```

`@Read` tells the client that it only reads (`readOnlyHint`), `@Write` that it changes something (`destructiveHint`).

## Limits

- No MCP tool answers a question, settles a stuck job or changes a setting.
- OAuth bearer tokens (`blade_mcp_*`) call only your program's actions as the authorizing user, never admin or account-management endpoints.
- The protocol is Streamable HTTP, version 2026-07-28.

## Next steps

- [API tokens and MCP auth](tokens.md)
- [Model tools](tools.md)
- [Working with coding agents](agents.md)
