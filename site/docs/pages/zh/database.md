# 数据库查询

直接写 Postgres SQL，查询结果自动映射成 Java record。每一条语句都在程序启动前做真实校验。

## 查询与更新数据表

```java
package studio;

import dev.bladejava.*;
import java.math.*;
import java.util.*;

class Products {
    record Product(long id, String name, BigDecimal price) {}

    @Read List<Product> cheap(User me, BigDecimal below) {
        return Db.list(Product.class, "select id, name, price from product where owner = ? and price < ?", me.id(), below);
    }

    @Write Product addProduct(User me, String name, BigDecimal price) {
        return Db.one(Product.class, "insert into product (owner, name, price) values (?, ?, ?) returning id, name, price",
            me.id(), name, price);
    }

    @Write void rename(User me, long id, String name) {
        Db.run("update product set name = ? where id = ? and owner = ?", name, id, me.id());
    }
}
```

| 调用 | 用途 |
|---|---|
| `Db.list(Type, sql, args...)` | 返回任意多行 |
| `Db.one(Type, sql, args...)` | 恰好一行。没有返回 404 `not_found`，多于一行报错 |
| `Db.run(sql, args...)` | 写入与修改 |
| `Db.page(Type, paging, sql, args...)` | 页码分页与总数，见下文 |
| `Db.after(Type, paging, sql, args...)` | 游标分页（取上一批之后的数据），适合“加载更多” |

## 常用查询模式

- 列名按名字匹配 record 字段：`starts_at` 对应 `startsAt`。
- 只取一列：`Db.one(Long.class, "select count(*) from product")`。
- 传列表：`where id = any(?)` 配一个 `List`。
- `jsonb` 列可直接映射为 record、`Map` 或 `Json`；数组列映射为 `List`。
- 查用户姓名和邮箱：直接 join 视图 `users(id, name, email)`。
- 关键词搜索：`where name ilike any(?)` 配词列表（如 `%cup%`）。中文也适用，几千行以内够快。
- 可选筛选条件：见[可选 SQL 子句](optional-sql.md)。

## 分页查询

```java
@Read Page<Product> products(User me, Paging paging) {
    return Db.page(Product.class, paging, "select id, name, price from product where owner = ? order by id", me.id());
}

@Read Slice<Product> newest(User me, Paging paging) {
    return Db.after(Product.class, paging, "select id, name, price from product where owner = ? order by id desc", me.id());
}
```

- 调用方对 `Page` 传 `page` 和 `size`，对 `Slice` 传 `after` 和 `size`。`size` 默认 20，最大 100。
- `Page` 包含 `items`、`total`、`page` 和 `size`。`Slice` 包含 `items` 和 `next`：把 `next` 作为下一次的 `after` 继续取；到末尾时为空。
- SQL 必须带 `order by`，且不能自己写 `limit` 或 `offset`，由 Blade 自动补齐。
- 用 `after` 时，`order by` 里的每一列都必须出现在返回结果和 record 字段中、不可为 null、排序方向一致，且最后一列必须有唯一索引（例如 `id`）；不允许窗口函数。不满足时启动阶段会直接指出原因。
- `after` 只扫游标之后的数据，长列表依然稳定高速；`page` 每次都会统计总行数。
- 在测试里使用：`Paging.page(1, 20)` 或 `Paging.after(slice.next().get(), 20)`。

## 本机与线上 Postgres

本机跑 `./blade run` 时会自动拉起一个 Postgres。线上通过 `DATABASE_URL` 连接，格式为 `postgres://user:password@host/name`。

## 限制

- SQL 文本必须是编译期常量，杜绝 SQL 注入。
- `Db` 可在 `@Read`、不带 `Job` 的 `@Write` 以及 `save` 里读写；在 `retry` 和 `once` 里只能读。
- 只要有一条语句失败，整笔事务都会回滚，哪怕你 catch 住了异常。
- 禁止使用 `blade_` 开头的表名。每个应用使用自己独立的数据库。
- Postgres 自带全文检索不能对中文分词。

## 下一步

- [表结构迁移](tables.md)
- [可选 SQL 子句](optional-sql.md)
- [类型与校验](types.md)
- [备份与恢复](backups.md)
