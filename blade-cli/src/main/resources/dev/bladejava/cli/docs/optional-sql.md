# Optional SQL clauses

Parts of a statement in braces are left out when their value is empty, so a search form is one constant text.

## Write dynamic filters safely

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

| Part | Argument |
|---|---|
| `{and city = ?}` | An `Optional`. Empty leaves the part out |
| `{order by price}` | A `boolean`, because it has no `?` |

Arguments stand in the order of the parts.

## Limits

- Startup checks the statement without any part and with each one, not every combination.
- The text is still a constant. Column names cannot come from the caller; write one part for each order.

## Next steps

- [Database queries](database.md)
- [Types and validation](types.md)
