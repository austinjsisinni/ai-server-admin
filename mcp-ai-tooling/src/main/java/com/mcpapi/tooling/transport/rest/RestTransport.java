package com.mcpapi.tooling.transport.rest;

import com.mcpapi.tooling.persistence.audit.AuditLogger;
import com.mcpapi.tooling.persistence.rollback.SnapshotManager;
import com.mcpapi.tooling.adapter.AdapterManager;
import com.mcpapi.tooling.discovery.registry.CapabilityRegistry;
import com.mcpapi.tooling.execution.ExecutionGateway;
import com.mcpapi.tooling.execution.executor.TaskSchedulerExecutor;
import com.mcpapi.tooling.security.SecurityManager;
import com.mcpapi.tooling.security.auth.AgentIdentity;
import com.mcpapi.tooling.transport.sse.SseSessionManager;
import com.mcpapi.tooling.transport.sse.SseTransport;
import com.mcpapi.tooling.util.JsonUtil;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;

import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Configures and starts the Javalin HTTP server.
 * Registers auth middleware, all REST controllers, and SSE.
 */
public class RestTransport {

    private Javalin app;
    private final String host;
    private final int port;
    private final SecurityManager securityManager;
    private final CapabilityRegistry registry;
    private final ExecutionGateway gateway;
    private final AdapterManager adapterManager;
    private final TaskSchedulerExecutor taskScheduler;
    private final AuditLogger auditLogger;
    private final SnapshotManager snapshotManager;
    private final SseSessionManager sseSessionManager;
    private final Logger logger;

    public RestTransport(String host, int port,
                          SecurityManager securityManager,
                          CapabilityRegistry registry,
                          ExecutionGateway gateway,
                          AdapterManager adapterManager,
                          TaskSchedulerExecutor taskScheduler,
                          AuditLogger auditLogger,
                          SnapshotManager snapshotManager,
                          SseSessionManager sseSessionManager,
                          Logger logger) {
        this.host = host;
        this.port = port;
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
        Gson gson = new GsonBuilder().create();

        app = Javalin.create(config -> {
            config.jsonMapper(new JavalinGson(gson, false));
            config.bundledPlugins.enableCors(cors -> cors.addRule(it -> it.anyHost()));
            config.useVirtualThreads = true;
        }).start(host, port);

        // Auth + rate limit middleware (before handler)
        app.before(ctx -> {
            // Skip auth for ping
            if (ctx.path().equals("/api/v1/ping")) return;

            String auth = ctx.header("Authorization");
            if (auth == null || !auth.startsWith("Bearer ")) {
                ctx.status(401).json(JsonUtil.errorResponse("AUTH_FAILED",
                        "Missing or invalid Authorization header", null, UUID.randomUUID().toString()));
                ctx.skipRemainingHandlers();
                return;
            }
            Optional<AgentIdentity> identity = securityManager.authenticate(auth.substring(7));
            if (identity.isEmpty()) {
                ctx.status(401).json(JsonUtil.errorResponse("AUTH_FAILED",
                        "Invalid token", null, UUID.randomUUID().toString()));
                ctx.skipRemainingHandlers();
                return;
            }
            if (!securityManager.checkRateLimit(identity.get())) {
                ctx.status(429).json(JsonUtil.errorResponse("RATE_LIMITED",
                        "Rate limit exceeded", null, UUID.randomUUID().toString()));
                ctx.skipRemainingHandlers();
                return;
            }
            ctx.attribute("agent", identity.get());
        });

        // Register controllers
        new CatalogController(registry).registerRoutes(app);
        new ServerController().registerRoutes(app);
        new CommandController(gateway, registry).registerRoutes(app);
        new WorldController(gateway, registry).registerRoutes(app);
        new AdapterController(adapterManager).registerRoutes(app);
        new TaskController(taskScheduler).registerRoutes(app);
        new AuditController(auditLogger).registerRoutes(app);
        new RollbackController(snapshotManager).registerRoutes(app);

        // SSE
        SseTransport sseTransport = new SseTransport(sseSessionManager, securityManager,
                logger, 30_000L);
        sseTransport.registerRoutes(app);
        sseTransport.startHeartbeat();

        logger.info("[mcp-ai-tooling] REST transport started on " + host + ":" + port);
    }

    public void stop() {
        if (app != null) {
            app.stop();
            logger.info("[mcp-ai-tooling] REST transport stopped");
        }
    }

    public Javalin getApp() { return app; }
}
