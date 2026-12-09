# Logs, errors and OpenTelemetry

Logs go to the standard output, errors are grouped on `/blade`, and one variable sends traces anywhere.

## Structured request and step logs

One line for each request, step and error: text on your own computer, JSON online. Each has the request, the user and the job. Your own lines get the same:

```java
package studio;

import dev.bladejava.*;

class Orders {
    static final System.Logger log = System.getLogger("orders");

    @Write void order(User me, long item) {
        Db.run("insert into orders (buyer, item) values (?, ?)", me.id(), item);
        log.log(System.Logger.Level.INFO, "Ordered");
    }
}
```

SLF4J works too. SQL that takes over half a second is logged. Arguments, results and secrets never are.

## Grouped server and page errors

`/blade` groups errors of the server and of the page by place in the code, with how often and since when. Set `BLADE_ALERT_URL` there, and a new one sends a POST.

Every answer has a `Request-Id`, and a 500 shows it. Search the log for it.

## Export traces with OpenTelemetry

```sh
OTEL_EXPORTER_OTLP_ENDPOINT=https://otel.example.com
```

Requests, SQL, steps and model calls with their tokens then go to any OpenTelemetry service, as OTLP over HTTP. There is nothing to install.

## Limits

- Blade keeps no log files. Your platform does.
- On your own computer your agent can read logs, errors and jobs. Online it cannot yet.

## Next steps

- [Stuck jobs and recovery](stuck.md)
- [Multiple servers](several-servers.md)
- [Environment variables](environment.md)
