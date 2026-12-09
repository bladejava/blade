package dev.bladejava;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On a method that calls a library which only computes, such as checking a signature with an SDK. Blade does not look
 * inside, so the method must give the same answer each time and touch nothing outside itself.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Pure {}
