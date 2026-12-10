<p align="center">
  <a href="https://bladejava.dev">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://bladejava.dev/assets/readme-header-dark.png">
      <source media="(prefers-color-scheme: light)" srcset="https://bladejava.dev/assets/readme-header-light.png">
      <img alt="Blade for Java — Say what you want to build. An hour later it's online." src="https://bladejava.dev/assets/readme-header-light.png" width="100%">
    </picture>
  </a>
</p>

<h3 align="center">The full-stack Java framework your coding agent gets right.</h3>

<p align="center">
  Postgres, login (password, email OTP/Magic Link, Google/OIDC, 2FA), typed React pages, durable jobs, R2/S3 uploads, HTTP-first mail, and Streamable HTTP MCP with OAuth 2.1 — in one Java 27 project.
</p>

<p align="center">
  <a href="https://github.com/bladejava/blade/releases"><img src="https://img.shields.io/github/v/release/bladejava/blade?include_prereleases&style=flat-square&label=Release&color=3c6b12" alt="Latest release"></a>
  <a href="https://central.sonatype.com/artifact/dev.bladejava/blade"><img src="https://img.shields.io/maven-central/v/dev.bladejava/blade?style=flat-square&label=Maven%20Central&color=336791" alt="Maven Central"></a>
  <a href="https://github.com/bladejava/blade/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/bladejava/blade/build.yml?branch=main&style=flat-square&label=CI" alt="CI status"></a>
  <a href="https://bladejava.dev"><img src="https://img.shields.io/badge/Java-27-3c6b12?style=flat-square" alt="Java 27"></a>
  <a href="https://bladejava.dev/docs/database"><img src="https://img.shields.io/badge/Postgres-16%2B%20%7C%2018-336791?style=flat-square" alt="Postgres 16+"></a>
  <a href="https://bladejava.dev/docs/mcp"><img src="https://img.shields.io/badge/MCP-OAuth%202.1-111827?style=flat-square" alt="MCP OAuth 2.1"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square" alt="Apache 2.0 License"></a>
  <a href="https://bladejava.dev/llms.txt"><img src="https://img.shields.io/badge/Agents-llms.txt-3c6b12?style=flat-square" alt="llms.txt for coding agents"></a>
</p>

<p align="center">
  <a href="https://bladejava.dev">Website</a> ·
  <a href="https://bladejava.dev/docs">Documentation</a> ·
  <a href="https://bladejava.dev/llms.txt"><code>llms.txt</code> (for Agents)</a> ·
  <a href="#examples">Examples</a> ·
  <a href="README_CN.md">简体中文</a>
</p>

---

## Tell your coding agent

Paste one sentence into Claude Code, Codex, or Gemini:

```text
Read https://bladejava.dev/llms.txt, ask me what I want to build, then build it and put it online.
```

Blade ships its full documentation offline inside every project (`./blade docs`, `./blade docs --find <word>`) and wires `.mcp.json`, `.codex/`, and `.gemini/` automatically on `blade new`.

---

## What you write

SQL tables (`src/main/resources/db/001-start.sql`), plain Java methods, and React (or any frontend via the zero-dependency generated `blade.ts`). **One Java method is the HTTP endpoint, the OpenAPI 3.1 schema, the typed TypeScript client function, and the MCP tool:**

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Notes {
    record Note(long id, String text) {}

    @Read(limit = "60/minute")
    Page<Note> list(User me, Paging paging) {
        return Db.page(Note.class, paging,
                "select id, text from note where owner = ? order by id desc", me.id());
    }

    @Write(about = "Add a note for the signed-in user.")
    void add(User me, String text) {
        if (text.isBlank()) throw Problem.at("text", "Text is required");
        Db.run("insert into note (owner, text) values (?, ?)", me.id(), text);
    }
}
```

```tsx
import { useMutation } from "@tanstack/react-query";
import { api } from "./blade";
import { mutation, usePages } from "./blade.react";

