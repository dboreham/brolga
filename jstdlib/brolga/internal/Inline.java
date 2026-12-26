package brolga.internal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Asks the compiler to take this method into its callers, whatever its size, also where the call
 * still has to check that its receiver is not null. It changes speed only. It is for small methods
 * that a program calls in its inner loops and that the size limits would leave as calls.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Inline {}
