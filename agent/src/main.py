"""
Main entry point for the AI server admin agent.

Usage:
    python -m src.main                          # uses ./config/
    python -m src.main --config /path/to/config
    agent                                       # via pyproject.toml [project.scripts]
"""
from __future__ import annotations

import argparse
import asyncio
import signal
import sys
from pathlib import Path

import structlog

from src.util.config_loader import load_config
from src.util.logging_setup import setup_logging

log = structlog.get_logger(__name__)


async def _run(config_dir: Path) -> None:
    cfg = load_config(config_dir)
    setup_logging(level=cfg.log_level, fmt=cfg.log_format)
    log.info("agent.startup", config_dir=str(config_dir))

    # ── Imports deferred so logging is configured first ──────────────────────
    from src.client.mcp_client import McpClient
    from src.reason.llm_engine import LlmEngine
    from src.policy.policy_engine import PolicyEngine
    from src.policy.escalation import EscalationEngine
    from src.act.action_governor import ActionGovernor
    from src.act.action_executor import ActionExecutor
    from src.memory.state_store import StateStore
    from src.act.action_governor import ActionGovernor
    from src.memory.hot_memory import HotMemory
    from src.events.event_bus import EventBus
    from src.loops.loop_manager import LoopManager
    from src.watchdog.watchdog import Watchdog

    # ── Bootstrap ─────────────────────────────────────────────────────────────
    data_dir = cfg.data_dir
    data_dir.mkdir(parents=True, exist_ok=True)

    store = StateStore(data_dir=data_dir)
    await store.load_from_disk()

    hot_memory = HotMemory()
    event_bus = EventBus()

    async with McpClient.from_config(cfg) as mcp:
        # Verify plugin connectivity
        try:
            ping = await mcp.ping()
            log.info("agent.plugin_connected", version=ping.version)
        except Exception as exc:
            log.error("agent.plugin_unreachable", error=str(exc))
            sys.exit(1)

        llm = LlmEngine.from_config(cfg)
        policy = PolicyEngine(rules=cfg.rules)
        escalation = EscalationEngine(rules=cfg.rules.escalation, state_store=store)
        governor = ActionGovernor(rate_limits=cfg.rules.rate_limits, cooldowns=cfg.rules.cooldowns)

        executor = ActionExecutor(
            client=mcp,
            policy=policy,
            escalation=escalation,
            governor=governor,
            store=store,
        )

        manager = LoopManager(
            mcp=mcp,
            llm=llm,
            executor=executor,
            store=store,
            hot_memory=hot_memory,
            event_bus=event_bus,
            rules=cfg.rules,
            intervals=cfg.loop_intervals,
        )

        # ── Watchdog ──────────────────────────────────────────────────────────
        watchdog = Watchdog(interval=cfg.loop_intervals.get("observe", 5.0) * 3)
        watchdog.start()

        # Heartbeat task — fires every observe interval
        observe_iv = cfg.loop_intervals.get("observe", 5.0)

        async def _heartbeat():
            while True:
                await asyncio.sleep(observe_iv)
                watchdog.heartbeat()

        # ── Start all loops ───────────────────────────────────────────────────
        loop = asyncio.get_running_loop()
        stop_event = asyncio.Event()

        def _signal_handler():
            log.info("agent.shutdown_signal")
            stop_event.set()

        for sig in (signal.SIGINT, signal.SIGTERM):
            try:
                loop.add_signal_handler(sig, _signal_handler)
            except NotImplementedError:
                # Windows doesn't support add_signal_handler for all signals
                pass

        await manager.start()
        heartbeat_task = asyncio.create_task(_heartbeat(), name="heartbeat")

        log.info("agent.running")
        await stop_event.wait()

        # ── Graceful shutdown ─────────────────────────────────────────────────
        log.info("agent.stopping")
        heartbeat_task.cancel()
        await manager.stop()
        watchdog.stop()
        await store.flush_to_disk()
        log.info("agent.stopped")


def main() -> None:
    parser = argparse.ArgumentParser(description="AI Minecraft Server Admin Agent")
    parser.add_argument(
        "--config",
        default="config",
        help="Path to config directory (default: ./config)",
    )
    args = parser.parse_args()
    asyncio.run(_run(Path(args.config)))


if __name__ == "__main__":
    main()