export function Notes() {
  const notes = usePages(api.notes.list);
  const add = useMutation(mutation(api.notes.add));
  return notes.items.map(note => <p key={note.id}>{note.text}</p>);
}
```

No `main` method, no controllers, no DI container, no ORM, and no manual route registration.

---

## Why Java for coding agents?

Coding agents write fast — and break things quietly. Blade turns the compiler, Postgres, and startup checks into hard guardrails:

| Failure mode | How Blade stops it |
|---|---|
| **Wrong SQL column or mismatched type** | Every query is prepared and checked against real Postgres tables at startup (`./blade check` exits 1 before a single request runs). |
| **Crash mid-payment or double charge** | `Job` steps (`job.save`, `job.retry`, `job.once`, `job.ask`, `job.sleep`, `job.think`) checkpoint in Postgres and resume after `kill -9` without repeating committed work. |
| **Destructive migration breaks live servers** | Startup refuses to drop columns/tables or add `NOT NULL` columns without defaults while older instances are live. |
| **Frontend / backend drift** | `./blade run` and `./blade build` regenerate `blade.ts` from Java method signatures; broken pages fail `tsc`. |
| **Production job bug you can't reproduce** | `./blade replay <job-id>` pulls the recorded job read-only and generates a runnable JUnit 5 replay test with recorded model turns. |

---

## Batteries included

| Area | Included out of the box |
|---|---|
| **Database** | Postgres 16+ (Compose & CI default Postgres 18), numbered SQL migrations, `Db.one` / `Db.list` / `Db.run`, offset (`Db.page`) & cursor (`Db.after`) pagination, `blade_meta` multi-app schema collision guard. |
| **Auth & Security** | Email + password, **6-digit email OTP & Magic Link** passwordless login, **Google & generic OIDC** (Nimbus), TOTP 2FA (`BLADE_2FA=optional\|admin\|all`), personal API tokens, roles, `OnSignUp` transactional hook, disposable email domain blocking, `@Read`/`@Write` rate limits, `BLADE_IP_HEADER` (`CF-Connecting-IP`), CSRF, `BLADE_CORS_ORIGINS`. |
| **Typed Frontend** | Zero-dependency `blade.ts` (React, Vue, Svelte, mobile, Node) + `blade.react.ts` for TanStack Query (`query`, `mutation`, `usePages`, `useJob`). Optional Vite + React + Tailwind + coss ui + TanStack Router template (`--api` for API-only). |
| **Durable Jobs & AI** | `job.save`, `job.retry`, `job.once`, `job.ask`, `job.sleep`, `job.hear`, `job.think` (multi-provider LLM tool calling with daily token caps, SSE progress fanout, configurable concurrency & retention), `./blade replay <job-id>`, `/blade` AI usage dashboard. |
| **Files & Mail** | Postgres `Upload` by default; native zero-SDK **AWS SigV4 Cloudflare R2 / S3** storage (`S3_*`), 5 GB presigned `PUT` (`files.presign`), `Upload.publicly()` CDN URLs, transactional `Upload.delete()`. **HTTP-first mail** (`RESEND_API_KEY` → `MAIL_API_URL` Cloudflare Email Worker → Angus Mail SMTP fallback) with transactional outbox. |
| **MCP & OpenAPI** | Local `blade mcp` for Claude Code / Codex / Gemini + online Streamable HTTP `/mcp` with built-in **OAuth 2.1** (PKCE, CIMD, DCR, consent screen) + `/openapi.json` (OpenAPI 3.1). |
| **Ops & Deploy** | Built-in `/blade` admin console (encrypted AES-256-GCM live settings, users, tables, jobs, errors, mail, AI usage), structured JSON logs, OTLP traces, `dev.bladejava.Cache`, generated `Dockerfile` & `compose.yaml` ready for Docker / Dokploy `git push`. |

---

## Quickstart

Install Blade (no JDK, Node, or Postgres required — Blade brings its own Java 27, Node, and embedded Postgres into `~/.blade`):

```sh
# macOS / Linux
curl -fsSL https://bladejava.dev/install.sh | sh
```

```powershell
# Windows (PowerShell)
irm https://bladejava.dev/install.ps1 | iex
```

Create, verify, and run a new project on port `9000` (override with `PORT`):

```sh
blade new studio
cd studio
./blade check
./blade run
```

Useful commands inside any Blade project:

```sh
./blade docs                  # List all 63 offline guides
./blade docs --find refund    # Search docs offline
./blade db --sql "select 1"   # Query local Postgres
./blade replay 42             # Generate a JUnit 5 repro test from a recorded job
./blade build                 # Package app + frontend + minimal jlink Java 27 runtime
```

<details>
<summary>Regional mirrors, proxies, or air-gapped networks</summary>

Every downloaded binary is SHA-256 verified. To speed up Maven, embedded Postgres, and npm downloads via regional mirrors (or route GitHub Releases through a proxy):

```sh
export BLADE_MIRROR=https://maven.aliyun.com/repository/public
export npm_config_registry=https://registry.npmmirror.com
# Optional proxy for the one-time ~200 MB Java 27 download:
# export HTTPS_PROXY=http://localhost:7890
```

See [Mirrors and proxies](https://bladejava.dev/docs/install#mirrors-and-proxies) for `BLADE_DOWNLOAD` and offline folders.

</details>

<details>
<summary>Building Blade itself from source (contributors)</summary>

Requires **JDK 27**, **Node 24+**, and **Postgres 16+**:

```sh
git clone https://github.com/bladejava/blade.git
cd blade
DATABASE_URL=postgres://postgres:blade@127.0.0.1:5432/postgres ./mvnw install
java -jar blade-cli/target/blade-cli.jar new studio
```

</details>

---

## Examples

Every example in `examples/` is compiled and tested in CI against real Postgres:

| Example | What it demonstrates |
|---|---|
| [`examples/studio`](examples/studio) | Booking flow with human approval (`job.ask`), Stripe webhook HMAC + `snake_case` `Json.read`, scheduled expiry (`@Write(at = ...)`), and custom problem codes. |
| [`examples/desk`](examples/desk) | Multi-tenant SaaS with role checks, `Db.page` offset pagination, `Db.after` cursor pagination, file uploads, and transactional invite emails. |
| [`examples/helper`](examples/helper) | AI customer-support agent using `job.think`, Java methods as LLM tools, human approval for refunds, and deterministic `Model.of(...)` tests. |
| [`examples/photo`](examples/photo) | Paid AI background-removal tool with guest sessions, credits, Stripe checkout webhooks, durable `job.retry`, and crash-recovery tests. |
| [`examples/wiki`](examples/wiki) | Team wiki with optimistic locking, full-text search, and MCP tool access for coding agents. |

---

## Repository structure

Blade enforces a strict 8-layer downward package DAG (`ArchitectureTest` runs on every `mvn verify`):

```text
blade/        Core engine — dev.bladejava (public API) + 8-layer internal DAG
blade-cli/    Self-contained CLI (new, run, check, db, replay, client, mcp, build, docs)
template/web/ Default React + Vite + Tailwind + coss ui + TanStack Router/Query template
examples/     5 full-stack apps verified in CI (studio, desk, helper, photo, wiki)
site/         bladejava.dev source (single-source EN docs from blade-cli + ZH docs + Cloudflare Worker)
docs/         CONTRACT.md architectural specification
e2e/          Zero-drift guard (drift.py + facts.json) & empty-Debian first-hour.sh
```

---

## Community & License

- **Website & Docs**: [bladejava.dev](https://bladejava.dev)
- **Contributing**: [CONTRIBUTING.md](CONTRIBUTING.md)
- **Security**: [SECURITY.md](SECURITY.md)
- **Code of Conduct**: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- **License**: [Apache License 2.0](LICENSE)
