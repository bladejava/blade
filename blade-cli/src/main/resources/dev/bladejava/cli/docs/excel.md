# Export data to Excel

A read with its own address answers with an `.xlsx` file, made by Apache POI.

## Add Apache POI to pom.xml

In `pom.xml`:

```xml
<dependency>
  <groupId>org.apache.poi</groupId>
  <artifactId>poi-ooxml</artifactId>
  <version>5.4.1</version>
</dependency>
```

## Create the expenses table

```sql
create table orders (
    id    bigint generated always as identity primary key,
    buyer bigint not null,
    item  text not null,
    price numeric(10, 2) not null
);
```

## Stream an .xlsx download from a read

```java
package studio;

import dev.bladejava.*;
import java.io.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

class Export {
    record Order(long id, String item, double price) {}

    @Read(path = "/orders.xlsx") Response ordersFile(User me) throws IOException {
        try (var book = new SXSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("Orders");
            var n = 0;
            var head = sheet.createRow(n++);
            head.createCell(0).setCellValue("Number");
            head.createCell(1).setCellValue("Item");
            head.createCell(2).setCellValue("Price");
            for (var order : Db.list(Order.class, "select id, item, price from orders where buyer = ? order by id", me.id())) {
                var row = sheet.createRow(n++);
                row.createCell(0).setCellValue(order.id());
                row.createCell(1).setCellValue(order.item());
                row.createCell(2).setCellValue(order.price());
            }
            book.write(out);
            return Response.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray())
                .header("Content-Disposition", "attachment; filename=orders.xlsx");
        }
    }
}
```

On the page it is a link:

```tsx
export const Download = () => <a href="/orders.xlsx">Excel</a>;
```

## Why export runs in @Read

A read may use any library. A write may not.

## Limits

- The whole file is in memory. For hundreds of thousands of rows make it in a [job](jobs.md) with `retry`, and keep it as an [upload](files.md).
- `double` is fine for showing a price, not for adding up money.

## Next steps

- [Webhooks and custom paths](webhooks.md)
- [File uploads](files.md)
- [Build an internal approvals app](approvals.md)
