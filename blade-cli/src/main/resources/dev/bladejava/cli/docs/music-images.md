# Call music and image models

Music, images and video have no common protocol. Write one class that calls the service, and ask again until the result is there.

## Poll an async media API in a job

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;

class Songs {
    final Music music = new Music();

    @Write String song(Job job, User me, String idea) {
        var id = job.retry(music::start, idea, job.key());
        while (!job.retry(music::ready, id)) job.sleep(Duration.ofSeconds(10));
        return job.retry(music::url, id);
    }
}

class Music { // the addresses and fields are an example; take them from your service
    record MusicKeys(Secret key) implements Settings {}
    record Song(String id, String status, String url) {}
    record Order(String prompt) {}

    final HttpClient http = HttpClient.newHttpClient();

    String start(String idea, String key) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create("https://api.music.example/songs"))
            .header("Idempotency-Key", key).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(new Order(idea))))).id();
    }

    boolean ready(String id) throws IOException, InterruptedException { return get(id).status().equals("done"); }

    String url(String id) throws IOException, InterruptedException { return get(id).url(); }

    Song get(String id) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create("https://api.music.example/songs/" + id)));
    }

    Song send(HttpRequest.Builder request) throws IOException, InterruptedException {
        var key = Settings.get(MusicKeys.class).key().value();
        var answer = http.send(request.header("Authorization", "Bearer " + key).build(), HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() >= 300) throw new IOException("The music service answered " + answer.statusCode());
        return Json.read(answer.body(), Song.class);
    }
}
```

After a restart it goes on where it was and does not order the song again.

## If the service takes no key

Then `retry` could order twice. Use `once` in the first line: if the server dies during that call, [a person says](stuck.md) whether it went through.

## Save generated files to Postgres

Addresses from such services often stop working. Load the bytes in a `retry` and keep them as an [upload](files.md) with `Upload.of`.

## Limits

- **Suno has no public API you can sign up for.** As of November 2026 there are only applications for a few partners (Digital Music News, 3 July 2026). Use a service with an official API.
- These calls are not part of the [token limit](spending.md). Put a `limit` on the method.
- A song that fails at the service never gets `done`. Check for that status and throw a `Problem`.

## Next steps

- [Build a paid photo tool](photo-tool.md)
- [Job steps (save, retry, once)](steps.md)
- [Runtime settings](settings.md)
