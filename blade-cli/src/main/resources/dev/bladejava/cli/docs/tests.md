# Testing

A test starts the whole program on a real Postgres. Its name is a sentence that people read to see what works.

## Write a full-stack integration test

```java
package studio;

import dev.bladejava.Blade;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SlotsTest {
    @Test void strangersSeeSlotsButNoBookings() throws Exception {
        var program = Blade.run();
        try {
            assertEquals(200, get(program, "bookings/slots"));
            assertEquals(401, get(program, "bookings/bookings"));
        } finally {
            program.close();
        }
    }

    int get(Blade program, String action) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + program.port() + "/api/" + action)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
```

`./blade check` prints it as “Strangers see slots but no bookings”.

## What to test

- One test for each thing the person asked for.
- For each write: a second user tries to change what belongs to the first.
- For a bug, first a test that fails.

## What Blade tests by itself

In a test, each job is stopped after every recorded step and goes on from the record, and each call with a key is sent twice. The result must be the same.

Each call of a `USER` read is also made a second time by a stranger, a new user of the same test. If the stranger gets the same answer and it is not empty, the test fails and shows both. Data that is meant to be shared is `ANY_USER` or `EVERYONE`. You write nothing for any of this.

## Stub external services with Blade.run

`Blade.run(objects...)` uses the objects you pass instead of the ones it would create: a `Bookings` with a false Stripe, or settings such as `new Shop(3, true)`. Settings come only from `Blade.run`; the environment is ignored, so a test has no real key and cannot charge a card or send a mail.

A model is a `Model`: `Model.of(turns...)` answers every `think` in turn, and a turn is `Model.says(text)` or `Model.calls(action, args...)`. A `think` with no turn left fails the test. So a test of `think` costs nothing and answers the same each time.

## Run browser checks with Playwright

Playwright uses the page on a phone and on a desktop. Pictures of the pages it passes are in `data/check/`. Show them to the person together with the list of sentences.

## Limits

- `program.as(user).call(Bookings::book, slot)` runs an action as that user, with `Job` and `User` filled in. Use `program.signIn("Ann")`, `program.answer(true)`, and `program.advance(Duration.ofDays(1))` to sign in users, answer `job.ask`, and advance the clock.

## Next steps

- [Startup checks](startup-checks.md)
- [Security defaults](security.md)
