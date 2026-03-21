package com.mcpapi.tooling.execution.executor;

import com.mcpapi.tooling.api.capability.CapabilityType;
import com.mcpapi.tooling.execution.ExecutionContext;
import com.mcpapi.tooling.execution.ExecutionResult;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Executor that manages scheduled tasks via the Bukkit scheduler.
 * Supports scheduling, cancelling, and listing tasks.
 */
public class TaskSchedulerExecutor implements ActionExecutor {

    private final Plugin plugin;
    private final Logger logger;
    private final Map<Integer, TaskInfo> activeTasks = new ConcurrentHashMap<>();
    private final AtomicInteger taskIdCounter = new AtomicInteger(1);

    public TaskSchedulerExecutor(Plugin plugin, Logger logger) {
        this.plugin = plugin;
        this.logger = logger;
    }

    @Override
    public Set<CapabilityType> supportedTypes() {
        return Set.of(CapabilityType.ACTION);
    }

    @Override
    public CompletableFuture<ExecutionResult> execute(ExecutionContext ctx, com.mcpapi.tooling.api.capability.Capability cap,
                                   Map<String, Object> params) {
        String action = params != null ? (String) params.get("action") : null;
        if (action == null) action = "list";

        ExecutionResult result = switch (action) {
            case "schedule" -> schedule(params);
            case "cancel" -> cancelTask(params);
            case "list" -> listTasks();
            default -> ExecutionResult.failure("Unknown task action: " + action);
        };
        return CompletableFuture.completedFuture(result);
    }

    private ExecutionResult schedule(Map<String, Object> params) {
        String command = params != null ? (String) params.get("command") : null;
        if (command == null || command.isBlank()) {
            return ExecutionResult.failure("Missing 'command' parameter");
        }
        long delayTicks = parseLong(params, "delay_ticks", 0L);
        long periodTicks = parseLong(params, "period_ticks", 0L);
        boolean async = params != null && Boolean.TRUE.equals(params.get("async"));

        int mcpTaskId = taskIdCounter.getAndIncrement();
        BukkitTask task;

        Runnable runnable = () -> {
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
            } catch (Exception e) {
                logger.warning("[mcp-ai-tooling] Scheduled task error: " + e.getMessage());
            }
        };

        if (periodTicks > 0) {
            task = async
                    ? Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, runnable, delayTicks, periodTicks)
                    : Bukkit.getScheduler().runTaskTimer(plugin, runnable, delayTicks, periodTicks);
        } else if (delayTicks > 0) {
            task = async
                    ? Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, runnable, delayTicks)
                    : Bukkit.getScheduler().runTaskLater(plugin, runnable, delayTicks);
        } else {
            task = async
                    ? Bukkit.getScheduler().runTaskAsynchronously(plugin, runnable)
                    : Bukkit.getScheduler().runTask(plugin, runnable);
        }

        activeTasks.put(mcpTaskId, new TaskInfo(mcpTaskId, task.getTaskId(), command, delayTicks, periodTicks, async));
        logger.info("[mcp-ai-tooling] Scheduled task #" + mcpTaskId + " (bukkit id=" + task.getTaskId() + ")");

        return ExecutionResult.success(
                Map.of("task_id", mcpTaskId, "bukkit_task_id", task.getTaskId(), "command", command),
                "Task scheduled"
        );
    }

    private ExecutionResult cancelTask(Map<String, Object> params) {
        if (params == null || !params.containsKey("task_id")) {
            return ExecutionResult.failure("Missing 'task_id' parameter");
        }
        int mcpTaskId = ((Number) params.get("task_id")).intValue();
        TaskInfo info = activeTasks.remove(mcpTaskId);
        if (info == null) {
            return ExecutionResult.failure("Task #" + mcpTaskId + " not found");
        }
        Bukkit.getScheduler().cancelTask(info.bukkitTaskId());
        logger.info("[mcp-ai-tooling] Cancelled task #" + mcpTaskId);
        return ExecutionResult.success(Map.of("task_id", mcpTaskId), "Task cancelled");
    }

    private ExecutionResult listTasks() {
        List<Map<String, Object>> tasks = new ArrayList<>();
        for (TaskInfo info : activeTasks.values()) {
            tasks.add(Map.of(
                    "task_id", info.taskId(),
                    "bukkit_task_id", info.bukkitTaskId(),
                    "command", info.command(),
                    "delay_ticks", info.delayTicks(),
                    "period_ticks", info.periodTicks(),
                    "async", info.async()
            ));
        }
        return ExecutionResult.success(Map.of("tasks", tasks, "count", tasks.size()), "Active tasks");
    }

    /** Cancel all active tasks — called on plugin shutdown. */
    public void cancelAll() {
        activeTasks.forEach((id, info) -> {
            Bukkit.getScheduler().cancelTask(info.bukkitTaskId());
            logger.fine("[mcp-ai-tooling] Shutdown: cancelled task #" + id);
        });
        activeTasks.clear();
    }

    private long parseLong(Map<String, Object> params, String key, long defaultVal) {
        if (params == null) return defaultVal;
        Object v = params.get(key);
        if (v instanceof Number n) return n.longValue();
        return defaultVal;
    }

    /** Immutable task metadata. */
    private record TaskInfo(int taskId, int bukkitTaskId, String command,
                             long delayTicks, long periodTicks, boolean async) {}
}
