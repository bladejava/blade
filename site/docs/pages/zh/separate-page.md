# 独立前端

把前端放在独立项目里：Next.js、手机 App、小程序，或者已有的老页面。

## 创建纯 API 项目并生成客户端

```sh
blade new studio --api
cd studio
./blade client ../site/src/blade.ts
```

这样建出来的项目不含 `web/`。最后一行把带类型的调用函数写进另一个前端项目里；加上 `--react` 会同时生成 React Hooks（`blade.react.ts`）。后端方法改动后重新跑一次即可。

## 在 Next.js 中代理 /api/*

在 `next.config.ts` 里把 `/api/*` 转发给 Blade。浏览器看到的始终是同一个域名，登录 Cookie 直接可用，也不用配跨域：

```ts
export default {
  rewrites: async () => [{ source: "/api/:path*", destination: "http://localhost:9000/api/:path*" }],
};
```

上线时把地址换成线上 Blade 服务的地址。

## 或直接开启跨域请求（CORS）

如果浏览器页面不走代理、需要从另一个源直接请求 Blade，可设置环境变量 `BLADE_CORS_ORIGINS`（逗号分隔，例如 `https://app.example.com`），或在 `/blade` 中配置 **CORS origins**。Blade 会自动响应 `OPTIONS` 预检请求，并返回 `Access-Control-Allow-Origin`、`Access-Control-Allow-Headers`（`Authorization`、`Content-Type`、`Idempotency-Key`、`X-Filename`）以及 `Access-Control-Allow-Methods`。未配置时默认严格同源。

## 原生应用用 Bearer Token 鉴权

非浏览器环境没有 Cookie：登录接口会同时返回会话 Token，请求时放在 `Authorization: Bearer` 头里即可。TypeScript 之外的语言，可以直接根据 `/openapi.json` 生成客户端。

## 协调前后端发版

先加字段、下一版再删。`./blade check` 会标出哪些改动移除了上一版已有的方法或字段。

## 限制

- 拆成两个项目就意味着两次发布。新产品建议直接把页面留在[同一个项目里](project.md)。
- `/openapi.json` 线上仅管理员可访问，本机默认开放。

## 下一步

- [自动生成的 TypeScript 客户端](blade-ts.md)
- [HTTP API](http-api.md)
- [预渲染页面](prerender.md)
