# Contributing to AI Server Admin

Thank you for your interest in contributing! This guide will help you get started.

## Table of Contents

- [Code of Conduct](#code-of-conduct)
- [Getting Started](#getting-started)
- [Development Setup](#development-setup)
- [Making Changes](#making-changes)
- [Pull Request Process](#pull-request-process)
- [Coding Standards](#coding-standards)
- [Testing](#testing)
- [Reporting Bugs](#reporting-bugs)
- [Requesting Features](#requesting-features)

## Code of Conduct

This project follows the [Contributor Covenant Code of Conduct](CODE_OF_CONDUCT.md). By participating, you are expected to uphold this code. Please report unacceptable behavior to the project maintainers.

## Getting Started

The project has two main components:

| Component | Language | Location |
|-----------|----------|----------|
| MCP Plugin | Java 17+ | `mcp-ai-tooling/` |
| AI Agent | Python 3.12+ | `agent/` |

You can contribute to either or both. Each has its own build system and test suite.

## Development Setup

### Java Plugin (`mcp-ai-tooling/`)

**Requirements:** Java 17+, Maven 3.8+ (or use `./mvnw`)

```bash
cd mcp-ai-tooling
./mvnw clean compile        # Compile
./mvnw test                 # Run tests
./mvnw clean package        # Build shaded jar
```

### Python Agent (`agent/`)

**Requirements:** Python 3.12+

```bash
cd agent
python -m venv .venv
source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -e ".[dev]"     # Install with dev dependencies
pytest                       # Run tests
```

## Making Changes

1. **Fork** the repository and create your branch from `main`:
   ```bash
   git checkout -b feature/my-feature
   ```

2. **Make your changes.** Keep commits focused — one logical change per commit.

3. **Write or update tests** for your changes. We enforce a minimum of **85% code coverage** on the Python agent.

4. **Ensure all tests pass** before pushing:
   ```bash
   # Java
   cd mcp-ai-tooling && ./mvnw test

   # Python
   cd agent && pytest
   ```

5. **Push** your branch and open a pull request.

## Pull Request Process

1. Fill out the pull request template completely.
2. Link any related issues using `Closes #123` or `Fixes #123`.
3. Ensure CI checks pass (tests, coverage, linting).
4. Request a review from a maintainer.
5. Address review feedback promptly.
6. Once approved, a maintainer will merge your PR.

### Commit Messages

We follow [Conventional Commits](https://www.conventionalcommits.org/):

```
<type>(<scope>): <description>

[optional body]

[optional footer(s)]
```

**Types:** `feat`, `fix`, `docs`, `style`, `refactor`, `test`, `chore`, `ci`, `perf`

**Scopes:** `plugin`, `agent`, `detect`, `policy`, `client`, `transport`, `docs`

**Examples:**
```
feat(agent): add TPS anomaly detection with rolling window
fix(plugin): handle null world in block query endpoint
docs: update REST API examples in README
test(detect): add grief detector unit tests for lava placement
```

## Coding Standards

### Java (Plugin)

- Target **Java 17** language features.
- Follow [Google Java Style Guide](https://google.github.io/styleguide/javaguide.html) with these adjustments:
  - 4-space indentation (no tabs).
  - 120-character line limit.
- Use `@Override`, `@Nullable`, and `@NotNull` annotations.
- Prefer immutable data structures where practical.
- All public APIs must have Javadoc.

### Python (Agent)

- Target **Python 3.12+**.
- Follow [PEP 8](https://peps.python.org/pep-0008/) style.
- 4-space indentation (no tabs).
- 100-character line limit.
- Use type hints for all function signatures.
- Use `structlog` for logging — never `print()`.
- All async code uses `asyncio` — no threads for I/O.

### YAML / JSON Configuration

- 2-space indentation.
- Use comments to explain non-obvious settings.

## Testing

### Python Agent

```bash
cd agent

# Run all tests
pytest

# Run only unit tests
pytest -m unit

# Run only integration tests
pytest -m integration

# Run with coverage
coverage run -m pytest
coverage report --fail-under=85
```

**Coverage requirement:** 85% minimum. PRs that drop coverage below this threshold will fail CI.

### Java Plugin

```bash
cd mcp-ai-tooling

# Run all tests
./mvnw test

# Run a specific test class
./mvnw test -Dtest=CommandExecutorTest
```

## Reporting Bugs

Use the [Bug Report](https://github.com/YOUR_USERNAME/ai-server-admin/issues/new?template=bug_report.yml) issue template. Include:

- Minecraft server version and Paper/Spigot build
- Plugin version
- Agent version
- Steps to reproduce
- Expected vs. actual behavior
- Relevant logs

## Requesting Features

Use the [Feature Request](https://github.com/YOUR_USERNAME/ai-server-admin/issues/new?template=feature_request.yml) issue template. Include:

- The use case or problem you're solving
- Your proposed solution
- Alternatives you've considered

## Questions?

Open a [Discussion](https://github.com/YOUR_USERNAME/ai-server-admin/discussions) for questions that aren't bugs or feature requests.

---

Thank you for helping make AI Server Admin better!
