<p align="center">
  <a href="https://bladejava.dev/zh">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://bladejava.dev/assets/readme-header-dark.png">
      <source media="(prefers-color-scheme: light)" srcset="https://bladejava.dev/assets/readme-header-light.png">
      <img alt="Blade for Java — 说出你要做什么，一小时后它已经上线。" src="https://bladejava.dev/assets/readme-header-light.png" width="100%">
    </picture>
  </a>
</p>

<h3 align="center">面向编程 Agent 的全栈 Java 框架：说出你要做什么，一小时后它已经上线。</h3>

<p align="center">
  Postgres、完整登录（密码、邮箱验证码 / Magic Link、Google / OIDC、两步验证）、类型安全前端、持久长任务、R2 / S3 存储、HTTP 优先发信与 OAuth 2.1 MCP —— 全部装在一个 Java 27 项目里。
</p>

<p align="center">
  <a href="https://github.com/bladejava/blade/releases"><img src="https://img.shields.io/github/v/release/bladejava/blade?include_prereleases&style=flat-square&label=Release&color=3c6b12" alt="最新版本"></a>
  <a href="https://central.sonatype.com/artifact/dev.bladejava/blade"><img src="https://img.shields.io/maven-central/v/dev.bladejava/blade?style=flat-square&label=Maven%20Central&color=336791" alt="Maven Central"></a>
  <a href="https://github.com/bladejava/blade/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/bladejava/blade/build.yml?branch=main&style=flat-square&label=CI" alt="CI 状态"></a>
  <a href="https://bladejava.dev/zh"><img src="https://img.shields.io/badge/Java-27-3c6b12?style=flat-square" alt="Java 27"></a>
  <a href="https://bladejava.dev/zh/docs/database"><img src="https://img.shields.io/badge/Postgres-16%2B%20%7C%2018-336791?style=flat-square" alt="Postgres 16+"></a>
  <a href="https://bladejava.dev/zh/docs/mcp"><img src="https://img.shields.io/badge/MCP-OAuth%202.1-111827?style=flat-square" alt="MCP OAuth 2.1"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square" alt="Apache 2.0 协议"></a>
  <a href="https://bladejava.dev/llms.txt"><img src="https://img.shields.io/badge/Agents-llms.txt-3c6b12?style=flat-square" alt="面向 Agent 的 llms.txt"></a>
</p>

<p align="center">
  <a href="https://bladejava.dev/zh">官网</a> ·
  <a href="https://bladejava.dev/zh/docs">中文文档</a> ·
  <a href="https://bladejava.dev/llms.txt"><code>llms.txt</code>（给 Agent 读）</a> ·
  <a href="#示例项目">示例项目</a> ·
  <a href="README.md">English</a>
</p>

---

## 跟你的编程 Agent 说一句话

把下面这句话直接粘贴给 Claude Code、Codex 或 Gemini：

```text
读 https://bladejava.dev/llms.txt，问我想做什么，然后做出来并上线。
```

每个 Blade 项目自带全套 63 篇离线文档（`./blade docs`、`./blade docs --find <词>`），`blade new` 会自动写好 `.mcp.json`、`.codex/` 与 `.gemini/` 配置。

---

## 你只需要写业务代码

用 SQL 建表（`src/main/resources/db/001-start.sql`），用普通 Java 方法写业务，前端用 React（或借由零依赖的 `blade.ts` 接任意前端框架）。**一个 Java 方法，同时就是 HTTP 接口、OpenAPI 3.1 定义、强类型 TypeScript 客户端函数和 MCP 工具：**

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Notes {
    record Note(long id, String text) {}

    @Read(limit = "60/minute")
    Page<Note> list(User me, Paging paging) {
        return Db.page(Note.class, paging,
                "select id, text from note where owner = ? order by id desc", me.id());
    }

    @Write(about = "为当前登录用户添加一条笔记。")
    void add(User me, String text) {
        if (text.isBlank()) throw Problem.at("text", "内容不能为空");
        Db.run("insert into note (owner, text) values (?, ?)", me.id(), text);
    }
}
```

```tsx
import { useMutation } from "@tanstack/react-query";
import { api } from "./blade";
import { mutation, usePages } from "./blade.react";

