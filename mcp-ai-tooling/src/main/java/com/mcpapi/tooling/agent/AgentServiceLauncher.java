package com.mcpapi.tooling.agent;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.mcpapi.tooling.persistence.ConfigManager;

/**
 * Manages the lifecycle of the external Python agent process.
 * <p>
 * The launcher is designed to be called <strong>after</strong> the MCP REST
 * endpoints are live and the initial capability scan has completed, so the
 * agent can immediately discover and use the full catalog.
 */
public class AgentServiceLauncher {

    private final ConfigManager configManager;
    private final Logger logger;
    private final File serverRoot;
    private volatile Process agentProcess;

    public AgentServiceLauncher(ConfigManager configManager, Logger logger, File serverRoot) {
        this.configManager = configManager;
        this.logger = logger;
        this.serverRoot = serverRoot;
    }

    /**
     * Start the agent process if the feature is enabled in config.
     *
     * @return {@code true} if the process was started (or the feature is disabled),
     *         {@code false} on failure.
     */
    public boolean start() {
        if (!configManager.isAgentServiceEnabled()) {
            logger.info("[mcp-ai-tooling] Agent service auto-start is disabled.");
            return true;
        }

        String rawCommand = configManager.getAgentServiceCommand();
        if (rawCommand == null || rawCommand.isBlank()) {
            logger.warning("[mcp-ai-tooling] agent-service.command is empty – skipping agent launch.");
            return false;
        }

        File workDir = resolveWorkingDirectory();
        if (!workDir.isDirectory()) {
            logger.warning("[mcp-ai-tooling] Agent working directory does not exist: " + workDir.getAbsolutePath());
            return false;
        }

        String[] command = rawCommand.split("\\s+");
        logger.info("[mcp-ai-tooling] Starting agent service: " + Arrays.toString(command)
                + " in " + workDir.getAbsolutePath());

        try {
            ProcessBuilder pb = new ProcessBuilder(command)
                    .directory(workDir)
                    .redirectErrorStream(true);

            // Inherit the plugin's REST host/port so the agent knows where to connect.
            pb.environment().put("MCP_HOST", configManager.getRestHost());
            pb.environment().put("MCP_PORT", String.valueOf(configManager.getRestPort()));

            agentProcess = pb.start();

            // Async reader so the process stdout/stderr doesn't block.
            Thread outputDrain = new Thread(() -> drainOutput(agentProcess), "agent-output-drain");
            outputDrain.setDaemon(true);
            outputDrain.start();

            logger.info("[mcp-ai-tooling] Agent service started (PID "
                    + agentProcess.pid() + ").");
            return true;

        } catch (IOException e) {
            logger.log(Level.SEVERE, "[mcp-ai-tooling] Failed to start agent service", e);
            return false;
        }
    }

    /**
     * Gracefully stop the agent process. Sends SIGTERM (or taskkill on Windows)
     * and waits up to the configured timeout before force-killing.
     */
    public void stop() {
        Process proc = agentProcess;
        if (proc == null || !proc.isAlive()) {
            return;
        }

        int timeoutSec = configManager.getAgentServiceShutdownTimeoutSeconds();
        logger.info("[mcp-ai-tooling] Stopping agent service (PID " + proc.pid()
                + "), timeout " + timeoutSec + "s …");

        proc.destroy(); // SIGTERM / graceful

        try {
            boolean exited = proc.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!exited) {
                logger.warning("[mcp-ai-tooling] Agent did not exit within "
                        + timeoutSec + "s – force-killing.");
                proc.destroyForcibly();
            } else {
                logger.info("[mcp-ai-tooling] Agent service stopped (exit code "
                        + proc.exitValue() + ").");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
        }
    }

    /** @return {@code true} if the agent process is currently running. */
    public boolean isRunning() {
        Process proc = agentProcess;
        return proc != null && proc.isAlive();
    }

    // ── helpers ─────────────────────────────────────────────────────────

    private File resolveWorkingDirectory() {
        String path = configManager.getAgentServiceWorkingDirectory();
        File dir = new File(path);
        if (dir.isAbsolute()) {
            return dir;
        }
        return new File(serverRoot, path);
    }

    private void drainOutput(Process process) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                logger.info("[agent] " + line);
            }
        } catch (IOException ignored) {
            // Process ended – normal during shutdown.
        }
    }
}
