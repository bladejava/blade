# Database queries

You write SQL for Postgres, and rows become records. Every statement is checked before the program starts.

## Query and update tables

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

| Call | For |
|---|---|
| `Db.list(Type, sql, args...)` | Any number of rows |
| `Db.one(Type, sql, args...)` | Exactly one row. None answers 404 `not_found`, several are an error |
| `Db.run(sql, args...)` | Changes |
| `Db.page(Type, paging, sql, args...)` | One numbered page and the total, see below |
| `Db.after(Type, paging, sql, args...)` | The rows after the last one read, for "load more" |

## Common query patterns

- Columns fit record parts by name: `starts_at` goes to `startsAt`.
- One column: `Db.one(Long.class, "select count(*) from product")`.
- A list: `where id = any(?)` with a `List`.
- A `jsonb` column fits a record, `Map` or `Json`, an array fits a `List`.
- Names of people: join the view `users(id, name, email)`.
- Search: `where name ilike any(?)` with a `List` of words such as `%cup%`. It works for Chinese too, up to a few thousand rows.
- Optional filters: see [optional SQL](optional-sql.md).

## A page at a time

```java
@Read Page<Product> products(User me, Paging paging) {
    return Db.page(Product.class, paging, "select id, name, price from product where owner = ? order by id", me.id());
}

@Read Slice<Product> newest(User me, Paging paging) {
    return Db.after(Product.class, paging, "select id, name, price from product where owner = ? order by id desc", me.id());
}
```

- The caller sends `page` and `size` to a `Page`, or `after` and `size` to a `Slice`. `size` is 20 unless given, at most 100.
- A `Page` has `items`, `total`, `page` and `size`. A `Slice` has `items` and `next`: send it as `after` for the rows that follow. It is empty after the last row.
- The SQL needs an `order by` and no `limit` or `offset`: Blade adds them.
- For `after`, every column of the `order by` is in the result and in the record, is not null, and sorts the same way, and the last one has a unique index, such as `id`. A window function is refused. Startup says which of these is wrong.
- `after` reads only the rows after the cursor, so it stays fast on a long list; `page` counts all rows each time.
- In a test: `Paging.page(1, 20)` or `Paging.after(slice.next().get(), 20)`.

## Local and production Postgres

On your own computer `./blade run` starts one. Online it is `DATABASE_URL`, written `postgres://user:password@host/name`.

## Limits

- The SQL text must be a constant, so nobody can inject anything into it.
- `Db` works in `@Read`, in `@Write` without `Job`, and in `save`. Inside `retry` and `once` it can only read.
- A statement that failed undoes the whole transaction, also when you catch the exception.
- Table names that start with `blade_` are refused. Each program has its own database.
- The full-text search of Postgres does not split Chinese into words.

## Next steps

- [Schema migrations](tables.md)
- [Optional SQL clauses](optional-sql.md)
- [Types and validation](types.md)
- [Backups and restore](backups.md)
