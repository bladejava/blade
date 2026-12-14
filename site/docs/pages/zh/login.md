# 登录与会话

邮箱密码注册登录，以及无密码的邮箱 6 位验证码（OTP）与 Magic Link 登录均开箱即用。方法参数写上 `User me`，就能拿到当前登录用户。

## 读取当前登录用户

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

`User` 提供 `id()`、`name()`、`email()`、`admin()`，以及按角色判断的 `has("finance")`。前端用 `useQuery(query(auth.me))` 拿到同一个人。

## 邮箱 6 位验证码与 Magic Link 无密码登录

Blade 内置无密码邮箱登录闭环，无需额外代码：

1. 调用 `auth.requestEmailCode({ email, name?, invite? })`（`POST /api/blade/login/email`）。Blade 按 IP 限流，并限制同一邮箱每小时最多 5 次；生成有效期 10 分钟的 6 位数字验证码和高熵一次性 Magic Link，在同一事务里将邮件写入 `blade_mail`。只有最新的验证码有效；旧的未用 Magic Link 在用掉或过期前仍可登录，别人反复请求验证码也锁不住真用户。
2. 调用 `auth.verifyEmailCode({ email, code })` 或 `auth.verifyEmailCode({ token })`（`POST /api/blade/login/email/verify`）。
   - 不提供直接消耗 token 的 GET 接口，彻底免疫邮箱安全扫描器预取消耗一次性链接。
   - 6 位验证码输错 5 次即作废，但同一封邮件里的 Magic Link 不受影响。
   - 同一邮箱一小时内累计输错 10 次后，该邮箱的所有验证码一律返回 429 `rate_limited`；Magic Link 照常可用，登录成功后清零计数。
   - 新邮箱会自动创建无密码且已验证邮箱的账号，并在同一事务中触发 `OnSignUp` 钩子；已有账号直接登录并标记邮箱已验证。
   - 已开启 TOTP 两步验证的账号会返回 `requires2fa: true`，继续通过 `/api/blade/login/2fa` 完成登录。

## 在 /blade 中配置登录方式

| 需求 | 在 `/blade` 中如何配置 |
|---|---|
| 邮箱密码，或邮箱 6 位验证码 / Magic Link | 什么都不用配（线上发信见[邮件发送](mail.md)） |
| 仅限受邀用户注册 | `BLADE_SIGNUP=invite` |
| 关闭新用户注册（已有用户仍可登录） | `BLADE_SIGNUP=closed` |
| 拦截一次性临时邮箱域名 | `BLADE_BLOCKED_EMAIL_DOMAINS`（逗号分隔，自动匹配子域名） |
| Google（`GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET`）或企业 OIDC（`OIDC_URL` / `OIDC_CLIENT_ID` / `OIDC_CLIENT_SECRET`） | 见[Google 与企业登录](company-login.md) |
| GitHub、微信、短信验证码 | 见[自定义登录](own-login.md) |
| 两步验证（2FA） | 见[两步验证](2fa.md) |
| 未注册先试用 | 见[访客](who.md) |

## 新用户注册时执行自定义逻辑

在项目任意类中实现 `OnSignUp`，Blade 会自动发现，并在每次新用户注册（邮箱密码、无密码邮箱验证码 / Magic Link 或首次外部 `Login`）的同一写事务里调用 `onSignUp(User)`。若抛出异常，账号创建会一并回滚。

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

`onSignUp` 遵循数据库事务规则：允许调用 `Db`、`Settings.get` 和 `Mail.send`，禁止网络请求或起线程（启动时会拦截）。

## 第一个管理员

在本机，第一个注册的账号就是管理员。在线上没有管理员时，日志会打印一条一次性链接，谁打开谁成为管理员。

即使开了 `BLADE_SIGNUP=invite`，本机第一个账号也无需邀请码。

## 忘记密码

配置了[邮件](mail.md)时，用户可以直接通过邮箱验证码 / Magic Link 登录，也可以由管理员在 `/blade` 生成一次性重置链接。

## 限制

- 密码至少 10 个字符，采用 PBKDF2-HMAC-SHA256（600,000 轮）存储。同时计算的密码比处理器数少一个，服务始终能响应；其余最多排队 10 秒，之后返回 429。
- 邮箱 6 位验证码与 Magic Link 有效期 10 分钟、单次有效。验证码输错 5 次作废，同一邮箱一小时内输错 10 次后不再接受验证码，Magic Link 仍可用。同一邮箱每小时最多收 5 封登录邮件。
- 会话连续 30 天无活动过期；修改密码会让其他所有会话失效。
- 单 IP 尝试过多会被拦截；单账号输错密码过多只会逐步变慢，避免被人恶意锁号。
- 跨外部登录商不会按邮箱自动合并账号：同一个邮箱的 Google 账号和密码账号是两个独立账号。已登录用户可以在账号页绑定第二种登录方式。
- 未配置邮件时无法验证邮箱归属，请用邀请链接邀请成员，不要按邮箱直接邀请。
- Passkey 与组织多租户将在后续版本中提供。

## 下一步

- [访问权限与限流](who.md)
- [两步验证](2fa.md)
- [Google 与 OIDC 登录](company-login.md)
- [自定义登录](own-login.md)
- [API Token 与 MCP 鉴权](tokens.md)
