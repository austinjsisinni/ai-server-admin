"""
Config loader — merges agent_config.yml and rules.yml into a single AgentConfig.
"""
from __future__ import annotations

from pathlib import Path
from typing import Any

import yaml

from src.policy.rules_validator import load_rules, RulesSchema


class AgentConfig:
    """Holds all runtime configuration for the agent."""

    def __init__(self, raw: dict[str, Any], rules: RulesSchema, config_dir: Path) -> None:
        self._raw = raw
        self.rules = rules
        self.config_dir = config_dir

        server = raw.get("server", {})
        self.plugin_base_url: str = server.get("base_url", "http://127.0.0.1:8190")
        self.plugin_api_key: str = server.get("api_key", "")
        self.request_timeout: float = float(server.get("request_timeout", 10.0))
        self.sse_reconnect_delay: float = float(server.get("sse_reconnect_delay", 5.0))

        llm_cfg = raw.get("llm", {})
        self.anthropic_api_key: str = llm_cfg.get("api_key", "")
        self.llm_model: str = llm_cfg.get("model", "claude-3-5-haiku-20241022")
        self.llm_max_tokens: int = int(llm_cfg.get("max_tokens", 1024))

        agent_cfg = raw.get("agent", {})
        self.data_dir: Path = Path(agent_cfg.get("data_dir", "data"))
        self.log_level: str = agent_cfg.get("log_level", "INFO")
        self.log_format: str = agent_cfg.get("log_format", "json")

        intervals_cfg = raw.get("loop_intervals", {})
        self.loop_intervals: dict[str, float] = {
            "observe": float(intervals_cfg.get("observe", 5.0)),
            "recovery": float(intervals_cfg.get("recovery", 10.0)),
            "moderation": float(intervals_cfg.get("moderation", 1.0)),
            "admin": float(intervals_cfg.get("admin", 30.0)),
            "memory": float(intervals_cfg.get("memory", 60.0)),
        }

    # Convenience passthrough for rules sub-objects
    @property
    def moderation_rules(self):
        return self.rules.moderation

    @property
    def recovery_rules(self):
        return self.rules.recovery


def load_config(config_dir: str | Path) -> AgentConfig:
    """
    Load agent_config.yml and rules.yml from *config_dir* and return a
    merged AgentConfig.  Raises FileNotFoundError if either file is missing.
    """
    config_dir = Path(config_dir)

    agent_config_path = config_dir / "agent_config.yml"
    rules_path = config_dir / "rules.yml"

    with agent_config_path.open("r", encoding="utf-8") as fh:
        raw: dict[str, Any] = yaml.safe_load(fh) or {}

    rules = load_rules(str(rules_path))

    return AgentConfig(raw=raw, rules=rules, config_dir=config_dir)
