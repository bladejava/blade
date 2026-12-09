# Contributing

Blade is kept small and strict on purpose. Open an issue before writing a new feature so we can agree on scope and fit with [docs/CONTRACT.md](docs/CONTRACT.md). Bug reports, security fixes, tests and clearer docs are always welcome.

## Reporting a bug

Include:
- Blade version and `java -version` output (Java 27)
- A minimal failing JUnit test or action class reproducing the issue
- What you expected vs. what happened

## Sending a pull request

1. Read [AGENTS.md](AGENTS.md) for the architecture, package layering and build commands.
2. If public behaviour or API changes, update [docs/CONTRACT.md](docs/CONTRACT.md) first.
3. Add a test that fails without your change.
4. Run `./mvnw -B -ntp verify` (with Java 27 and Postgres 16+) and `python3 e2e/drift.py`.
5. Keep pull requests focused on one change against `main`.

Contributions are licensed under the [Apache License 2.0](LICENSE). Please follow the [code of conduct](CODE_OF_CONDUCT.md).
