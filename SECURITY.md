# Security Policy

## Supported Versions

| Version | Supported |
|---------|-----------|
| 0.1.x (current) | :white_check_mark: |

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues.**

If you discover a security vulnerability in AI Server Admin, we appreciate your help in disclosing it responsibly.

### How to Report

1. **GitHub Security Advisories (preferred):** Use [GitHub's private vulnerability reporting](https://github.com/YOUR_USERNAME/ai-server-admin/security/advisories/new) to submit a report directly.

2. **Email:** Send details to the email address listed in the maintainers' GitHub profiles.

### What to Include

- A description of the vulnerability and its potential impact.
- Detailed steps to reproduce the issue.
- The affected component (`mcp-ai-tooling` plugin, `agent`, or both).
- Any proof-of-concept code, if available.
- Your assessment of severity (Critical / High / Medium / Low).

### What to Expect

- **Acknowledgment** within **48 hours** of your report.
- **Status update** within **7 days** with our assessment and planned timeline.
- **Fix or mitigation** within **90 days** for confirmed vulnerabilities.
- Credit in the release notes (unless you prefer to remain anonymous).

### Scope

The following are in scope for security reports:

| Area | Examples |
|------|----------|
| **Authentication bypass** | Token validation flaws, ACL circumvention |
| **Remote code execution** | Command injection via API parameters |
| **Privilege escalation** | Agents gaining unintended permissions |
| **Data exposure** | Leaking tokens, player data, or server internals |
| **Denial of service** | Endpoints that crash the server or agent |
| **World corruption** | Mutations that bypass rollback/snapshot protection |

### Out of Scope

- Vulnerabilities in Minecraft itself, Paper/Spigot, or third-party plugins.
- Social engineering attacks against server operators.
- Issues requiring physical access to the server machine.
- Rate limiting or brute force on tokens (mitigated by token-hash + rate-limit config).

## Security Best Practices for Operators

- **Never expose port 8190 to the public internet.** Bind to `127.0.0.1` (the default) and use SSH tunnels or a reverse proxy if remote access is needed.
- **Use strong, unique tokens** and store only their SHA-256 hashes in `config.yml`.
- **Enable safe-mode** (`security.safe-mode.enabled: true`) when testing new agent configurations.
- **Review the command blacklist** — `op`, `deop`, `stop`, `ban`, and `ban-ip` are blocked by default.
- **Keep audit logging enabled** to maintain a full record of all agent actions.
- **Regularly update** to the latest version for security patches.
