package com.mcpapi.tooling.api.annotation;

import java.lang.annotation.*;

/**
 * Marks a class for MCP discovery scanning.
 * Any class annotated with this will have its methods inspected
 * for {@link McpCommand}, {@link McpAction}, and {@link McpQuery} annotations.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
public @interface McpExposed {
    /** Optional category for grouping capabilities. */
    String value() default "";

    /** Description of what this class exposes. */
    String description() default "";
}
