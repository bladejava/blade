# 模型工具

模型的工具就是你自己的方法，在问题后面写上名字。

## 把方法暴露为模型工具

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

## 工具调用的执行与记录

- 什么时候调由模型决定。每次调用都是有记录的一步。
- 不带 `Job` 的工具按 `save` 跑。带 `Job` 的在同一个任务里跑，所以可以先[问人](ask.md)。
- 工具用启动任务的用户的身份和权限跑。
- 名字说不清的，用 `about` 告诉模型。

## 限制

- 名字必须是常量，启动时会检查。调用其他类的方法写成 `"orders.cancel"`。
- 模型可能被人说动。花钱的、撤不回的，前面都加 `ask`。

## 继续阅读

- [模型调用](models.md)
- [人工审批](ask.md)
- [做一个客服 Agent](support-agent.md)
- [MCP 服务](mcp.md)
