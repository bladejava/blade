# MCP 服务

你的方法就是 MCP 工具。编程 Agent 在工程里直接连上，用户也能在线上通过内置 OAuth 2.1 连接自己的 Agent。

## 连接本地编程 Agent

什么都不用敲。`blade new` 写好 Claude Code、Codex、Gemini 的配置，它们会启动 `blade mcp`，不管端口是多少都能找到正在跑的程序，并用 `data/mcp-secret` 里的本地密钥鉴权。Agent 的身份是第一个管理员，所以在页面上注册一次即可。

## 在线连接 Claude 或 ChatGPT（OAuth 2.1）

Blade 内置面向 `/mcp` 的标准 OAuth 2.1 授权服务器（基于 Nimbus `oauth2-oidc-sdk`）：

- 发现文档：`/.well-known/oauth-protected-resource`（含 `/.well-known/oauth-protected-resource/mcp`）与 `/.well-known/oauth-authorization-server`。
- 支持动态客户端注册（`POST /oauth/register`）与 Client ID Metadata Documents（仅允许公网 HTTPS，上限 64 KB）。注册满 30 天且没有有效授权码或令牌的客户端会被清理。
- 浏览器授权页 `GET/POST /oauth/authorize` 展示回调域名，强制 PKCE（`S256`），一次性授权码经 `POST /oauth/token` 换取令牌，支持 `POST /oauth/revoke` 吊销。
- 用户可在 `/blade/account`（或 `/api/blade/oauth/apps`）查看并撤销已授权的 MCP 客户端。

用户把你的网址贴进 Claude 或 ChatGPT，登录，点允许即可。见[令牌和 MCP 授权](tokens.md)。

## 用 about 参数描述工具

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

`@Read` 告诉对方只是读（`readOnlyHint`），`@Write` 告诉对方会改东西（`destructiveHint`）。

## 限制

- MCP 工具不能回答问题，不能处理卡住的任务，不能改设置。
- OAuth 令牌（`blade_mcp_*`）仅能以授权用户身份调用业务方法，无法访问管理员接口或账号管理接口。
- 协议是 2026-07-28 版的 Streamable HTTP。

## 继续阅读

- [API 令牌和 MCP 授权](tokens.md)
- [模型工具](tools.md)
- [与编程 Agent 协作](agents.md)
