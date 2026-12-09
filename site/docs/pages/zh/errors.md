# 启动报错

哪些错误会拦住程序启动，以及每一条的改法。

每条启动报错都会写明文件名、行号、改法和对应的文档页。

| 错误 | 改法 | 文档页 |
|---|---|---|
| SQL 里的表名、列名或参数个数不对 | 修正 SQL，或在 `db/` 新增迁移文件 | [数据库查询](database.md) |
| 列类型和 record 字段不匹配 | 修改 record 字段类型 | [数据库查询](database.md) |
| SQL 不是编译期常量 | 用 `?` 参数，或用花括号写可选条件 | [可选 SQL 子句](optional-sql.md) |
| 修改了已经上线过的 SQL 迁移文件 | 撤回修改，新增下一个编号文件 | [表结构迁移](tables.md) |
| 删掉了线上旧版本仍在使用的表或列 | 本版先加新的，下一版再删旧的 | [表结构迁移](tables.md) |
| 方法没声明权限 | 接收并使用 `User`，或标 `@Read(EVERYONE)` | [访问权限与限流](who.md) |
| 带 `Job` 的 `GUEST` 方法没写全局限流 | 加上 `limit = "3/day, 500/day for all"` | [访问权限与限流](who.md) |
| 同类下方法重名、两个动作类重名，或给模型用的名字超过 64 字符 | 重命名其中一个 | [读和写](read-write.md) |
| 使用了不支持的参数或返回类型 | 换成支持列表中的类型 | [类型与校验](types.md) |
| 动作类缺少无参构造器 | 在字段里直接 `new` 所需依赖 | [Blade 是什么](what-is-blade.md) |
| 动作类字段不是 `final` 或持有可变状态 | 把状态放进数据库 | [读和写](read-write.md) |
| 调用了 `System.getenv` | 改成 `Settings` record | [运行时设置](settings.md) |
| 在字段或构造器里调 `Settings.get`，或字段持有 `Secret` | 改在方法内按需调用 | [运行时设置](settings.md) |
| 在长任务方法体里直接调时钟、随机数、文件、网络、`Db` 或外部库 | 放进 `save`、`retry`、`once`，或用 `job.now()` | [任务步骤](steps.md) |
| 在普通 `@Write` 里起线程、读写文件、发网络请求或调外部库 | 改成持久任务，纯计算则抽到 `@Pure` 方法 | [读和写](read-write.md) |
| 步骤没有传本类方法引用 | 写成 `job.save(this::add, id)` | [任务步骤](steps.md) |
| `think` 里传了不存在的工具名 | 核对工具名（跨类写 `"类.方法"`） | [模型工具](tools.md) |
| 线上缺少 `BLADE_SECRET` 或 `BLADE_URL` | 在部署平台配置环境变量 | [Docker 部署](docker.md) |

## 下一步

- [启动检查](startup-checks.md)
- [命令行](cli.md)
