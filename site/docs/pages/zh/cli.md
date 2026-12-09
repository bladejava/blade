# 命令行

Blade 的全部命令。非交互执行，不问问题，只有成功时退出码才为 0。

| 命令 | 作用 |
|---|---|
| `blade new studio` | 新建一个能编译、自带登录、测试全绿的项目 |
| `blade new studio --api` | 同样项目，但不带前端页面 |
| `./blade run` | 启动 Postgres、后端与前端，改码自动重载 |
| `./blade check` | 编译、校验全部启动规则并跑完测试 |
| `./blade db` | 打开 `psql` |
| `./blade db reset` | 用 `db/` 与 `sample.sql` 重建本地数据库，保留设置 |
| `./blade replay <job-id>` | 只读检查录制的长任务，并生成 JUnit 5 回放测试 |
| `./blade docs` | 列出全部文档，每篇一行 |
| `./blade docs login` | 打印指定文档页 |
| `./blade docs --find refund` | 全文搜索文档 |
| `./blade client FILE` | 为外部前端生成 `blade.ts`；加 `--react` 同时在同目录生成 `blade.react.ts` |
| `./blade build` | 打包程序、前端页面与精简版 Java 27 运行时（匹配当前宿主机系统与架构） |
| `./blade build --file` | 将同一产物打成单个自解压可执行文件 |

`blade mcp` 由你的编程 Agent 自动拉起，无需手动运行。

在项目目录内请统一使用 `./blade`（Windows 用 `.\blade`）。它会自动拉取该项目锁定的版本，不干扰机器上原本装的 Java。

## 限制

- 任何命令中途打断后都可以直接重跑，最后一行会提示下一步怎么做。
- `./blade build` 产出当前宿主机的系统与架构包；要在 macOS 或 Windows 上构建 Linux 线上镜像，请直接使用生成的 `Dockerfile`（`docker compose up --build`）。
- 没有专门的 deploy 命令，[上线](docker.md)就是 `git push`。

## 下一步

- [安装与第一个应用](install.md)
- [配合编程 Agent 使用](agents.md)
- [Docker 部署](docker.md)
