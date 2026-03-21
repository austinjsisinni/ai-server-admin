package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.persistence.audit.AuditEntry;
import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;
import io.javalin.testtools.JavalinTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.io.File;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Integration tests for the REST layer.
 *
 * <p>Uses {@link JavalinTest} to spin up a real Javalin app with a live HTTP client
 * (OkHttp). SecurityManager is mocked so we can precisely control auth outcomes.
 * No Bukkit/Paper server required — endpoints that call Bukkit statics (ServerController)
 * are tested only for status codes here; full values are verified in the smoke tests.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RestIntegrationTest {

    // ── constants ────────────────────────────────────────────────────────────
    private static final String VALID_TOKEN  = "smoke-test-token-abc123";
    private static final String AGENT_ID     = "integration-agent";

    @TempDir File tempDir;

    @Mock SecurityManager securityManager;

    private AutoCloseable mocks;
    private AgentIdentity agent;
    private CapabilityRegistry registry;
    private AuditLogger        auditLogger;

    // ── setup ────────────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        agent = new AgentIdentity(AGENT_ID, List.of("mcp.*"), 100);

        // Generic fallback first, then specific override (Mockito uses last-match-wins,
        // so the specific eq(VALID_TOKEN) stub must be registered last).
        when(securityManager.authenticate(anyString())).thenReturn(Optional.empty());
        when(securityManager.authenticate(VALID_TOKEN)).thenReturn(Optional.of(agent));
        // rate limit passes by default; individual tests may override
        when(securityManager.checkRateLimit(any())).thenReturn(true);

        Logger logger = Logger.getLogger("it-test");
        registry    = new CapabilityRegistry(logger, "1.20.4", "1.0.0-TEST");
        auditLogger = new AuditLogger(tempDir, logger, true);
    }

    @AfterEach
    void tearDown() throws Exception {
        auditLogger.shutdown();
        mocks.close();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** Build a minimal Javalin app with auth middleware + the controllers under test. */
    private Javalin buildApp() {
        return buildAppWith(securityManager);
    }

    /** Build app using a specific SecurityManager instance. */
    private Javalin buildAppWith(SecurityManager sm) {
        Javalin app = Javalin.create(cfg ->
                cfg.jsonMapper(new JavalinGson()));

        // Auth middleware (mirrors RestTransport.start())
        app.before(ctx -> {
            if (ctx.path().equals("/api/v1/ping")) return;
            String auth = ctx.header("Authorization");
            if (auth == null || !auth.startsWith("Bearer ")) {
                ctx.status(401).json(JsonUtil.errorResponse("AUTH_FAILED",
                        "Missing or invalid Authorization header", null, UUID.randomUUID().toString()));
                ctx.skipRemainingHandlers();
                return;
            }
            Optional<AgentIdentity> identity = sm.authenticate(auth.substring(7));
            if (identity.isEmpty()) {
                ctx.status(401).json(JsonUtil.errorResponse("AUTH_FAILED",
                        "Invalid token", null, UUID.randomUUID().toString()));
                ctx.skipRemainingHandlers();
                return;
            }
            if (!sm.checkRateLimit(identity.get())) {
                ctx.status(429).json(JsonUtil.errorResponse("RATE_LIMITED",
                        "Rate limit exceeded", null, UUID.randomUUID().toString()));
                ctx.skipRemainingHandlers();
                return;
            }
            ctx.attribute("agent", identity.get());
        });

        new CatalogController(registry).registerRoutes(app);
        new AuditController(auditLogger).registerRoutes(app);
        new ServerController().registerRoutes(app);

        return app;
    }

    /** Convenience: adds Bearer auth header. */
    private void bearer(okhttp3.Request.Builder req) {
        req.header("Authorization", "Bearer " + VALID_TOKEN);
    }

    // ── ping / no-auth ───────────────────────────────────────────────────────

    @Test @Order(1)
    @DisplayName("GET /api/v1/ping → 200 without auth")
    void pingNoAuth() {
        JavalinTest.test(buildApp(), (server, client) -> {
            try (var res = client.get("/api/v1/ping")) {
                assertThat(res.code()).isEqualTo(200);
            }
        });
    }

    // ── catalog auth guard ────────────────────────────────────────────────────

    @Test @Order(2)
    @DisplayName("GET /api/v1/catalog → 401 without Authorization header")
    void catalogNoAuth() {
        JavalinTest.test(buildApp(), (server, client) -> {
            try (var res = client.get("/api/v1/catalog")) {
                assertThat(res.code()).isEqualTo(401);
            }
        });
    }

    @Test @Order(3)
    @DisplayName("GET /api/v1/catalog → 401 with wrong token")
    void catalogBadToken() {
        JavalinTest.test(buildApp(), (server, client) -> {
            try (var res = client.get("/api/v1/catalog",
                    req -> req.header("Authorization", "Bearer wrong-token"))) {
                assertThat(res.code()).isEqualTo(401);
            }
        });
    }

    @Test @Order(4)
    @DisplayName("GET /api/v1/catalog → 429 when rate limit exceeded")
    void catalogRateLimited() {
        // Build app with a custom security manager that authenticates but always rate-limits
        SecurityManager rateLimitedSec = org.mockito.Mockito.mock(SecurityManager.class);
        when(rateLimitedSec.authenticate(anyString())).thenAnswer(inv -> {
            String tok = inv.getArgument(0, String.class);
            return VALID_TOKEN.equals(tok) ? Optional.of(agent) : Optional.empty();
        });
        when(rateLimitedSec.checkRateLimit(any())).thenReturn(false);

        Javalin app = buildAppWith(rateLimitedSec);
        JavalinTest.test(app, (server, client) -> {
            try (var res = client.get("/api/v1/catalog", this::bearer)) {
                assertThat(res.code()).isEqualTo(429);
            }
        });
    }

    // ── catalog CRUD ──────────────────────────────────────────────────────────

    @Test @Order(5)
    @DisplayName("GET /api/v1/catalog → 200 with empty registry")
    void catalogEmpty() {
        JavalinTest.test(buildApp(), (server, client) -> {
            var res = client.get("/api/v1/catalog", this::bearer);
            assertThat(res.code()).isEqualTo(200);
            assertThat(res.body().string()).contains("\"count\"");
        });
    }

    @Test @Order(6)
    @DisplayName("GET /api/v1/catalog → 200 lists registered capabilities")
    void catalogListsCapabilities() {
        registry.register(capability("cmd.say",   "Say something", CapabilityType.COMMAND));
        registry.register(capability("world.info","Get world info", CapabilityType.QUERY));

        JavalinTest.test(buildApp(), (server, client) -> {
            var res = client.get("/api/v1/catalog", this::bearer);
            assertThat(res.code()).isEqualTo(200);
            String body = res.body().string();
            assertThat(body).contains("cmd.say");
            assertThat(body).contains("world.info");
        });
    }

    @Test @Order(7)
    @DisplayName("GET /api/v1/catalog/{id} → 200 for known capability")
    void getCapabilityById() {
        registry.register(capability("cmd.say", "Say something", CapabilityType.COMMAND));

        JavalinTest.test(buildApp(), (server, client) -> {
            var res = client.get("/api/v1/catalog/cmd.say", this::bearer);
            assertThat(res.code()).isEqualTo(200);
            assertThat(res.body().string()).contains("cmd.say");
        });
    }

    @Test @Order(8)
    @DisplayName("GET /api/v1/catalog/{id} → 404 for unknown capability")
    void getCapabilityByIdNotFound() {
        JavalinTest.test(buildApp(), (server, client) -> {
            try (var res = client.get("/api/v1/catalog/does.not.exist", this::bearer)) {
                assertThat(res.code()).isEqualTo(404);
            }
        });
    }

    // ── catalog search ────────────────────────────────────────────────────────

    @Test @Order(9)
    @DisplayName("GET /api/v1/catalog/search?q=say → filters results")
    void searchFilters() {
        registry.register(capability("cmd.say",    "Say something",    CapabilityType.COMMAND));
        registry.register(capability("world.info", "Get world info",   CapabilityType.QUERY));

        JavalinTest.test(buildApp(), (server, client) -> {
            var res = client.get("/api/v1/catalog/search?q=say", this::bearer);
            assertThat(res.code()).isEqualTo(200);
            String body = res.body().string();
            assertThat(body).contains("cmd.say");
            assertThat(body).doesNotContain("world.info");
        });
    }

    @Test @Order(10)
    @DisplayName("GET /api/v1/catalog/search → 400 when q param missing")
    void searchMissingParam() {
        JavalinTest.test(buildApp(), (server, client) -> {
            try (var res = client.get("/api/v1/catalog/search", this::bearer)) {
                assertThat(res.code()).isEqualTo(400);
            }
        });
    }

    // ── audit ─────────────────────────────────────────────────────────────────

    @Test @Order(11)
    @DisplayName("GET /api/v1/audit → 200 returns audit entries")
    void auditEndpoint() {
        auditLogger.log(AuditEntry.builder()
                .agentId(AGENT_ID).requestId("req-1").capability("cmd.say")
                .actionType("COMMAND").parameters("{}").result("SUCCESS").durationMs(10L)
                .build());

        JavalinTest.test(buildApp(), (server, client) -> {
            var res = client.get("/api/v1/audit", this::bearer);
            assertThat(res.code()).isEqualTo(200);
            assertThat(res.body().string()).contains("entries");
        });
    }

    // ── helper builder ────────────────────────────────────────────────────────

    private Capability capability(String id, String description, CapabilityType type) {
        return new Capability.Builder()
                .id(id)
                .name(id)
                .description(description)
                .type(type)
                .sourcePlugin("integration-test")
                .requiredPermission("mcp.*")
                .readOnly(type == CapabilityType.QUERY)
                .confidence("HIGH")
                .build();
    }
}
