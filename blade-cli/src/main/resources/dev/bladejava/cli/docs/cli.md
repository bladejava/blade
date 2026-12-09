# CLI

Every Blade command. They ask no questions, and the exit code is 0 only when it worked.

| Command | What it does |
|---|---|
| `blade new studio` | Makes a project that compiles, has a login and passes its test |
| `blade new studio --api` | The same without a page |
| `./blade run` | Starts Postgres, the program and the page, and reloads what changed |
| `./blade check` | Compiles, applies every startup rule, runs the tests |
| `./blade db` | Opens `psql` |
| `./blade db reset` | Makes the local database new, from `db/` and `sample.sql`. Keeps settings |
| `./blade replay <job-id>` | Inspects a recorded job (read-only) and writes a JUnit 5 replay test |
| `./blade docs` | Lists the docs, one line each |
| `./blade docs login` | Prints one page |
| `./blade docs --find refund` | Searches |
| `./blade client FILE` | Writes `blade.ts` for a page that lives elsewhere; `--react` adds `blade.react.ts` beside it |
| `./blade build` | Packages the program, its page, and a minimal Java 27 runtime for the current OS/architecture |
| `./blade build --file` | Packs the same build into one self-extracting file |

`blade mcp` is started by your agent, not by you.

Inside a project, use its own script `./blade`, on Windows `.\blade`. It brings the version this project needs, and leaves the Java on the computer alone.

## Limits

- A command can be run again after it was cut off. Its last line says what to do next.
- `./blade build` builds for the machine's current OS and CPU architecture. To build a Linux container image from macOS or Windows, use the generated `Dockerfile` (`docker compose up --build`).
- There is no deploy command. [Deploying](docker.md) is `git push`.

## Next steps

- [Installation and first app](install.md)
- [Working with coding agents](agents.md)
- [Docker](docker.md)
