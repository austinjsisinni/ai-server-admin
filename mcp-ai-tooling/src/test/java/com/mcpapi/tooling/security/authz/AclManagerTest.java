package com.mcpapi.tooling.security.authz;

import com.mcpapi.tooling.persistence.ConfigManager;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.*;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link AclManager}.
 * ConfigManager is mocked; YamlConfiguration used to supply config data.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AclManagerTest {

    @Mock
    ConfigManager configManager;

    private AutoCloseable mocks;

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
    }

    @AfterEach
    void tearDown() throws Exception {
        mocks.close();
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Blacklist mode (no whitelist configured)
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("Blacklisted command is denied")
    void blacklistedCommandDenied() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - stop
                      - op
                    whitelist: []
                """);

        assertThat(acl.isCommandAllowed("stop")).isFalse();
        assertThat(acl.isCommandAllowed("op")).isFalse();
    }

    @Test
    @Order(2)
    @DisplayName("Non-blacklisted command is allowed in blacklist mode")
    void nonBlacklistedCommandAllowed() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - stop
                    whitelist: []
                """);

        assertThat(acl.isCommandAllowed("gamemode")).isTrue();
        assertThat(acl.isCommandAllowed("weather")).isTrue();
    }

    @Test
    @Order(3)
    @DisplayName("Command with leading slash is stripped before check")
    void leadingSlashIsStripped() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - op
                    whitelist: []
                """);

        assertThat(acl.isCommandAllowed("/op")).isFalse();
        assertThat(acl.isCommandAllowed("/gamemode")).isTrue();
    }

    @Test
    @Order(4)
    @DisplayName("Only command name (first word) is checked — arguments are ignored")
    void onlyCommandNameChecked() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - gamemode
                    whitelist: []
                """);

        assertThat(acl.isCommandAllowed("gamemode creative Player1")).isFalse();
    }

    @Test
    @Order(5)
    @DisplayName("Blacklist check is case-insensitive")
    void blacklistCaseInsensitive() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - stop
                    whitelist: []
                """);

        assertThat(acl.isCommandAllowed("STOP")).isFalse();
        assertThat(acl.isCommandAllowed("Stop")).isFalse();
    }

    @Test
    @Order(6)
    @DisplayName("Empty blacklist allows all commands")
    void emptyBlacklistAllowsAll() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist: []
                    whitelist: []
                """);

        assertThat(acl.isCommandAllowed("stop")).isTrue();
        assertThat(acl.isCommandAllowed("op")).isTrue();
        assertThat(acl.isCommandAllowed("anything")).isTrue();
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Whitelist mode
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(7)
    @DisplayName("Whitelist mode: only whitelisted commands are allowed")
    void whitelistModeRestrictsToList() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist: []
                    whitelist:
                      - weather
                      - time
                """);

        assertThat(acl.isCommandAllowed("weather")).isTrue();
        assertThat(acl.isCommandAllowed("time")).isTrue();
        assertThat(acl.isCommandAllowed("gamemode")).isFalse();
        assertThat(acl.isCommandAllowed("stop")).isFalse();
    }

    @Test
    @Order(8)
    @DisplayName("Whitelist mode: blacklisted command is still denied even if in whitelist")
    void blacklistTakesPriorityOverWhitelist() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - weather
                    whitelist:
                      - weather
                      - time
                """);

        // Blacklist is checked first — "weather" is on blacklist so denied
        assertThat(acl.isCommandAllowed("weather")).isFalse();
    }

    @Test
    @Order(9)
    @DisplayName("isWhitelistMode() returns true when whitelist is non-empty")
    void isWhitelistModeReflectsConfig() {
        AclManager blacklistOnly = aclWith("""
                security:
                  command-filter:
                    blacklist: [stop]
                    whitelist: []
                """);
        assertThat(blacklistOnly.isWhitelistMode()).isFalse();

        AclManager withWhitelist = aclWith("""
                security:
                  command-filter:
                    blacklist: []
                    whitelist: [weather]
                """);
        assertThat(withWhitelist.isWhitelistMode()).isTrue();
    }

    @Test
    @Order(10)
    @DisplayName("getBlacklist() returns the configured blacklist set")
    void getBlacklistReturnsSet() {
        AclManager acl = aclWith("""
                security:
                  command-filter:
                    blacklist:
                      - stop
                      - op
                    whitelist: []
                """);

        assertThat(acl.getBlacklist()).containsExactlyInAnyOrder("stop", "op");
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Build an AclManager from inline YAML.
     * We stub ConfigManager.getConfig() to return a parsed YamlConfiguration.
     */
    private AclManager aclWith(String yaml) {
        YamlConfiguration cfg = new YamlConfiguration();
        try {
            cfg.load(new StringReader(yaml));
        } catch (Exception e) {
            throw new RuntimeException("Failed to load test YAML", e);
        }
        when(configManager.getConfig()).thenReturn(cfg);
        return new AclManager(configManager);
    }
}
