# 类型和校验

参数的类型就是校验，错的值进不了方法。

## 用 Java 类型和 record 校验输入

```java
package studio;

import dev.bladejava.*;
import java.math.*;
import java.time.*;
import java.util.*;

class Orders {
    enum Size { S, M, L }
    record Item(String name, Size size, int count) {
        Item { if (count < 1) throw new Problem("Order at least one."); }
    }

    @Write long order(User me, List<Item> items, LocalDate day, Optional<String> note) {
        return Db.one(Long.class, "insert into orders (buyer, items, day, note) values (?, ?, ?, ?) returning id",
            me.id(), Json.write(items), day, note);
    }
}
```

| 类型 | 在 JSON 里 |
|---|---|
| `String`、`int`、`double`、`boolean` 及其包装类 | 文本、数字、真假 |
| `long` | 不超过 2^53 的数字，更大就报错 |
| `BigDecimal` | 文本，免得被 JavaScript 四舍五入 |
| 枚举、`LocalDate`、`Instant`、`UUID` | 文本 |
| record、`Map<String, T>` | 对象 |
| `List<T>` | 列表。写在地址里就重复名字：`?tag=a&tag=b` |
| `Optional<T>` | 可以不传 |
| `Upload` | [文件](files.md) |
| `Json` | 任意 JSON，原样保留 |

## 调用方看到什么

少传或传错参数，返回 400 并写明是哪一个，表单就能把错误显示在对应位置：

```json
{"error": "message", "field": "day"}
```

## 限制

- 只有 `Optional` 参数可以不传。
- 多传的参数会被拒绝，record 里面也一样。
- `Secret` 不能当参数或返回值。
- 返回 `void` 就是 204。

## 继续阅读

- [读和写](read-write.md)
- [数据读取和表单报错](forms.md)
- [HTTP API](http-api.md)
