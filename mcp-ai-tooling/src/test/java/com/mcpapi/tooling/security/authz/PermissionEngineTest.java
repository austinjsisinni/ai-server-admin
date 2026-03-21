package com.mcpapi.tooling.security.authz;

import com.mcpapi.tooling.security.auth.AgentIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link PermissionEngine}.
 * No Bukkit/MockBukkit needed — pure Java logic.
 */
class PermissionEngineTest {

    private PermissionEngine engine;

    @BeforeEach
    void setUp() {
        engine = new PermissionEngine();
    }

    private AgentIdentity agent(String... perms) {
        return new AgentIdentity("test-agent", List.of(perms), 60);
    }

    @Test
    @DisplayName("Exact permission match returns true")
    void exactMatch() {
        AgentIdentity a = agent("mcp.command.execute");
        assertThat(engine.hasPermission(a, "mcp.command.execute")).isTrue();
    }

    @Test
    @DisplayName("Non-matching permission returns false")
    void noMatch() {
        AgentIdentity a = agent("mcp.command.execute");
        assertThat(engine.hasPermission(a, "mcp.world.setblock")).isFalse();
    }

    @Test
    @DisplayName("Wildcard '*' grants everything")
    void globalWildcard() {
        AgentIdentity a = agent("*");
        assertThat(engine.hasPermission(a, "mcp.anything.at.all")).isTrue();
    }

    @Test
    @DisplayName("Prefix wildcard 'mcp.*' grants all mcp sub-nodes")
    void prefixWildcard() {
        AgentIdentity a = agent("mcp.*");
        assertThat(engine.hasPermission(a, "mcp.command.execute")).isTrue();
        assertThat(engine.hasPermission(a, "mcp.world.setblock")).isTrue();
    }

    @Test
    @DisplayName("Prefix wildcard does not grant unrelated namespace")
    void prefixWildcardDoesNotCrossNamespace() {
        AgentIdentity a = agent("mcp.*");
        assertThat(engine.hasPermission(a, "other.thing")).isFalse();
    }

    @Test
    @DisplayName("Prefix wildcard exact prefix match returns true")
    void prefixWildcardExactPrefix() {
        AgentIdentity a = agent("mcp.*");
        // "mcp" itself should also be covered
        assertThat(engine.hasPermission(a, "mcp")).isTrue();
    }

    @Test
    @DisplayName("Empty permission always returns true")
    void emptyPermission() {
        AgentIdentity a = agent(); // no permissions granted
        assertThat(engine.hasPermission(a, "")).isTrue();
    }

    @Test
    @DisplayName("Null permission always returns true")
    void nullPermission() {
        AgentIdentity a = agent();
        assertThat(engine.hasPermission(a, null)).isTrue();
    }

    @Test
    @DisplayName("Multiple grants — one matches")
    void multipleGrantsOneMatches() {
        AgentIdentity a = agent("mcp.catalog.read", "mcp.command.execute", "mcp.world.*");
        assertThat(engine.hasPermission(a, "mcp.world.setblock")).isTrue();
        assertThat(engine.hasPermission(a, "mcp.catalog.read")).isTrue();
        assertThat(engine.hasPermission(a, "mcp.admin")).isFalse();
    }
}
