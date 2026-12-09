# Build a booking app with payments

Guests ask for a time, the owner says yes, the guest pays. One class and two tables.

## Create the slot and booking tables

```sql
create table slot (
    id        bigint generated always as identity primary key,
    starts_at timestamptz not null,
    price     numeric(10, 2) not null
);
create table booking (
    id        bigint generated always as identity primary key,
    slot      bigint not null references slot,
    guest     bigint not null,
    status    text not null default 'ASKED',
    pay_url   text,
    to_pay_at timestamptz
);
create unique index on booking (slot) where status in ('ASKED', 'TO_PAY', 'PAID');
```

## Handle booking, approval and payment

```java
package studio;

import dev.bladejava.*;
import java.math.*;
import java.time.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Bookings {
    enum Status { ASKED, DECLINED, TO_PAY, PAID, EXPIRED, REFUND }
    record Slot(long id, Instant startsAt, BigDecimal price) {}
    record Booking(long id, Instant startsAt, BigDecimal price, Status status, Optional<String> payUrl) {}

    final Stripe stripe = new Stripe();

    @Read(EVERYONE) List<Slot> slots() {
        return Db.list(Slot.class, """
            select id, starts_at, price from slot
            where starts_at > now() and not exists (
                select from booking where slot = slot.id and status in ('ASKED', 'TO_PAY', 'PAID'))
            order by starts_at""");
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
        var booking = stripe.paidBooking(request);
        Db.run("""
            update booking set status = case status when 'TO_PAY' then 'PAID' else 'REFUND' end
            where id = ? and status in ('TO_PAY', 'EXPIRED')""", booking);
    }

    @Write(at = "*/10 * * * *") void expire() {
        Db.run("update booking set status = 'EXPIRED' where status = 'TO_PAY' and to_pay_at < now() - interval '1 day'");
    }

    Booking hold(long guest, long slot) {
        if (Db.one(Long.class, "select count(*) from booking where guest = ? and status in ('ASKED', 'TO_PAY')", guest) >= 3)
            throw Problem.conflict("You already hold three slots.").code("too_many_held");
        if (Db.one(Long.class, "select count(*) from booking where slot = ? and status in ('ASKED', 'TO_PAY', 'PAID')", slot) > 0)
            throw Problem.conflict("This slot is taken.").code("slot_taken");
        return Db.one(Booking.class, """
            with b as (insert into booking (guest, slot) values (?, ?) returning *)
            select b.id, s.starts_at, s.price, b.status, b.pay_url from b join slot s on s.id = b.slot""", guest, slot);
    }

    Status decline(long id) {
        return Db.one(Status.class, "update booking set status = 'DECLINED' where id = ? and status = 'ASKED' returning status", id);
    }

    Status toPay(long id, String url) {
        return Db.one(Status.class, """
            update booking set status = 'TO_PAY', pay_url = ?, to_pay_at = now()
            where id = ? and status = 'ASKED' returning status""", url, id);
    }
}
```

The class `Stripe` is in [Stripe](stripe.md).

## List slots and trigger booking

```tsx
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "./blade"; // generated from the Java methods
import { mutation, query } from "./blade.react";

export function Slots() {
  const slots = useQuery(query(api.bookings.slots));
  const book = useMutation(mutation(api.bookings.book));
  return slots.data?.map(slot =>
    <button key={slot.id} onClick={() => book.mutate({ slot: slot.id })}>{slot.startsAt}</button>);
}
```

## What is covered

- Two guests want the same slot: the second gets 409 with code `slot_taken`, “This slot is taken.”
- The server restarts while the owner thinks: the question is still there.
- The guest does not pay for a day: the slot is free again.
- The payment comes too late: the booking shows `REFUND`.

## Limits

- `REFUND` is a note for you. Pay the money back in Stripe.

## Next steps

- [Accept payments with Stripe](stripe.md)
- [Human approvals](ask.md)
- [Scheduled tasks](schedules.md)
