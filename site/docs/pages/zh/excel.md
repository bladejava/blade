# 导出数据到 Excel

一个带自定义地址的读方法，用 Apache POI 生成并返回 `.xlsx` 文件。

## 在 pom.xml 中添加 Apache POI

写进 `pom.xml`：

```xml
<dependency>
  <groupId>org.apache.poi</groupId>
  <artifactId>poi-ooxml</artifactId>
  <version>5.4.1</version>
</dependency>
```

## 创建费用表

```sql
create table orders (
    id    bigint generated always as identity primary key,
    buyer bigint not null,
    item  text not null,
    price numeric(10, 2) not null
);
```

## 在读方法中生成 .xlsx 下载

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

页面上就是一个链接：

```tsx
export const Download = () => <a href="/orders.xlsx">Excel</a>;
```

## 为什么导出放在 @Read 中

读方法可以用任何库，写方法不行。

## 限制

- 整个文件都在内存里。几十万行以上，放进[长任务](jobs.md)用 `retry` 生成，再存成[文件](files.md)。
- `double` 用来显示价格可以，别拿来算钱。

## 继续阅读

- [Webhook 和自定义路径](webhooks.md)
- [文件上传](files.md)
- [做一个内部审批应用](approvals.md)
