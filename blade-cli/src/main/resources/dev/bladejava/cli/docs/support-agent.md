# Build a support agent

A customer asks, the agent looks things up and answers. Before a refund, a person says yes.

## Create order and refund tables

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

## Wire tools and human approval into think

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

## Define agent instructions in think/support/answer.md

`src/main/resources/think/support/answer.md`, named after the class and the action:

```md
You answer for a small pottery shop. Be short and friendly.
Search before you answer. If you find nothing, say so.
```

## How it works

- One job is one conversation. It survives a restart and ends after a day without a message.
- The page sends the next message with `useJob(id).say(text)` and shows the answer [as it is written](progress.md).
- The tools run with the customer’s rights, so nobody sees the orders of somebody else.

## Configure the model on /blade

Choose a [model](models.md) and enter its key on `/blade`.

## Limits

- A guest has no orders until they sign in. `order` and `refund` then have nothing to show.
- This search is for up to a few thousand articles. It works for Chinese, which the full-text search of Postgres does not split into words.
- `TO_REFUND` is a note. To pay back by itself, call Stripe with `retry` and `job.key()`.

## Next steps

- [Multi-turn conversations](conversations.md)
- [Model tools](tools.md)
- [Human approvals](ask.md)
