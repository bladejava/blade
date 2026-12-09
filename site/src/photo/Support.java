package helper;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.math.BigDecimal;
import java.util.List;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;

/** A customer support agent that searches Postgres full-text docs and asks a human before refunding orders. */
class Support {
    enum OrderStatus { PAID, REFUNDED }
    record Doc(long id, String title, String body) {}
    record Order(long id, String item, BigDecimal amount, OrderStatus status) {}

    @Write(ADMIN)
    Doc addDoc(String title, String body) {
        return Db.one(Doc.class, "insert into doc(title, body) values(?, ?) returning id, title, body", title, body);
    }

    @Read(value = ANY_USER, about = "Search help center documents using Postgres full-text search.")
    List<Doc> search(String query) {
        return Db.list(Doc.class, """
                select id, title, body from doc
                where to_tsvector('english', title || ' ' || body) @@ plainto_tsquery('english', ?)
                order by ts_rank(to_tsvector('english', title || ' ' || body), plainto_tsquery('english', ?)) desc, id
                limit 5""", query, query);
    }

    @Write(about = "Place a new customer order.")
    Order placeOrder(User me, String item, BigDecimal amount) {
        return Db.one(Order.class, """
                insert into orders(customer, item, amount) values(?, ?, ?)
                returning id, item, amount, status""", me.id(), item, amount);
    }

    @Read(about = "List the signed-in customer's orders.")
    List<Order> myOrders(User me) {
        return Db.list(Order.class, "select id, item, amount, status from orders where customer = ? order by id desc", me.id());
    }

    @Write(about = "Refund one of the customer's paid orders. An admin says yes first.")
    Order refund(Job job, User me, long orderId) {
        var order = job.save(this::loadOwnPaidOrder, me.id(), orderId);
        var question = "Refund $%s to %s?".formatted(order.amount(), me.name());
        if (job.ask(question))
            return job.save(this::markRefunded, order.id());
        throw new Problem("The shop said no. Nothing was refunded.");
    }

    @Write(value = ANY_USER, about = "Ask the support agent a question. It searches docs and asks before refunding.")
    String answer(Job job, String question) {
        return job.think(question, "search", "myOrders", "refund");
    }

    Order loadOwnPaidOrder(long customerId, long orderId) {
        var order = Db.list(Order.class,
                "select id, item, amount, status from orders where id = ? and customer = ?", orderId, customerId)
                .stream().findFirst()
                .orElseThrow(() -> new Problem("Order #" + orderId + " not found."));
        if (order.status() != OrderStatus.PAID) {
            throw new Problem("Order #" + orderId + " has already been refunded.");
        }
        return order;
    }

    Order markRefunded(long orderId) {
        return Db.one(Order.class,
                "update orders set status = 'REFUNDED' where id = ? and status = 'PAID' returning id, item, amount, status",
                orderId);
    }
}
