# 表结构迁移

每次改表都在 `db/` 下新增一个编号 SQL 文件。Blade 按顺序每个只跑一次。

## 新增编号 SQL 迁移文件

保存为 `src/main/resources/db/002-price.sql`，`./blade run` 会立刻执行：

```sql
alter table slot add column price numeric(10, 2) not null default 0;
```

## 本地编辑与拦截破坏性 SQL

- **想继续修改同一个文件：** 只要还没发上线就可以改。`./blade run` 发现本地库和文件对不上时，跑 `./blade db reset` 重建本地库、导入 `db/sample.sql`，同时保留你的设置。
- **想进库里看数据：** `./blade db` 直接打开 `psql`。
- **想删列或改列名：** 分两版做——先加新列并停用旧列，下一版再删旧列。

## 会破坏数据的 SQL

只要会丢数据，`drop table`、`drop column`、`truncate`、改列类型、不带 `where` 的 `delete` 或 `update` 都会被拦下；会修改存量数据的 `do` 代码块和函数也会被拒。整个文件会回滚，报错会写明哪些数据会丢。若确实有意执行，启动时传一次 `BLADE_FORCE_DB` 指定该文件名即可。

## 零停机删列保护

新版本启动时，旧版本还在接客。新版本会拿旧版本的所有 SQL 对照新表结构校验；只要有一条不兼容，就不改动数据、拒绝启动，旧版本继续照常运行。

## 限制

- 修改已经上线过的迁移文件会直接阻断启动。
- 旧版本还在跑时，新增 `not null` 列必须带默认值，否则旧版本写入会报错；空库或停机状态下无需默认值。
- 每个文件是一笔事务，不能自己写 `begin`、`commit` 或 `rollback`。
- 没有向下回滚脚本，只能新增下一个迁移文件。`sample.sql` 绝不会在线上运行。
- 启动时最多等待表锁 10 秒。
- `BLADE_FORCE_DB=002-price.sql` 只放行这一个文件（放行期间在线旧版可能受影响）；执行成功后数据库会记录该文件，之后不再需要设置。

## 下一步

- [数据库查询](database.md)
- [多台服务器](several-servers.md)
