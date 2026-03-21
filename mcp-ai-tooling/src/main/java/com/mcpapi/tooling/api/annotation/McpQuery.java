package com.mcpapi.tooling.api.annotation;

import java.lang.annotation.*;

/**
 * Marks a method as a read-only query (no side effects, safe to call freely).
 * Only valid on methods within a class marked {@link McpExposed}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Documented
public @interface McpQuery {
    /** Override the method name for the capability ID. */
    String name() default "";

    /** Human-readable description. */
    String description() default "";

    /** Required permission node. */
    String permission() default "";
}
