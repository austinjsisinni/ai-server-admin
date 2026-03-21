package com.mcpapi.tooling.transport;

import com.mcpapi.tooling.adapter.AdapterManager;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.execution.executor.TaskSchedulerExecutor;
import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.persistence.rollback.SnapshotManager;
import com.mcpapi.tooling.persistence.ConfigManager;
import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.transport.inprocess.InProcessTransport;
import com.mcpapi.tooling.transport.rest.RestTransport;
import com.mcpapi.tooling.transport.sse.SseSessionManager;

import java.util.logging.Logger;

/**
 * Manages the lifecycle of all transport layers (REST/SSE and in-process).
 */
public class TransportManager {

    private RestTransport restTransport;
    private InProcessTransport inProcessTransport;

    private final ConfigManager config;
    private final SecurityManager securityManager;
    private final CapabilityRegistry registry;
    private final ExecutionGateway gateway;
    private final AdapterManager adapterManager;
    private final TaskSchedulerExecutor taskScheduler;
    private final AuditLogger auditLogger;
    private final SnapshotManager snapshotManager;
    private final SseSessionManager sseSessionManager;
    private final Logger logger;

    public TransportManager(ConfigManager config,
                             SecurityManager securityManager,
                             CapabilityRegistry registry,
                             ExecutionGateway gateway,
                             AdapterManager adapterManager,
                             TaskSchedulerExecutor taskScheduler,
                             AuditLogger auditLogger,
                             SnapshotManager snapshotManager,
                             SseSessionManager sseSessionManager,
                             Logger logger) {
        this.config = config;
        this.securityManager = securityManager;
        this.registry = registry;
        this.gateway = gateway;
        this.adapterManager = adapterManager;
        this.taskScheduler = taskScheduler;
        this.auditLogger = auditLogger;
        this.snapshotManager = snapshotManager;
        this.sseSessionManager = sseSessionManager;
        this.logger = logger;
    }

    public void start() {
        String host = config.getRestHost();
        int port = config.getRestPort();

        restTransport = new RestTransport(host, port, securityManager, registry,
                gateway, adapterManager, taskScheduler, auditLogger,
                snapshotManager, sseSessionManager, logger);
        restTransport.start();

        inProcessTransport = new InProcessTransport(gateway, registry);
        logger.info("[mcp-ai-tooling] TransportManager: all transports started");
    }

    public void stop() {
        if (restTransport != null) {
            restTransport.stop();
        }
        logger.info("[mcp-ai-tooling] TransportManager: all transports stopped");
    }

    public RestTransport getRestTransport() { return restTransport; }
    public InProcessTransport getInProcessTransport() { return inProcessTransport; }
}
