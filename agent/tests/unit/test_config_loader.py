"""
tests/unit/test_config_loader.py — unit tests for config_loader.load_config().
"""
from __future__ import annotations

from pathlib import Path

import pytest


MINIMAL_AGENT_CONFIG = """\
server:
  base_url: "http://localhost:8190"
  api_key: "test-key"
  request_timeout: 5.0
  sse_reconnect_delay: 2.0

llm:
  api_key: "sk-test"
  model: "claude-test"
  max_tokens: 512

agent:
  data_dir: "/tmp/test-data"
  log_level: "DEBUG"
  log_format: "console"

loop_intervals:
  observe: 3.0
  recovery: 7.0
  moderation: 0.5
  admin: 20.0
  memory: 45.0
"""

MINIMAL_RULES = """\
forbidden_actions: []
forbidden_commands: []

rate_limits:
  global_max_actions_per_minute: 15
  per_type: {}

cooldowns:
  kick_same_player: 0
  warn_same_player: 0
  ban_same_player: 0
  mute_same_player: 0
  broadcast_same_message: 0

escalation:
  min_warnings_before_mute: 1
  min_warnings_before_kick: 2
  min_warnings_before_ban: 3
  ban_requires_confirmation: false
  ban_max_duration_hours: 24
  mute_warning_lookback_days: 1.0
  kick_warning_lookback_days: 1.0
  ban_warning_lookback_days: 7.0

moderation:
  chat_llm_confidence_threshold: 0.7
  grief_auto_threshold: 50.0
  grief_llm_threshold: 25.0
  max_chat_warnings_before_mute: 3
  mute_duration_minutes: 30

recovery:
  tps_degraded: 18.0
  tps_stressed: 15.0
  tps_critical: 10.0
  max_entities_per_world: 500
  max_loaded_chunks: 5000
  entity_overflow_escalation_seconds: 60
  tps_stressed_escalation_seconds: 60

protected_players: []
safe_mode_triggers: []
"""


@pytest.fixture
def config_dir(tmp_path: Path) -> Path:
    (tmp_path / "agent_config.yml").write_text(MINIMAL_AGENT_CONFIG, encoding="utf-8")
    (tmp_path / "rules.yml").write_text(MINIMAL_RULES, encoding="utf-8")
    return tmp_path


class TestLoadConfig:

    def test_loads_server_url(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.plugin_base_url == "http://localhost:8190"

    def test_loads_api_key(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.plugin_api_key == "test-key"

    def test_loads_llm_model(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.llm_model == "claude-test"

    def test_loads_log_level(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.log_level == "DEBUG"

    def test_loads_loop_intervals(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.loop_intervals["observe"] == 3.0
        assert cfg.loop_intervals["admin"] == 20.0

    def test_loads_rules(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.rules is not None
        assert cfg.rules.moderation.chat_llm_confidence_threshold == pytest.approx(0.7)

    def test_moderation_rules_property(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.moderation_rules is cfg.rules.moderation

    def test_recovery_rules_property(self, config_dir: Path) -> None:
        from src.util.config_loader import load_config
        cfg = load_config(config_dir)
        assert cfg.recovery_rules is cfg.rules.recovery

    def test_missing_agent_config_raises(self, tmp_path: Path) -> None:
        from src.util.config_loader import load_config
        # Only write rules.yml, not agent_config.yml
        (tmp_path / "rules.yml").write_text(MINIMAL_RULES, encoding="utf-8")
        with pytest.raises(FileNotFoundError):
            load_config(tmp_path)

    def test_defaults_for_missing_sections(self, tmp_path: Path) -> None:
        """A minimal agent_config with no optional sections uses defaults."""
        from src.util.config_loader import load_config
        (tmp_path / "agent_config.yml").write_text("{}\n", encoding="utf-8")
        (tmp_path / "rules.yml").write_text(MINIMAL_RULES, encoding="utf-8")
        cfg = load_config(tmp_path)
        assert cfg.plugin_base_url == "http://127.0.0.1:8190"
        assert cfg.llm_model == "claude-3-5-haiku-20241022"
