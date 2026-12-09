package dev.bladejava;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** An action that changes something: one transaction, or with a {@link Job} as its first parameter, work that may take days. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Write {
    Who value() default Who.USER;

    /** For people and AI, when the name does not say enough. */
    String about() default "";

    /** When to run it, as a cron line in UTC: {@code "0 9 * * *"} is nine o'clock each day. By hand only an admin can call it. */
    String at() default "";

    /**
     * How often it may be called: {@code "3/day"} for each user and each IP address, {@code "3/day, 500/day for all"} with a
     * lid on the whole. Beyond it the caller gets 429. A GUEST action with a Job must have a lid.
     */
    String limit() default "";

    /** Its own HTTP method and address, such as {@code "DELETE /v1/items/{id}"} or {@code "/hooks/stripe"}. */
    String path() default "";

    /** Role required to call this action, such as {@code "finance"}. Admins are also allowed. */
    String role() default "";
}