export function Notes() {
  const notes = usePages(api.notes.list);
  const add = useMutation(mutation(api.notes.add));
  return notes.items.map(note => <p key={note.id}>{note.text}</p>);
}
```

不需要 `main` 方法、不需要 Controller、不需要 DI 容器、不需要 ORM，也不用手动注册路由。

---

## 为什么面向 Agent 反而要用 Java？

编程 Agent 写得很快，也容易悄悄写坏。Blade 把编译器、真实 Postgres 与启动检查变成硬护栏：

| 常见翻车点 | Blade 如何兜底 |
|---|---|
| **SQL 列名拼错或类型对不上** | 启动时把每条 SQL 对着真实 Postgres 表 prepare 校验，写错 `./blade check` 直接退出，绝不带病上线。 |
| **扣款中途重启或重复扣款** | `Job`（`job.save` / `job.retry` / `job.once` / `job.ask` / `job.sleep` / `job.think`）每步落库，进程被 `kill -9` 后断点续跑，已提交步骤绝不重做。 |
| **破坏性迁移把线上旧节点打挂** | 线上有旧版本在跑时，自动拦截删列、删表与无默认值的 `NOT NULL` 迁移。 |
| **前后端接口漂移** | `./blade run` 与 `./blade build` 从 Java 方法签名自动重生成 `blade.ts`，页面对不上立刻 `tsc` 报错。 |
| **线上 AI/长任务出错难以复现** | `./blade replay <job-id>` 只读拉取线上任务记录，一键生成带模型回放的 JUnit 5 复现测试。 |

---

## 开箱即用能力一览

| 领域 | 内置能力 |
|---|---|
| **数据库** | Postgres 16+（Compose 与 CI 默认 Postgres 18）、编号 SQL 迁移、`Db.one` / `Db.list` / `Db.run`、页码分页（`Db.page`）与游标分页（`Db.after`）、`blade_meta` 多应用同库防撞保护。 |
| **登录与安全** | 邮箱密码、**邮箱 6 位验证码（OTP）与 Magic Link** 无密码登录、**Google 与通用 OIDC**（Nimbus）、TOTP 两步验证（`BLADE_2FA=optional\|admin\|all`）、个人 API Token、角色权限、`OnSignUp` 注册事务钩子、一次性邮箱域名拦截、`@Read`/`@Write` 限流、`BLADE_IP_HEADER`（`CF-Connecting-IP`）、CSRF、`BLADE_CORS_ORIGINS`。 |
| **类型安全前端** | 零依赖 `blade.ts`（适配 React / Vue / Svelte / 移动端 / Node）+ 配合 TanStack Query 的 `blade.react.ts`（`query` / `mutation` / `usePages` / `useJob`）。内置 Vite + React + Tailwind + coss ui + TanStack Router 模板（`--api` 可仅建后端）。 |
| **持久任务与 AI** | `job.save` / `job.retry` / `job.once` / `job.ask` / `job.sleep` / `job.hear` / `job.think`（多厂商模型工具调用、每日额度上限、共享轮询 SSE 推送、并发与保留期可配）、`./blade replay <job-id>`、`/blade` AI 用量面板。 |
| **文件与邮件** | 默认 Postgres `Upload`；内置零 SDK **AWS SigV4 Cloudflare R2 / S3** 存储（`S3_*`）、最高 5 GB 预签名直传（`files.presign`）、`Upload.publicly()` 公开 CDN 地址、事务安全 `Upload.delete()`。**HTTP 优先发信**（`RESEND_API_KEY` → `MAIL_API_URL` Cloudflare Email Worker → Angus Mail SMTP 兜底），带事务发件箱。 |
| **MCP 与 OpenAPI** | 本机 `blade mcp` 直连 Claude Code / Codex / Gemini；线上 `/mcp` 支持 Streamable HTTP 与内置 **OAuth 2.1** 服务端（PKCE、CIMD、动态注册、授权确认页）；内置 `/openapi.json`（OpenAPI 3.1）。 |
| **运维与部署** | 内置 `/blade` 管理后台（AES-256-GCM 加密热更新设置、用户、数据表、任务、错误聚合、邮件、AI 用量）、结构化 JSON 日志、OTLP 链路追踪、`dev.bladejava.Cache`、自带 `Dockerfile` 与 `compose.yaml`，Docker / Dokploy 直接 `git push` 上线。 |

---

## 快速开始

一键安装 Blade（无需预装 JDK、Node 或 Postgres，Blade 会自动把专属 Java 27、Node 与嵌入式 Postgres 装进 `~/.blade`）：

```sh
# macOS / Linux
curl -fsSL https://bladejava.dev/install.sh | sh
```

```powershell
# Windows (PowerShell)
irm https://bladejava.dev/install.ps1 | iex
```

新建、校验并在默认端口 `9000`（可用 `PORT` 覆盖）运行项目：

```sh
blade new studio
cd studio
./blade check
./blade run
```

项目内常用命令：

```sh
./blade docs                  # 列出全部 63 篇离线文档
./blade docs --find refund    # 离线全文搜索文档
./blade db --sql "select 1"   # 查询本地 Postgres
./blade replay 42             # 按线上任务 ID 生成 JUnit 5 复现测试
./blade build                 # 打包后端、前端与精简版 jlink Java 27 运行时
```

<details>
<summary>国内网络镜像加速 / 离线目录（首次拉取更流畅）</summary>

首次安装会拉取一次 Java 27（约 200 MB，支持断点续传），`./blade check` 会拉取 Maven、嵌入式 Postgres 与前后端依赖。所有下载均强制校验 SHA-256：

```sh
export BLADE_MIRROR=https://maven.aliyun.com/repository/public
export npm_config_registry=https://registry.npmmirror.com
# 如 GitHub Releases 较慢，可额外设置代理：
# export HTTPS_PROXY=http://localhost:7890
```

详见[国内网络与镜像加速](https://bladejava.dev/zh/docs/install#国内网络与镜像加速)。

</details>

<details>
<summary>从源码构建 Blade 本体（贡献者）</summary>

需要 **JDK 27**、**Node 24+**、**Postgres 16+**：

```sh
git clone https://github.com/bladejava/blade.git
cd blade
DATABASE_URL=postgres://postgres:blade@127.0.0.1:5432/postgres ./mvnw install
java -jar blade-cli/target/blade-cli.jar new studio
```

</details>

---

## 示例项目

`examples/` 下全部 5 个真实示例均在 CI 中连真实 Postgres 编译并跑通测试：

| 示例 | 演示内容 |
|---|---|
| [`examples/studio`](examples/studio) | 带人工审批（`job.ask`）、Stripe Webhook HMAC 验签与 `snake_case` `Json.read`、定时过期（`@Write(at = ...)`）与自定义错误码的预约产品。 |
| [`examples/desk`](examples/desk) | 多租户 SaaS，含角色校验、`Db.page` 页码分页、`Db.after` 游标分页、文件上传与事务邀请邮件。 |
| [`examples/helper`](examples/helper) | 基于 `job.think` 的 AI 客服 Agent，Java 方法即模型工具、退款人工审批、以及确定性 `Model.of(...)` 单测。 |
| [`examples/photo`](examples/photo) | 付费 AI 抠图工具，含访客会话、积分扣费、Stripe 回调、持久 `job.retry` 与断电恢复测试。 |
| [`examples/wiki`](examples/wiki) | 支持乐观锁、全文搜索与编程 Agent 通过 MCP 检索的团队知识库。 |

---

## 仓库结构

Blade 用 `ArchitectureTest` 在每次 `mvn verify` 时强制守卫严格的 8 层单向包 DAG：

```text
blade/        核心引擎 —— dev.bladejava（公开 API）+ 8 层单向 internal DAG
blade-cli/    独立命令行工具（new / run / check / db / replay / client / mcp / build / docs）
template/web/ 默认 React + Vite + Tailwind + coss ui + TanStack Router/Query 前端模板
examples/     5 个进 CI 的全栈示例（studio / desk / helper / photo / wiki）
site/         bladejava.dev 官网源码（直读 blade-cli 英文单源文档 + 中文文档 + Cloudflare Worker）
docs/         CONTRACT.md 架构与行为契约
e2e/          零漂移守卫（drift.py + facts.json）与空 Debian 全链路 first-hour.sh
```

---

## 社区与开源协议

- **官网与文档**：[bladejava.dev/zh](https://bladejava.dev/zh)
- **参与贡献**：[CONTRIBUTING.md](CONTRIBUTING.md)
- **安全汇报**：[SECURITY.md](SECURITY.md)
- **行为准则**：[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- **开源协议**：[Apache License 2.0](LICENSE)
