package helper;

import dev.bladejava.Blade;
import dev.bladejava.Model;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HelperTest {

    @Test
    void agentSearchesDocumentsAndAnswersCustomerQuestion() {
        var model = Model.of(
                Model.calls("search", "return policy"),
                Model.says("You can return any unopened item within 30 days for a full refund."));
        try (var blade = Blade.run(model)) {
            var admin = blade.signIn("Admin");
            var ann = blade.signIn("Ann");

            blade.as(admin).call(Support::addDoc, "Return Policy", "Unopened items may be returned within 30 days for a full refund.");
            blade.as(admin).call(Support::addDoc, "Shipping", "Standard shipping takes 3 to 5 business days.");

            var hits = blade.as(ann).call(Support::search, "return");
            assertEquals(1, hits.size());
            assertEquals("Return Policy", hits.getFirst().title());

            var answer = blade.as(ann).call(Support::answer, "What is your return policy?");
            assertEquals("You can return any unopened item within 30 days for a full refund.", answer);
        }
    }

    @Test
    void agentAsksAdminBeforeRefundingAnOrderAndCompletesWhenApproved() {
        var model = Model.of(
                Model.calls("myOrders"),
                Model.calls("refund", 1L),
                Model.says("Your refund for order #1 ($49.00) has been approved and completed."));
        try (var blade = Blade.run(model)) {
            blade.signIn("Admin");
            var ann = blade.signIn("Ann");
            var order = blade.as(ann).call(Support::placeOrder, "Studio Lamp", new BigDecimal("49.00"));
            assertEquals(Support.OrderStatus.PAID, order.status());

            // Calling support pauses on job.ask inside refund tool -> returns null while waiting
            assertNull(blade.as(ann).call(Support::answer, "Please refund my Studio Lamp order."));
            // Order is still PAID before admin approves
            assertEquals(Support.OrderStatus.PAID, blade.as(ann).call(Support::myOrders).getFirst().status());

            // Admin approves -> refund executes and agent confirms
            blade.answer(true);
            assertEquals(Support.OrderStatus.REFUNDED, blade.as(ann).call(Support::myOrders).getFirst().status());
        }
    }

    @Test
    void agentLeavesOrderPaidWhenAdminDeclinesRefund() {
        var model = Model.of(
                Model.calls("refund", 1L),
                Model.says("Sorry, our team could not approve the refund for order #1."));
        try (var blade = Blade.run(model)) {
            blade.signIn("Admin");
            var ann = blade.signIn("Ann");
            blade.as(ann).call(Support::placeOrder, "Tripod", new BigDecimal("89.00"));

            assertNull(blade.as(ann).call(Support::answer, "Refund order 1"));
            blade.answer(false);

            assertEquals(Support.OrderStatus.PAID, blade.as(ann).call(Support::myOrders).getFirst().status());
        }
    }

    @Test
    void customerCannotRefundAnotherCustomersOrderThroughTheAgent() {
        var model = Model.of(
                Model.calls("refund", 1L),
                Model.says("I could not find order #1 on your account."));
        try (var blade = Blade.run(model)) {
            blade.signIn("Admin");
            var ann = blade.signIn("Ann");
            var bob = blade.signIn("Bob");
            blade.as(ann).call(Support::placeOrder, "Camera Lens", new BigDecimal("399.00"));

            var answer = blade.as(bob).call(Support::answer, "Refund order #1 please");
            assertEquals("I could not find order #1 on your account.", answer);
            assertEquals(Support.OrderStatus.PAID, blade.as(ann).call(Support::myOrders).getFirst().status());
        }
    }
}
