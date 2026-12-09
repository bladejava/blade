package dev.bladejava.internal.model;

import dev.bladejava.Response;
import dev.bladejava.Upload;

import java.util.Map;

/** What a caller gets back. Failures are exceptions. */
public sealed interface Answer {
    /** The result, as JSON text. */
    public record Done(String json) implements Answer {}

    /** A custom non-JSON HTTP response. */
    public record Responded(Response response) implements Answer {}

    /** A direct Upload response served from a custom path. */
    public record FileReply(Upload upload) implements Answer {}

    /** A job that is not over. */
    public record NotOver(long job, String state) implements Answer {
        public Map<String, Object> toJson() {
            return JsonCodec.object("job", job, "state", state);
        }
    }
}
