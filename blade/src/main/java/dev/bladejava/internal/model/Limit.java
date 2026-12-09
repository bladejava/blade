package dev.bladejava.internal.model;

import dev.bladejava.Write;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * How often an action may be called: {@code "3/day"} for each user and each IP address, and with
 * {@code "3/day, 500/day for all"} also a lid on the whole. Counted in Postgres, in windows that begin at the full minute,
 * hour or day, so that all servers count together.
 */
public record Limit(Rate each, Optional<Rate> all) {
    public record Rate(int most, String per) {}

    /** Refused because of a limit: HTTP 429. */
    public static final class Reached extends RuntimeException {
        public Reached(String message) {
            super(message);
        }
    }

    private static final String RATE = "\\s*([1-9][0-9]{0,8})\\s*/\\s*(minute|hour|day)\\s*";
    private static final Pattern LIMIT = Pattern.compile("^" + RATE + "(?:," + RATE + "for all\\s*)?$");

    /** Fails with the fix when the text is not a limit. */
    public static Limit parse(String text) {
        var matcher = LIMIT.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalStateException("limit = \"" + text + "\" is not a limit. Write \"3/day\" for each user and each IP address, "
                    + "or \"3/day, 500/day for all\" with a lid on the whole; the times are minute, hour and day.");
        }
        var all = matcher.group(3) == null ? Optional.<Rate>empty() : Optional.of(new Rate(Integer.parseInt(matcher.group(3)), matcher.group(4)));
        return new Limit(new Rate(Integer.parseInt(matcher.group(1)), matcher.group(2)), all);
    }

}
