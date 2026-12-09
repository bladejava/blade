# Working on Blade

For people and coding agents changing Blade itself. To use Blade in a project, read [README.md](README.md).

## The contract comes first

[docs/CONTRACT.md](docs/CONTRACT.md) decides the public API, names, behaviour and architecture. To change one of those, update the contract first, then the code, tests and docs. If code and contract disagree, treat it as a bug.

## Build and test

Requires **Java 27** (Eclipse Temurin), Node 24+, and a local Postgres 16+ (`DATABASE_URL`):

```sh
./mvnw -B -ntp verify                                   # build and test all modules
./mvnw -pl blade test -Dtest=ArchitectureTest           # package DAG & internal isolation
./mvnw -pl blade test -Dtest=PublicApiTest              # public API surface lock
./mvnw -pl blade-cli verify -Dtest=DocsTest             # compile every Java file in docs
python3 e2e/drift.py                                    # verify zero drift against e2e/facts.json
```

Tests use JUnit 5 against a real Postgres database (`Blade.run(...)` or `Server.make()`). Every bug fix starts with a failing test.

## Architecture & layout

| Path | Responsibility |
|---|---|
| `blade/src/main/java/dev/bladejava/` | Public API types only (`dev.bladejava`). Depends only on `internal.spi`. |
| `blade/src/main/java/dev/bladejava/internal/` | Strict downward DAG: `spi` ← `dev.bladejava` ← `model` ← `data` ← `run` ← `web` ← `parts` ← `boot`. Enforced by `ArchitectureTest`. |
| `blade-cli/src/main/java/dev/bladejava/cli/` | `blade new`, `run`, `check`, `build`, `client`, `db`, `docs`, `mcp`, `npm`, `fetch`. |
| `blade-cli/src/main/resources/dev/bladejava/cli/docs/` | Bundled offline Markdown guides (compiled by `DocsTest`). |
| `template/web/` | Starter React + Vite + TanStack Query frontend copied by `blade new`. |
| `examples/` | End-to-end sample applications built and tested on every `mvn verify`. |
| `e2e/` | `facts.json`, `drift.py` consistency checker, and `first-hour.sh` clean-Debian E2E script. |

## Rules

- Keep `e2e/facts.json` as the single source of truth for organization, URL, port (`9000`), and forbidden legacy terms.
- Never document unimplemented features as available.
- Run every command and code snippet you document; `DocsTest` must stay green.
- Keep `PublicApiTest` and `ArchitectureTest` green — no upward package edges and no cycles.
