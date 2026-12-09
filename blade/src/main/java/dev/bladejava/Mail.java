package dev.bladejava;

import dev.bladejava.internal.spi.Engine;

/**
 * Transactional mail outbox. Stored in Postgres in the caller's transaction and delivered in the background,
 * so a write that rolls back sends nothing.
 */
public final class Mail {
    private Mail() {}

    /**
     * Queues a mail in the current transaction (a {@code @Write} without {@link Job}, or inside {@code job.save}).
     * {@code text} must be a constant string supporting paragraphs, lists, {@code **bold**}, and {@code [label](url)}.
     * Arguments are formatted safely and never interpreted as HTML or links.
     */
    public static void send(String to, String subject, String text, Object... args) {
        Engine.get().mailSend(to, subject, text, args);
    }
}
