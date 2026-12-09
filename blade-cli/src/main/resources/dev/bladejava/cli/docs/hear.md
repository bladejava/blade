# External events

A job can wait for the next message of its user, or for news from another service.

## Wait for a webhook event

The job listens for a key. A [webhook](webhooks.md) passes the news on with the same key:

```java
package studio;

import dev.bladejava.*;
import java.time.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Parcels {
    record Delivered(String parcel, String signedBy) {}
    record Carrier(Secret secret) implements Settings {}

    @Write(ADMIN) String follow(Job job, String parcel) {
        Optional<Delivered> news = job.hear(Delivered.class, "parcel-" + parcel, Duration.ofDays(14));
        return news.map(n -> "Signed by " + n.signedBy()).orElse("Lost");
    }

    @Write(EVERYONE) void delivered(Request request) {
        var right = request.hmac(Settings.get(Carrier.class).secret(), request.body());
        if (!right.equals(request.header("X-Signature"))) throw new Problem("Wrong signature.");
        var news = Json.read(request.body(), Delivered.class);
        Job.say("parcel-" + news.parcel(), news);
    }
}
```

`Job.say` is part of the webhook’s transaction. News that comes before anybody listens waits for 30 days.

## Wait for the next user message

`job.hear(Duration.ofDays(1))` gives the next message of the user who started the job, or an empty `Optional` when none comes in time. The page sends it with `useJob(id).say(text)`. See [conversations](conversations.md).

## Limits

- Check the signature before `Job.say`. A webhook is open to everyone.
- What a user says while the job does not listen waits its turn.

## Next steps

- [Webhooks and custom paths](webhooks.md)
- [Multi-turn conversations](conversations.md)
- [Human approvals](ask.md)
