package com.mcpapi.tooling.api.annotation;

import java.lang.annotation.*;

/**
 * Marks a method as a mutating action (write/side-effect).
 * Only valid on methods within a class marked {@link McpExposed}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Documented
public @interface McpAction {
    /** Override the method name for the capability ID. */
    String name() default "";

    /** Human-readable description. */
    String description() default "";

    /** Required permission node. */
    String permission() default "";
}
