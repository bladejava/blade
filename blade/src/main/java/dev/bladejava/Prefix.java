package dev.bladejava;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Where the actions of a class are, instead of {@code /api/{class}}: with {@code @Prefix("/v1/orders")}, {@code list} is at
 * {@code /v1/orders/list}, and a {@code path} such as {@code "/{id}"} is at {@code /v1/orders/{id}}. For addresses that others rely on.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Prefix {
    String value();
}
