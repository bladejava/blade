package studio;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;

/** A photo studio: guests ask for a slot, the studio accepts, the guest pays. */
class Bookings {
    enum Status { ASKED, DECLINED, TO_PAY, PAID, EXPIRED, REFUND }
    record Slot(long id, Instant startsAt, BigDecimal price) {}
    record Booking(long id, Instant startsAt, BigDecimal price, Status status, Optional<String> payUrl) {}

    final Stripe stripe;

    Bookings() {
        this(new Stripe());
    }

    /** For tests, with a false Stripe. */
    Bookings(Stripe stripe) {
        this.stripe = stripe;
    }

    @Read(EVERYONE) List<Slot> slots() {
        return Db.list(Slot.class, """
            select id, starts_at, price from slot
            where starts_at > now() and not exists (
                select from booking where slot = slot.id and status in ('ASKED', 'TO_PAY', 'PAID'))
            order by starts_at""");
    }

    @Write(ADMIN) Slot addSlot(Instant startsAt, BigDecimal price) {
        return Db.one(Slot.class, "insert into slot(starts_at, price) values(?, ?) returning id, starts_at, price", startsAt, price);
    }

    @Read List<Booking> bookings(User me) {
        return Db.list(Booking.class, """
            select b.id, s.starts_at, s.price, b.status, b.pay_url
            from booking b join slot s on s.id = b.slot
            where b.guest = ? order by b.id desc""", me.id());
    }

    @Write(about = "Ask for a slot. The studio says yes or no, then the guest has a day to pay.")
    Status book(Job job, User me, long slot) {
        var booking = job.save(this::hold, me.id(), slot);
        if (!job.ask("%s asks for %s. Accept?".formatted(me.name(), booking.startsAt())))
            return job.save(this::decline, booking.id());
        var url = job.retry(stripe::checkout, booking, job.key());
        return job.save(this::toPay, booking.id(), url);
    }

    @Write(EVERYONE) void paid(Request request) {
        var booking = stripe.paidBooking(request); // a Problem if the signature is wrong
        Db.run("""
            update booking set status = case status when 'TO_PAY' then 'PAID' else 'REFUND' end
            where id = ? and status in ('TO_PAY', 'EXPIRED')""", booking);
    }

    @Write(at = "*/10 * * * *") void expire() { // after Stripe's page has closed
        Db.run("update booking set status = 'EXPIRED' where status = 'TO_PAY' and to_pay_at < now() - interval '1 day'");
    }

    Booking hold(long guest, long slot) {
        if (slots().stream().noneMatch(free -> free.id() == slot)) throw Problem.conflict("This slot is taken.").code("slot_taken");
        int held = Db.one(int.class, "select count(*)::int from booking where guest = ? and status in ('ASKED', 'TO_PAY')", guest);
        if (held >= 3) throw Problem.conflict("You already hold three slots.").code("too_many_held");
        return Db.one(Booking.class, """
            with b as (insert into booking(slot, guest) values(?, ?) returning *)
            select b.id, s.starts_at, s.price, b.status, b.pay_url from b join slot s on s.id = b.slot""", slot, guest);
    }

    Status decline(long booking) {
        Db.run("update booking set status = 'DECLINED' where id = ? and status = 'ASKED'", booking);
        return Status.DECLINED;
    }

    Status toPay(long booking, String url) {
        Db.run("update booking set status = 'TO_PAY', pay_url = ?, to_pay_at = now() where id = ? and status = 'ASKED'", url, booking);
        return Status.TO_PAY;
    }
}
