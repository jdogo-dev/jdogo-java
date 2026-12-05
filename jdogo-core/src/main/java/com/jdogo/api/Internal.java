package com.jdogo.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Internal: not part of the JDogo API. It may change in any release; use {@link com.jdogo.JDogo} and the documented packages instead.
 *
 * <p>Code without a stability annotation in a documented package is stable: no breaking change before the
 * next major version.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PACKAGE})
public @interface Internal {}
