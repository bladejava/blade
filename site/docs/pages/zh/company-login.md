# Google 和企业 OIDC 登录

在 `/blade` 填两三项设置（或配置对应环境变量），Blade 就会通过内置的 Nimbus `oauth2-oidc-sdk` 立即启用 Google 或企业 OpenID Connect 登录，完整支持 OIDC 自动发现、PKCE（`S256`）、`nonce` 与 JWKS ID Token 验签。不写代码，不用重启。

## 配置 Google 登录

| 设置 | 从哪来 |
|---|---|
| `GOOGLE_CLIENT_ID` | Google Cloud 控制台，建一个「Web 应用」类型的 OAuth 客户端 |
| `GOOGLE_CLIENT_SECRET` | 同一处 |

在 Google Cloud 控制台填写授权重定向 URI：

```text
https://your-domain.example/api/blade/login/google/callback
```

用户通过 `/api/blade/login/google` 发起登录（登录页会通过 `GET /api/blade/logins` 自动展示按钮）。

## 配置企业 OIDC 登录

支持 Entra、Okta、Keycloak、Auth0 及所有提供标准 OpenID Connect 发现文档（`/.well-known/openid-configuration`）的身份提供商：

| 设置 | 是什么 |
|---|---|
| `OIDC_URL` | 身份提供商的 Issuer 地址（线上模式要求 HTTPS） |
| `OIDC_CLIENT_ID` | 应用在身份提供商处注册的 Client ID |
| `OIDC_CLIENT_SECRET` | 对应的 Client Secret |

在身份提供商侧配置回调地址：

```text
https://your-domain.example/api/blade/login/oidc/callback
```

用户通过 `/api/blade/login/oidc` 发起登录。在 `/blade` 修改 `OIDC_URL` 且未提交新 `OIDC_CLIENT_SECRET` 时，旧密钥会自动清空。

内部工具可配合 `BLADE_SIGNUP=invite`（仅邀请链接可注册）或 `BLADE_SIGNUP=closed`（关闭注册，仅放行已有账号）。

## 限制

- 同时只能接一家企业 OIDC（可与 Google 及自定义 `Login` 并存）。
- Google 或 OIDC 账号不会按邮箱与密码账号自动合并；已登录用户可在账号页绑定第二种登录方式。
- 邮箱地址不会让任何人变成管理员。管理员和[角色](who.md)在 `/blade` 分配。

## 继续阅读

- [登录和会话](login.md)
- [自定义登录方式](own-login.md)
- [运行时设置](settings.md)
