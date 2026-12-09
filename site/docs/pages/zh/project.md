# 项目结构

每个文件放在哪。只有这一套结构，没有配置文件。

```text
studio/
  AGENTS.md  CLAUDE.md
  blade  blade.cmd
  pom.xml
  src/main/java/studio/
  src/main/resources/db/001-start.sql
  src/main/resources/think/
  src/test/java/studio/
  web/
  Dockerfile  compose.yaml
  .github/
  .mcp.json  .codex/  .gemini/
  .env
```

| 路径 | 作用 |
|---|---|
| `AGENTS.md`、`CLAUDE.md` | 给 Agent 的规则，以及每篇指南的一句话索引。`CLAUDE.md` 指向 `AGENTS.md` |
| `blade`、`blade.cmd` | 统一命令入口，缺少对应版本的 Blade 和 Java 时会自动拉取 |
| `pom.xml` | 放 Java 第三方依赖 |
| `src/main/java/studio/` | 一块业务一个类 |
| `src/main/resources/db/` | [建表与改表](tables.md)，一次改动一个 SQL 文件。`sample.sql` 是本地试用数据 |
| `src/main/resources/think/` | 给[模型](models.md)看的提示词，每个动作一个文件 |
| `src/test/java/studio/` | [测试](tests.md) |
| `web/` | React、Vite、TypeScript、Tailwind、coss ui、TanStack Router 与 Query，以及一条 Playwright 测试。`web/src/blade.ts` 和 `blade.react.ts` 自动生成 |
| `Dockerfile`、`compose.yaml` | 应用与 Postgres，适合部署到[任意平台](docker.md) |
| `.github/` | 每个 PR 自动跑 `./blade check`，并检查依赖更新 |
| `.mcp.json`、`.codex/`、`.gemini/` | 打开目录就自动接上你的编程 Agent |
| `.env` | 可选：本机固定的[设置](settings.md)，绝不进 git |

## 不带 web/ 的纯 API 项目

`blade new studio --api` 会生成不带 `web/` 的同样项目。见[独立前端](separate-page.md)。

## 限制

- 不要手改 `web/src/blade.ts` 和 `blade.react.ts`。方法一改，`./blade run` 会自动重写。
- 动作路径由类名和方法名组成，同一类下方法名不可重复。

## 下一步

- [安装与第一个应用](install.md)
- [读和写](read-write.md)
- [表结构迁移](tables.md)
