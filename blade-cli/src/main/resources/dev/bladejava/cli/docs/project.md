# Project layout

Where each file goes. There is one layout and no configuration file.

```text
studio/
  AGENTS.md  CLAUDE.md
  blade  blade.cmd
  pom.xml
  src/main/java/studio/
  src/main/resources/db/001-start.sql
  src/main/resources/think/
  src/test/java/studio/
  web/
  Dockerfile  compose.yaml
  .github/
  .mcp.json  .codex/  .gemini/
  .env
```

| Path | What |
|---|---|
| `AGENTS.md`, `CLAUDE.md` | The rules for your agent and one line for each guide. `CLAUDE.md` points to `AGENTS.md` |
| `blade`, `blade.cmd` | Starts every command, and brings the right Blade and Java when they are missing |
| `pom.xml` | Java libraries go here |
| `src/main/java/studio/` | One class for each part of the business |
| `src/main/resources/db/` | [Tables](tables.md), one SQL file for each change. `sample.sql` is data to try it with |
| `src/main/resources/think/` | What a [model](models.md) should know, one file for each action |
| `src/test/java/studio/` | [Tests](tests.md) |
| `web/` | React, Vite, TypeScript, Tailwind, coss ui, TanStack Router and Query, one Playwright test. `web/src/blade.ts` and `blade.react.ts` are generated |
| `Dockerfile`, `compose.yaml` | The program and Postgres, for [any platform](docker.md) |
| `.github/` | `./blade check` for each pull request, and updates of libraries |
| `.mcp.json`, `.codex/`, `.gemini/` | Connect your agent when it opens the directory |
| `.env` | Optional: [settings](settings.md) fixed on your own computer. Never in git |

## API-only project without web/

`blade new studio --api` makes the same without `web/`. See [a page of its own](separate-page.md).

## Limits

- Do not edit `web/src/blade.ts` and `blade.react.ts`. `./blade run` writes it again when a method changes.
- Action names are unique in the whole project, because the method name is the address.

## Next steps

- [Installation and first app](install.md)
- [Reads and writes](read-write.md)
- [Schema migrations](tables.md)
