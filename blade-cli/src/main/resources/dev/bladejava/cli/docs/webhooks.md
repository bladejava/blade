# Webhooks and custom paths

Take calls from Stripe and others, and answer at an address you choose, with XML, a redirect or a file.

## Receive signed webhooks

A write for `EVERYONE` whose only parameter is a `Request`. It checks the signature itself:

```java
package studio;

import dev.bladejava.*;
import static dev.bladejava.Who.*;

class Forms {
    record Hook(Secret secret) implements Settings {}
    record Sent(String email) {}

    @Write(EVERYONE) void formSent(Request request) {
        var right = request.hmac(Settings.get(Hook.class).secret(), request.body());
        if (!right.equals(request.header("X-Signature"))) throw new Problem("Wrong signature.");
        var sent = Json.read(request.body(), Sent.class);
        Db.run("insert into lead (email) values (?) on conflict do nothing", sent.email());
    }
}
```

The other service calls `POST /api/forms/formSent`. Services send the same event more than once, so write SQL that does no harm the second time.

## Serve custom paths and non-JSON responses

```java
package studio;

import dev.bladejava.*;
import java.util.*;
import static dev.bladejava.Who.*;

class Feed {
    record Post(long id, String title) {}

    @Read(value = EVERYONE, path = "/feed.xml") Response feed() {
        var xml = new StringBuilder("<rss version=\"2.0\"><channel><title>Studio</title>");
        for (var post : Db.list(Post.class, "select id, title from post order by id desc limit 20"))
            xml.append("<item><guid>").append(post.id()).append("</guid></item>");
        return Response.of("application/rss+xml", xml + "</channel></rss>");
    }

    @Read(value = EVERYONE, path = "/go/{id}") Response go(long id) {
        return Response.redirect(Db.one(String.class, "select url from link where id = ?", id));
    }

    @Write(path = "DELETE /v1/links/{id}") void removeLink(User me, long id) {
        Db.run("delete from link where id = ? and owner = ?", id, me.id());
    }
}
```

`Response.of(type, text or bytes)` and `Response.redirect(url)` can be followed by `.status(code)` and `.header(name, value)`.

`@Prefix("/v1/links")` on a class puts all its methods there. A `path` then starts after it: `"/"`, `"/{id}"`, `"DELETE /{id}"`.

## Read headers, query params and HMAC

`body()`, `header(name)`, `query(name)`, `ip()`, `hmac(secret, text)`. Any method without `Job` can take one.

## Limits

- A webhook takes any POST up to 1 MB. It has no check of the origin and no rate limit, so check the signature first.
- A webhook cannot take a `Job`. To start long work use `Job.start`, to pass news to a waiting job use `Job.say`. See [news from outside](hear.md).
- `/blade`, `/mcp`, `/health` and `/api/blade` are taken.

## Next steps

- [Accept payments with Stripe](stripe.md)
- [External events](hear.md)
- [HTTP API](http-api.md)
