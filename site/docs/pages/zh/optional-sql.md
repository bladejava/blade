# 可选 SQL 条件

花括号里的部分，值为空就省略。一个搜索表单只要一句常量 SQL。

## 安全编写动态查询条件

```java
package studio;

import dev.bladejava.*;
import java.math.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Homes {
    record Home(long id, String city, BigDecimal price) {}

    @Read(EVERYONE) List<Home> homes(Optional<String> city, Optional<BigDecimal> below, boolean cheapFirst) {
        return Db.list(Home.class, """
            select id, city, price from home
            where true {and city = ?} {and price < ?} {order by price}""", city, below, cheapFirst);
    }
}
```

| 这一段 | 参数 |
|---|---|
| `{and city = ?}` | 一个 `Optional`，空的就省略这一段 |
| `{order by price}` | 没有 `?`，所以传 `boolean` |

参数按各段的先后顺序传。

## 限制

- 启动时检查「全省略」和「只带其中一段」，不检查每一种组合。
- 整句仍是常量。列名不能由调用方传，每种排序写一段。

## 继续阅读

- [数据库查询](database.md)
- [类型和校验](types.md)
