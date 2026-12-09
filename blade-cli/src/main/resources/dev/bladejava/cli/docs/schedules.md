# Scheduled tasks

`@Write(at = "0 9 * * *")` runs a method at that time, once however many servers there are.

## Schedule a method with a cron expression

```java
package studio;

import dev.bladejava.*;

class Cleanup {
    @Write(at = "*/10 * * * *") void expire() {
        Db.run("update booking set status = 'EXPIRED' where status = 'TO_PAY' and to_pay_at < now() - interval '1 day'");
    }
}
```

The five fields are minute, hour, day of the month, month and day of the week, in UTC. `0 1 * * *` is nine in the morning in Beijing.

## Common schedule patterns

- **It calls other services or takes long:** take a `Job`. See [jobs](jobs.md).
- **Another time without a release:** change it on `/blade`. From then on the page decides, with a button to go back to what the code says.

## Limits

- The method takes nothing, or only a `Job`. By hand only an admin can call it.
- A time that passed while no server ran is made up for once, not once for each time missed.

## Next steps

- [Durable jobs](jobs.md)
- [Runtime settings](settings.md)
- [Multiple servers](several-servers.md)
