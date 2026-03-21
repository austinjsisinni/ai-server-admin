package com.mcpapi.tooling.discovery.registry;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link CapabilityRegistry} core operations.
 * Bukkit.callEvent is mocked statically where registry fires change events.
 */
class CapabilityRegistryTest {

    private CapabilityRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new CapabilityRegistry(
                Logger.getLogger("test"), "1.20.4-R0.1-SNAPSHOT", "1.0.0");
    }

    private Capability cap(String id, String plugin) {
        return new Capability.Builder()
                .id(id)
                .name(id)
                .type(CapabilityType.COMMAND)
                .sourcePlugin(plugin)
                .confidence("HIGH")
                .build();
    }

    @Test
    @DisplayName("register() stores a capability and returns true for new")
    void registerNew() {
        boolean added = registry.register(cap("command.test", "TestPlugin"));
        assertThat(added).isTrue();
        assertThat(registry.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("register() returns false when id already exists")
    void registerDuplicate() {
        registry.register(cap("command.test", "TestPlugin"));
        boolean added = registry.register(cap("command.test", "TestPlugin"));
        assertThat(added).isFalse();
        assertThat(registry.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("unregister() removes a known capability")
    void unregisterKnown() {
        registry.register(cap("command.test", "TestPlugin"));
        boolean removed = registry.unregister("command.test");
        assertThat(removed).isTrue();
        assertThat(registry.size()).isEqualTo(0);
    }

    @Test
    @DisplayName("unregister() returns false for unknown id")
    void unregisterUnknown() {
        assertThat(registry.unregister("does.not.exist")).isFalse();
    }

    @Test
    @DisplayName("findById() returns present Optional for known capability")
    void findByIdKnown() {
        registry.register(cap("command.test", "TestPlugin"));
        Optional<Capability> found = registry.findById("command.test");
        assertThat(found).isPresent();
        assertThat(found.get().getId()).isEqualTo("command.test");
    }

    @Test
    @DisplayName("findById() returns empty Optional for unknown capability")
    void findByIdUnknown() {
        assertThat(registry.findById("not.there")).isEmpty();
    }

    @Test
    @DisplayName("unregisterByPlugin() removes all caps for named plugin")
    void unregisterByPlugin() {
        registry.register(cap("command.a", "PluginA"));
        registry.register(cap("command.b", "PluginA"));
        registry.register(cap("command.c", "PluginB"));
        int removed = registry.unregisterByPlugin("PluginA");
        assertThat(removed).isEqualTo(2);
        assertThat(registry.size()).isEqualTo(1);
        assertThat(registry.findById("command.c")).isPresent();
    }

    @Test
    @DisplayName("snapshot() catalog version increments after replaceAll")
    void catalogVersionIncrements() {
        long before = registry.getVersion();

        // replaceAll calls Bukkit.callEvent — mock statically
        try (MockedStatic<org.bukkit.Bukkit> bukkit = Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            var serverMock = Mockito.mock(org.bukkit.Server.class);
            var pmMock = Mockito.mock(org.bukkit.plugin.PluginManager.class);
            bukkit.when(org.bukkit.Bukkit::getServer).thenReturn(serverMock);
            Mockito.when(serverMock.getPluginManager()).thenReturn(pmMock);

            registry.replaceAll(List.of(cap("command.x", "X")), "test");
        }

        assertThat(registry.getVersion()).isGreaterThan(before);
    }

    @Test
    @DisplayName("registerAll() returns count of newly added caps")
    void registerAll() {
        List<Capability> caps = List.of(
                cap("command.a", "P"),
                cap("command.b", "P"),
                cap("command.a", "P") // duplicate
        );
        int added = registry.registerAll(caps);
        assertThat(added).isEqualTo(2); // 3rd is duplicate
    }
}
