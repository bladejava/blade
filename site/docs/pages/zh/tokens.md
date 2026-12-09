# API 令牌和 MCP 授权

程序用令牌。人把你的网址贴进 Claude 或 ChatGPT，点允许就连上。

## 为程序创建 Bearer 令牌

用户在 `/blade` 生成，然后：

```sh
curl https://studio.example.com/api/bookings -H "Authorization: Bearer $TOKEN"
```

## 通过 OAuth 2.1 授权 MCP 客户端

对方贴上你的网址，登录，点允许。Blade 自己就是 OAuth 2.1 服务器，不用配。点允许的页面会写明结果发往哪个域名。

账号页列出用户允许过的程序。

## 令牌能做什么

以这个用户的身份和权限调你的方法。

## 限制

- 令牌不能回答问题，不能处理卡住的任务，打不开 `/blade`，也不能改设置。
- 管理员封禁用户，会话和令牌立刻失效。

## 继续阅读

- [MCP 服务](mcp.md)
- [登录和会话](login.md)
- [HTTP API](http-api.md)
