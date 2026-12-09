# blade.ts API

自动生成的客户端给前端提供了什么，以及 Java 类型在 TypeScript 里怎么对应。

`blade.ts` 零依赖。`createClient({ baseUrl, token, fetch })` 可用于连接其他域名或非浏览器环境；默认导出的 `api`、`auth`、`jobs`、`files` 对应当前页面同源服务。

| 名称 | 作用 |
|---|---|
| `api.tasks.add({ arg })` | 调用 `Tasks` 类的 `add` 方法。`Job`、`User`、`Request` 不需要传 |
| `auth.me`、`logins`、`signup`、`login`、`requestEmailCode`、`verifyEmailCode`、`loginWith`、`loginUrl`、`verify2fa`、`resetPassword`、`logout` | 完整登录与会话（密码、邮箱 6 位验证码 / Magic Link、OIDC/第三方登录、两步验证、密码重置）。返回含 `requires2fa` 时下一步调用 `verify2fa(code)` |
| `api.blade.changeName`、`changePassword`、`deleteAccount`、`setup2fa`、`enable2fa`、`disable2fa`、`tokens`、`createToken`、`deleteToken` | 账号管理操作，必须由本人登录会话执行，不能用用户生成的 API Token 调用 |
| `jobs.list`、`get`、`questions`、`answer`、`say`、`watch` | [长任务](progress.md) |
| `files.upload(blob)`、`files.presign({ name, type, size })` | 上传文件（<= 25 MB），或在配置 S3/R2 后申请 SigV4 预签名直传地址（最高 5 GB） |
| `BladeError` | 调用失败抛出的异常，包含 `status`、`code`、`message`、`field` |

`blade.react.ts` 面向 React 与 TanStack Query：

| 名称 | 作用 |
|---|---|
| `query(api.tasks.list)`、`query(api.tasks.list, { arg })` | 供 `useQuery` 使用的 `queryOptions` |
| `mutation(api.tasks.add)` | 供 `useMutation` 使用的 `mutationOptions`。成功后会自动刷新全部 Blade 查询；如需精细失效，可向 `useMutation` 传入自定义 `mutationFn` |
| `usePages(api.tasks.list, { arg })` | 基于 `Page` 或 `Slice` 的 `useInfiniteQuery`：`items` 是已加载的全部行，`fetchNextPage()` 加载下一页，`hasNextPage` 表示是否还有更多 |
| `useJob(id)` | `state`、`steps`、`shown`、`result`、`error`、`question`、`say(text)` |

## Java 到 TypeScript 类型映射

| Java | 在前端中 |
|---|---|
| `BigDecimal` | 字符串 |
| `Instant`、`LocalDate`、`UUID`、枚举 | 字符串 |
| 参数中的 `Upload` | 浏览器 `File` 对象 |
| `Optional<T>` | 可省略 |

## 客户端自动处理的事

- 每次写入自动携带 `Idempotency-Key`，重复点击或断网重试不会执行两次。
- 页面里的未捕获错误会自动上报给服务端。
- 发现服务端已更新版本时，用户下次点击站内链接自动整页刷新。

## 下一步

- [自动生成的 TypeScript 客户端](blade-ts.md)
- [HTTP API](http-api.md)
- [实时任务进度](progress.md)
