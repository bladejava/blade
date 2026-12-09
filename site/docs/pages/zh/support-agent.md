# 做一个客服 Agent

客户提问，Agent 自动查帮助文档与订单并回答；真正退款前先请人点头。

## 创建文章表与订单表

```sql
create table article (
    id    bigint generated always as identity primary key,
    title text not null,
    text  text not null
);
create table orders (
    id     bigint generated always as identity primary key,
    buyer  bigint not null,
    item   text not null,
    status text not null default 'PAID'
);
```

## 把工具与人工审批接进 think

```java
package studio;

import dev.bladejava.*;
import java.time.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Support {
    record Article(String title, String text) {}
    record Order(long id, String item, String status) {}

    @Write(value = GUEST, limit = "20/day, 2000/day for all")
    void answer(Job job, User me, String question) {
        for (var q = Optional.of(question); q.isPresent(); q = job.hear(Duration.ofDays(1)))
            job.think(q.get(), "search", "order", "refund");
    }

    @Read(value = EVERYONE, about = "Search the help pages. Give a few words, each as %word%.")
    List<Article> search(List<String> words) {
        return Db.list(Article.class, "select title, text from article where text ilike any(?) limit 5", words);
    }

    @Read(about = "One order of this customer.") Order order(User me, long id) {
        return Db.one(Order.class, "select id, item, status from orders where id = ? and buyer = ?", id, me.id());
    }

    @Write(about = "Pay an order back. A person is asked first.") String refund(Job job, User me, long id) {
        if (!job.ask("%s wants order %d paid back. Do it?".formatted(me.name(), id))) return "The shop said no.";
        job.save(this::toRefund, id, me.id());
        return "The refund is on its way.";
    }

    void toRefund(long id, long buyer) {
        Db.run("update orders set status = 'TO_REFUND' where id = ? and buyer = ?", id, buyer);
    }
}
```

## 在 think/support/answer.md 写提示词

按类名和方法名放在 `src/main/resources/think/support/answer.md`：

```md
You answer for a small pottery shop. Be short and friendly.
Search before you answer. If you find nothing, say so.
```

## 它是怎么运作的

- 一场对话就是一个持久任务，重启不丢，超过一天没新消息自动结束。
- 页面用 `useJob(id).say(text)` 发下一句，并[实时流式展示回答](progress.md)。
- 工具以当前客户的身份运行，谁也查不到别人的订单。

## 在 /blade 配置模型

在 `/blade` 选定一个[模型](models.md)并填入密钥即可。

## 限制

- 访客登录前名下没有订单，因此 `order` 和 `refund` 不会查到任何记录。
- 这里的 `ilike` 搜索适合几千篇以内的文档，且天然支持中文（Postgres 默认全文检索不能对中文分词）。
- `TO_REFUND` 只是状态标记；若要自动原路退款，请在 `retry` 里配 `job.key()` 调 Stripe。

## 下一步

- [多轮对话](conversations.md)
- [模型工具](tools.md)
- [人工审批](ask.md)
