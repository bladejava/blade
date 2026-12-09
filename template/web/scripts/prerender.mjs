import fs from "node:fs";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const distDir = path.join(root, "dist");
const ssrDir = path.join(root, "dist-ssr");

const template = fs.readFileSync(path.join(distDir, "index.html"), "utf8");
const routes = fs
  .readFileSync(path.join(root, "prerender.txt"), "utf8")
  .split(/\r?\n/)
  .map((line) => line.trim())
  .filter((line) => line && !line.startsWith("#"));

const entry = path.join(ssrDir, "entry-server.js");
const { render } = await import(pathToFileURL(entry).href);

// Save a clean unrendered shell for non-prerendered SPA routes.
fs.writeFileSync(path.join(distDir, "_fallback.html"), template);

for (const route of routes) {
  const { html, title } = await render(route);
  let page = template.replace(
    '<div id="root"><!--app-html--></div>',
    `<div id="root" data-ssr="${route}">${html}</div>`,
  );
  if (title) page = page.replace(/<title>.*?<\/title>/, `<title>${title}</title>`);

  const target =
    route === "/" ? path.join(distDir, "index.html") : path.join(distDir, route.replace(/^\/+/, ""), "index.html");

  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.writeFileSync(target, page);
  console.log(`prerendered ${route} -> ${path.relative(root, target)}`);
}

fs.rmSync(ssrDir, { recursive: true, force: true });
