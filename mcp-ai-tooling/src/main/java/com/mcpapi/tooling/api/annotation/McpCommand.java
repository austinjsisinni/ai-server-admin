package com.mcpapi.tooling.api.annotation;

import java.lang.annotation.*;

/**
 * Marks a method as a Minecraft command action, dispatched via the CommandMap.
 * Only valid on methods within a class marked {@link McpExposed}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Documented
public @interface McpCommand {
    /** Override the method name for the capability ID. */
    String name() default "";

    /** Human-readable description of what this command does. */
    String description() default "";

    /** Required permission node. */
    String permission() default "";

    /** Whether this command is purely read-only (no side effects). */
    boolean readOnly() default false;
}
