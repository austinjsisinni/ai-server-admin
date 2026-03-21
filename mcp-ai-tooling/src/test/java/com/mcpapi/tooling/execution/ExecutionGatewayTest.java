package com.mcpapi.tooling.execution;

import com.mcpapi.tooling.api.capability.Capability;
import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.executor.ActionExecutor;
import com.mcpapi.tooling.persistence.audit.AuditEntry;
import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ExecutionGateway}.
 *
 * SecurityManager is mocked so we can control auth/permission results precisely.
 * AuditLogger uses a real instance backed by a temp dir to verify audit writes.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ExecutionGatewayTest {

    @TempDir
    File tempDir;

    @Mock
    SecurityManager securityManager;

    private AuditLogger auditLogger;
    private ExecutionGateway gateway;
    private AgentIdentity agent;
    private static final Logger LOG = Logger.getLogger("test");

    private AutoCloseable mocks;

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        auditLogger = new AuditLogger(tempDir, LOG, true);
        gateway = new ExecutionGateway(securityManager, auditLogger, LOG);
        agent = new AgentIdentity("test-agent", List.of("*"), 100);

        // Default: everything allowed
        when(securityManager.hasPermission(any(), any())).thenReturn(true);
        when(securityManager.checkRateLimit(any())).thenReturn(true);
        when(securityManager.isSafeModeBlocking(anyBoolean())).thenReturn(false);
        when(securityManager.isCommandAllowed(any())).thenReturn(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        mocks.close();
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Routing
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("execute() routes to the registered executor for capability type")
    void routesToCorrectExecutor() throws Exception {
        AtomicBoolean called = new AtomicBoolean(false);
        gateway.registerExecutor(stubExecutor(CapabilityType.QUERY, () -> {
            called.set(true);
            return ExecutionResult.success("query ok");
        }));

        ExecutionResult result = gateway.execute(
                ExecutionContext.of(agent),
                cap("world.status", CapabilityType.QUERY),
                Map.of()
        ).get();

        assertThat(called.get()).isTrue();
        assertThat(result.isSuccess()).isTrue();
    }

    @Test
    @Order(2)
    @DisplayName("execute() returns failure when no executor registered for type")
    void noExecutorReturnsFailure() throws Exception {
        // Register QUERY but request ACTION
        gateway.registerExecutor(stubExecutor(CapabilityType.QUERY,
                () -> ExecutionResult.success("ok")));

        ExecutionResult result = gateway.execute(
                ExecutionContext.of(agent),
                cap("world.mutate", CapabilityType.ACTION),
                Map.of()
        ).get();

        assertThat(result.isSuccess()).isFalse();
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Permission checks
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(3)
    @DisplayName("execute() returns PERMISSION_DENIED when agent lacks permission")
    void permissionDenied() throws Exception {
        when(securityManager.hasPermission(any(), any())).thenReturn(false);

        ExecutionResult result = gateway.execute(
                ExecutionContext.of(agent),
                cap("command.gamemode", CapabilityType.COMMAND),
                Map.of()
        ).get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo("PERMISSION_DENIED");
    }

    @Test
    @Order(4)
    @DisplayName("execute() returns RATE_LIMITED when agent exceeds limit")
    void rateLimited() throws Exception {
        when(securityManager.checkRateLimit(any())).thenReturn(false);

        ExecutionResult result = gateway.execute(
                ExecutionContext.of(agent),
                cap("world.status", CapabilityType.QUERY),
                Map.of()
        ).get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo("RATE_LIMITED");
    }

    @Test
    @Order(5)
    @DisplayName("execute() returns SAFE_MODE when safe mode blocks a write")
    void safeMode() throws Exception {
        when(securityManager.isSafeModeBlocking(anyBoolean())).thenReturn(true);

        ExecutionResult result = gateway.execute(
                ExecutionContext.of(agent),
                cap("world.setblock", CapabilityType.ACTION),
                Map.of()
        ).get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo("SAFE_MODE");
    }

    @Test
    @Order(6)
    @DisplayName("execute() returns COMMAND_BLACKLISTED for a blacklisted command")
    void commandBlacklisted() throws Exception {
        when(securityManager.isCommandAllowed(any())).thenReturn(false);

        ExecutionResult result = gateway.execute(
                ExecutionContext.of(agent),
                cap("command.stop", CapabilityType.COMMAND),
                Map.of("command", "stop")
        ).get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo("COMMAND_BLACKLISTED");
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Audit logging
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(7)
    @DisplayName("execute() writes an audit entry on successful execution")
    void auditEntryWrittenOnSuccess() throws Exception {
        gateway.registerExecutor(stubExecutor(CapabilityType.QUERY,
                () -> ExecutionResult.success("ok")));

        gateway.execute(
                ExecutionContext.of(agent),
                cap("world.status", CapabilityType.QUERY),
                Map.of()
        ).get();

        List<AuditEntry> entries = auditLogger.query(null, null, 10);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).agentId()).isEqualTo("test-agent");
        assertThat(entries.get(0).capability()).isEqualTo("world.status");
        assertThat(entries.get(0).result()).isEqualTo("SUCCESS");
    }

    @Test
    @Order(8)
    @DisplayName("execute() writes an audit entry with DENIED result on permission failure")
    void auditEntryWrittenOnDenial() throws Exception {
        when(securityManager.hasPermission(any(), any())).thenReturn(false);

        gateway.execute(
                ExecutionContext.of(agent),
                cap("command.op", CapabilityType.COMMAND),
                Map.of()
        ).get();

        List<AuditEntry> entries = auditLogger.query(null, null, 10);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).result()).isEqualTo("FAILURE");
    }

    @Test
    @Order(9)
    @DisplayName("execute() writes audit entries for multiple sequential requests")
    void auditMultipleRequests() throws Exception {
        gateway.registerExecutor(stubExecutor(CapabilityType.QUERY,
                () -> ExecutionResult.success("ok")));

        for (int i = 0; i < 5; i++) {
            gateway.execute(ExecutionContext.of(agent),
                    cap("world.status", CapabilityType.QUERY), Map.of()).get();
        }

        assertThat(auditLogger.query(null, null, 10)).hasSize(5);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private Capability cap(String id, CapabilityType type) {
        return Capability.builder()
                .id(id).name(id).type(type)
                .sourcePlugin("TestPlugin")
                .confidence("HIGH")
                .build();
    }

    @FunctionalInterface
    interface ExecutorSupplier {
        ExecutionResult get();
    }

    private ActionExecutor stubExecutor(CapabilityType type, ExecutorSupplier supplier) {
        return new ActionExecutor() {
            @Override public Set<CapabilityType> supportedTypes() { return Set.of(type); }
            @Override public CompletableFuture<ExecutionResult> execute(
                    ExecutionContext ctx, Capability capability, Map<String, Object> params) {
                return CompletableFuture.completedFuture(supplier.get());
            }
        };
    }
}
