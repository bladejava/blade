// raw/ -> recorded.json, then out/helper.js and out/helper.css. node build.mjs [worktree]
import { fileURLToPath, pathToFileURL } from "node:url"; import fs from "node:fs"; import path from "node:path"; import { gzipSync } from "node:zlib";
const here = path.dirname(fileURLToPath(import.meta.url)), app = (process.argv[2] || path.resolve(here, "../..")) + "/examples/helper", web = app + "/web";
const load = f => import(pathToFileURL(path.join(web, "node_modules", f))), { build } = await load("vite/dist/node/index.js"), tailwind = (await load("@tailwindcss/vite/dist/index.mjs")).default;

// Every text and every tool call of Claude Code, in order and unchanged. The order and the owner's answer come from the program.
const said = name => fs.readFileSync(`${here}/raw/${name}.jsonl`, "utf8").trim().split("\n").map(JSON.parse).filter(m => m.type === "assistant").flatMap(m => m.message.content)
  .flatMap(c => c.type === "text" ? [{ who: "agent", text: c.text }] : c.type === "tool_use" ? [{ who: "tool", tool: c.name.replace("mcp__shop__", "") }] : []);
const recorded = {};
for (const lang of ["en", "zh"]) {
  const program = JSON.parse(fs.readFileSync(`${here}/raw/${lang}-program.json`, "utf8")), first = [{ who: "customer", text: program.asks }, ...said(lang + "-ask")];
  const talk = (at, more) => ({ customer: program.customer, order: program[at].orders.find(o => o.id === program[at].job.input.orderId), state: program[at].job.state, lines: [...first, ...more] });
  const after = at => talk(at, [{ who: "owner", yes: program[at].job.steps.find(s => s.kind === "ask").result }, ...said(`${lang}-${at}`)]);
  recorded[lang] = { before: talk("before", []), yes: after("yes"), no: after("no") };
}
fs.writeFileSync(here + "/recorded.json", JSON.stringify(recorded, null, 1));
const { code } = JSON.parse(fs.readFileSync(here + "/meta.json", "utf8")), plain = t => t.replace(/^ +/gm, "");
if (!plain(fs.readFileSync(app + "/src/main/java/helper/Support.java", "utf8")).includes(plain(code))) throw new Error("meta.json shows code that is not in Support.java");

fs.mkdirSync(here + "/out", { recursive: true });
fs.writeFileSync(here + "/out/style.css", fs.readFileSync(here + "/style.css", "utf8").replaceAll(/"tailwindcss\/(theme|utilities)"/g, `"${web}/node_modules/tailwindcss/$1.css"`) + `@source "${web}/src/{desk,recorded}.tsx";@source "${web}/src/components/ui/button.tsx";`);
const preact = n => path.join(here, "node_modules/preact", n), jsx = preact("jsx-runtime/dist/jsxRuntime.module.js");
await build({ configFile: false, root: here, logLevel: "warn", publicDir: false, plugins: [tailwind()], define: { "process.env.NODE_ENV": '"production"' }, oxc: { jsx: { runtime: "automatic", importSource: "preact" } },
  resolve: { alias: [{ find: "@", replacement: web + "/src" }, { find: /^react-dom$|^react$/, replacement: preact("compat/dist/compat.module.js") }, { find: /^(p?react)\/jsx-runtime$/, replacement: jsx }, { find: /^preact\/hooks$/, replacement: preact("hooks/dist/hooks.module.js") }, { find: /^preact$/, replacement: preact("dist/preact.module.js") }] },
  build: { outDir: here + "/out", emptyOutDir: false, target: "es2022", lib: { entry: here + "/entry.tsx", formats: ["es"], cssFileName: "helper", fileName: () => "helper.js" }, rollupOptions: { onLog: (level, log, show) => log.code === "MODULE_LEVEL_DIRECTIVE" || show(level, log) } } });
for (const f of ["helper.js", "helper.css"]) console.log(f, gzipSync(fs.readFileSync(`${here}/out/${f}`)).length, "bytes gzip");
