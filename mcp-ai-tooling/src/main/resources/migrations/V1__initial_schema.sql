-- V1: Initial schema for mcp-ai-tooling

CREATE TABLE IF NOT EXISTS mcp_audit (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp   TEXT NOT NULL,
    agent_id    TEXT NOT NULL,
    request_id  TEXT NOT NULL,
    capability  TEXT NOT NULL,
    action_type TEXT NOT NULL,
    parameters  TEXT,
    result      TEXT NOT NULL,
    duration_ms INTEGER,
    side_effects TEXT,
    error_msg   TEXT
);

CREATE INDEX IF NOT EXISTS idx_audit_agent ON mcp_audit(agent_id);
CREATE INDEX IF NOT EXISTS idx_audit_timestamp ON mcp_audit(timestamp);
CREATE INDEX IF NOT EXISTS idx_audit_result ON mcp_audit(result);

CREATE TABLE IF NOT EXISTS mcp_snapshots (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp   TEXT NOT NULL,
    agent_id    TEXT NOT NULL,
    request_id  TEXT NOT NULL,
    world       TEXT NOT NULL,
    region      TEXT NOT NULL,
    block_data  BLOB NOT NULL,
    entity_data TEXT,
    restored    INTEGER DEFAULT 0,
    label       TEXT
);

CREATE INDEX IF NOT EXISTS idx_snapshot_timestamp ON mcp_snapshots(timestamp);
CREATE INDEX IF NOT EXISTS idx_snapshot_world ON mcp_snapshots(world);

CREATE TABLE IF NOT EXISTS mcp_sessions (
    id           TEXT PRIMARY KEY,
    agent_id     TEXT NOT NULL,
    connected    TEXT NOT NULL,
    disconnected TEXT,
    transport    TEXT NOT NULL,
    requests     INTEGER DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_session_agent ON mcp_sessions(agent_id);

CREATE TABLE IF NOT EXISTS mcp_schema_version (
    version INTEGER PRIMARY KEY,
    applied TEXT NOT NULL
);

INSERT OR IGNORE INTO mcp_schema_version(version, applied) VALUES(1, datetime('now'));
