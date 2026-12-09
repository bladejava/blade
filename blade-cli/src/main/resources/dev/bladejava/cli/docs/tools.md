# Model tools

The tools of a model are your own methods. Name them after the question.

## Expose actions as model tools

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Help {
    record Order(long id, String status) {}

    @Write String help(Job job, User me, String question) {
        return job.think(question, "orders", "cancel");
    }

    @Read(about = "The orders of this customer.") List<Order> orders(User me) {
        return Db.list(Order.class, "select id, status from orders where buyer = ?", me.id());
    }

    @Write(about = "Cancel an order. A person is asked first.") String cancel(Job job, User me, long id) {
        if (!job.ask("%s wants to cancel order %d. Allow?".formatted(me.name(), id))) return "The shop said no.";
        job.save(this::cancelled, id, me.id());
        return "Cancelled";
    }

    void cancelled(long id, long buyer) {
        Db.run("update orders set status = 'CANCELLED' where id = ? and buyer = ?", id, buyer);
    }
}
```

## How tool calls execute and record

- The model decides when to call them. Each call is a recorded step.
- A tool without `Job` is a `save`. One with `Job` runs inside this job, so it can [ask](ask.md) first.
- Tools run as the user who started the job, with that user’s rights.
- `about` tells the model what the name does not say.

## Limits

- The names are constants and are checked at startup. A tool of another class is written `"orders.cancel"`.
- A model can be talked into things. Put `ask` in front of whatever costs money or cannot be undone.

## Next steps

- [Model calls](models.md)
- [Human approvals](ask.md)
- [Build a support agent](support-agent.md)
- [MCP server](mcp.md)
