package dev.bladejava;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** An action that changes nothing. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Read {
    Who value() default Who.USER;

    /** For people and AI, when the name does not say enough. */
    String about() default "";

    /**
     * How often it may be called: {@code "3/day"} for each user and each IP address, {@code "3/day, 500/day for all"} with a
     * lid on the whole. Beyond it the caller gets 429.
     */
    String limit() default "";

    /** Its own HTTP address, such as {@code "/feed.xml"} or {@code "/v1/items/{id}"}. */
    String path() default "";

    /** Role required to call this action, such as {@code "finance"}. Admins are also allowed. */
    String role() default "";
}
