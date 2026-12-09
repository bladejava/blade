# Types and validation

The types of your parameters are the checks. A wrong value never reaches the method.

## Use Java types and records for input validation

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

| Type | In JSON |
|---|---|
| `String`, `int`, `double`, `boolean` and their boxes | Text, number, true or false |
| `long` | A number up to 2^53. A larger one is an error |
| `BigDecimal` | Text, so JavaScript cannot round it |
| enum, `LocalDate`, `Instant`, `UUID` | Text |
| record, `Map<String, T>` | An object |
| `List<T>` | A list. In an address it repeats its name: `?tag=a&tag=b` |
| `Optional<T>` | May be left out |
| `Upload` | A [file](files.md) |
| `Json` | Any JSON, kept as it is |

## What the caller sees

A missing or wrong argument answers 400 and names it, so a form can show the error in the right place:

```json
{"error": "message", "code": "invalid", "field": "day"}
```

## Limits

- Only `Optional` parameters may be left out.
- Unknown arguments are rejected, also inside records.
- A `Secret` cannot be an argument or a result.
- `void` answers 204.

## Next steps

- [Reads and writes](read-write.md)
- [Data loading and form errors](forms.md)
- [HTTP API](http-api.md)
