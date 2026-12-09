# 与编程 Agent 协作

Claude Code、Codex、Gemini 打开工程就连上，文档就在本机。

## 在 Agent 中打开工程

在工程目录里打开 Agent，说你要什么。`blade new` 已经写好它的配置，它会问一次能不能使用正在跑的程序。

## 文档在本机

没有模型学过这一版 Blade，所以先读再写：

```sh
./blade docs
./blade docs login
./blade docs --find refund
```

第一条列出全部页面，每页一行；第二条打印一页；第三条搜索。文档和装的版本一致，不用联网。

## 日常开发循环

1. 先读这个功能的文档。
2. 写 SQL 文件，写方法，再写页面。
3. 跑 `./blade check`。每个错误都带文件、行号、改法和对应的文档页。
4. `./blade check` 通过才算做完。把它列出的句子（每条[测试](tests.md)一句）和 `data/check/` 里的截图给用户看。

## Agent 能对正在跑的程序做什么

它的身份是第一个管理员，能调你的方法，能读日志、报错和任务。

## 限制

- 任务问人的问题，Agent 不能代答。
- Agent 不能改设置。它告诉你打开 `/blade` 的哪张表单，密钥不经过聊天。

## 继续阅读

- [MCP 服务](mcp.md)
- [启动检查](startup-checks.md)
- [CLI 命令行](cli.md)
