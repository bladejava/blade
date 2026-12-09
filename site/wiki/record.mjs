// Asks Claude Code the questions in pages.json. It answers from the running examples/wiki (127.0.0.1:25321) over MCP.
// node record.mjs [en|zh]: puts the pages of that language into the program, then one `claude -p` for each question -> raw/*.jsonl, as it came.
// node record.mjs build: raw/ -> recorded.json, nothing changed. WIKI_PASSWORD: the account made at the first run.
import fs from "node:fs"; import { spawnSync } from "node:child_process"; import path from "node:path"; import os from "node:os";
const here = import.meta.dirname, U = "http://127.0.0.1:25321", all = JSON.parse(fs.readFileSync(here + "/pages.json", "utf8")), [what] = process.argv.slice(2);
const lines = f => fs.readFileSync(f, "utf8").trim().split("\n").map(l => JSON.parse(l));

if (what === "build") {
  const out = {};
  for (const lang of ["en", "zh"]) out[lang] = { pages: JSON.parse(fs.readFileSync(`${here}/raw/${lang}-pages.json`, "utf8")), asked: all[lang].questions.map((question, i) => {
    const events = lines(`${here}/raw/${lang}-${i + 1}.jsonl`), parts = events.flatMap(e => Array.isArray(e.message?.content) ? e.message.content : []);
    const calls = parts.filter(p => p.type === "tool_use").map(p => { const r = parts.find(q => q.tool_use_id === p.id); return { tool: p.name, input: p.input, result: typeof r.content === "string" ? r.content : r.content.map(c => c.text).join("") }; });
    return { question, calls, answer: events.find(e => e.type === "result").result };
  }) };
  fs.writeFileSync(here + "/recorded.json", JSON.stringify(out, null, 1) + "\n"); process.exit();
}

let cookie = "";
const ask = async (at, body) => { const r = await fetch(U + at, { method: body ? "POST" : "GET", headers: { "Content-Type": "application/json", Origin: U, cookie }, body: body && JSON.stringify(body) }); cookie ||= r.headers.get("set-cookie")?.split(";")[0] ?? ""; if (!r.ok) throw Error(at + " " + r.status + " " + await r.text()); return r.json(); };
const me = { email: "mia@example.com", password: process.env.WIKI_PASSWORD };
await ask("/api/blade/login", me).catch(() => ask("/api/blade/signup", { name: "Mia", ...me }));
const now = await ask("/api/pages");
for (const [i, [title, text]] of all[what].pages.entries()) await (now[i] ? ask("/api/edit", { id: now[i].id, title, text, version: now[i].version }) : ask("/api/add", { title, text }));
fs.writeFileSync(`${here}/raw/${what}-pages.json`, JSON.stringify(await ask("/api/pages"), null, 1));
const { token } = await ask("/api/blade/tokens", { name: "Claude Code" });
const desk = fs.mkdtempSync(os.tmpdir() + "/desk-"); fs.copyFileSync(here + "/desk/CLAUDE.md", desk + "/CLAUDE.md"); // an empty directory, so that only this CLAUDE.md is read
for (const [i, question] of all[what].questions.entries()) {
  const file = `${here}/raw/${what}-${i + 1}.jsonl`; if (fs.existsSync(file)) continue; // asked already
  const r = spawnSync("claude", ["-p", question, "--model", "sonnet", "--setting-sources", "project", "--strict-mcp-config", "--mcp-config", here + "/desk/mcp.json", "--tools", "", "--allowedTools", "mcp__wiki__search,mcp__wiki__pages", "--output-format", "stream-json", "--verbose", "--no-session-persistence"], { cwd: desk, env: { ...process.env, WIKI_TOKEN: token }, encoding: "utf8", timeout: 180000 });
  if (r.status !== 0) throw Error(r.stderr + r.stdout.slice(-2000));
  fs.writeFileSync(file, r.stdout); console.log(question, "\n ", r.stdout.trim().split("\n").map(l => JSON.parse(l)).find(e => e.type === "result").result);
}
