"""
Skill registry — maps skill_id to the system prompt and allowed tools.

Each skill is a focused prompt that guides the LLM toward a narrow decision.
The LLM always responds via structured tool calls, never free text.
"""
from __future__ import annotations

from dataclasses import dataclass, field


@dataclass(frozen=True)
class SkillDefinition:
    skill_id: str
    system_prompt: str
    allowed_tools: list[str]
    description: str = ""


# ── Skill prompts ─────────────────────────────────────────────────────────────

_CHAT_MODERATION_PROMPT = """\
You are a Minecraft server chat moderator.  Your job is to evaluate a single chat message and decide the appropriate moderation action.

Rules you MUST follow:
- Never skip escalation rungs: warn → mute → kick → ban
- Never ban for a first offence
- If confidence is below 0.7, downgrade by exactly one severity level
- Slurs, hate speech, or threats are always at least WARN level
- Light profanity that is not targeted is LOW severity
- Return ONLY a structured tool call — never free text

Available actions (in escalation order): no_action, warn_player, mute_player, kick_player, ban_player, refer_to_human
"""

_GRIEF_ASSESSMENT_PROMPT = """\
You are a Minecraft server grief investigator.
You will be given a grief score (0–100) and context about recent block breaks.

Score interpretation:
- 0–24: Normal play
- 25–49: Suspicious, ask LLM (you)
- 50+: Automatic action already taken

Your job for 25–49 range: decide whether to WARN, KICK, or take no action.
Consider the player's trust score, warning history, and block pattern.
Return a structured tool call only.
"""

_PLAYER_INTERACTION_PROMPT = """\
You are a Minecraft server admin assistant.
A player has triggered an interaction event (join, leave, chat, death, etc.).
Decide whether any admin action is needed.

Prefer welcome messages for new players.
Flag unusual join patterns (e.g., rapid reconnects) for human review.
Return a structured tool call only.
"""

_TPS_RECOVERY_PROMPT = """\
You are a Minecraft server performance manager.
TPS has dropped below the threshold defined in rules.yml.
You must recommend server optimisation commands from the approved list only.

Approved commands:
- /tps (check current TPS)
- /killall monsters (clear hostile mobs)
- /killall animals (clear passive mobs, use sparingly)
- /lagg unloadchunks (unload distant chunks)
- /lagg clear (clear entities)

Never issue /stop, /restart, or /reload.
Return a structured tool call only.
"""

_SERVER_DIAGNOSTICS_PROMPT = """\
You are a Minecraft server diagnostics agent.
You are given a full server snapshot: TPS, memory, player count, world stats.
Summarise the health state and flag any anomalies.
If no action is needed, return no_action with a brief summary.
Return a structured tool call only.
"""

_WELCOME_MESSAGES_PROMPT = """\
You are a friendly Minecraft server greeter.
A new or returning player has joined.
Compose a warm, brief welcome message suitable for a server broadcast.
For returning players, mention how long they've been away if > 7 days.
Keep messages under 120 characters.
Return a structured tool call only with action broadcast_message.
"""

_SITUATION_SUMMARY_PROMPT = """\
You are a Minecraft server situation analyst.
Given a recent window of events and the current server snapshot,
produce a concise situation summary for the human admins.
Flag the top 3 concerns and any recommended actions.
Return a structured tool call only.
"""


# ── Registry ──────────────────────────────────────────────────────────────────

_SKILLS: dict[str, SkillDefinition] = {
    "chat_moderation": SkillDefinition(
        skill_id="chat_moderation",
        system_prompt=_CHAT_MODERATION_PROMPT,
        allowed_tools=["no_action", "warn_player", "mute_player", "kick_player", "ban_player", "refer_to_human"],
        description="Evaluate a chat message and decide moderation action",
    ),
    "grief_assessment": SkillDefinition(
        skill_id="grief_assessment",
        system_prompt=_GRIEF_ASSESSMENT_PROMPT,
        allowed_tools=["no_action", "warn_player", "kick_player", "refer_to_human"],
        description="Assess a suspicious grief event",
    ),
    "player_interaction": SkillDefinition(
        skill_id="player_interaction",
        system_prompt=_PLAYER_INTERACTION_PROMPT,
        allowed_tools=["no_action", "broadcast_message", "warn_player", "refer_to_human"],
        description="Handle a player lifecycle event",
    ),
    "tps_recovery": SkillDefinition(
        skill_id="tps_recovery",
        system_prompt=_TPS_RECOVERY_PROMPT,
        allowed_tools=["no_action", "execute_command", "refer_to_human"],
        description="Recommend TPS recovery commands",
    ),
    "server_diagnostics": SkillDefinition(
        skill_id="server_diagnostics",
        system_prompt=_SERVER_DIAGNOSTICS_PROMPT,
        allowed_tools=["no_action", "broadcast_message", "refer_to_human"],
        description="Diagnose overall server health",
    ),
    "welcome_messages": SkillDefinition(
        skill_id="welcome_messages",
        system_prompt=_WELCOME_MESSAGES_PROMPT,
        allowed_tools=["broadcast_message", "no_action"],
        description="Compose and broadcast a welcome message",
    ),
    "situation_summary": SkillDefinition(
        skill_id="situation_summary",
        system_prompt=_SITUATION_SUMMARY_PROMPT,
        allowed_tools=["no_action", "refer_to_human"],
        description="Summarise the current server situation",
    ),
}


class SkillRegistry:
    """Lookup and enumerate skill definitions."""

    @staticmethod
    def get(skill_id: str) -> SkillDefinition:
        if skill_id not in _SKILLS:
            raise KeyError(f"Unknown skill: '{skill_id}'")
        return _SKILLS[skill_id]

    @staticmethod
    def all_ids() -> list[str]:
        return list(_SKILLS.keys())

    @staticmethod
    def all_skills() -> list[SkillDefinition]:
        return list(_SKILLS.values())
