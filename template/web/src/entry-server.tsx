import { createMemoryHistory } from "@tanstack/react-router";
import { renderToString } from "react-dom/server";
import { App, createAppRouter } from "./router";

export async function render(url: string): Promise<{ html: string; title: string }> {
  const router = createAppRouter(createMemoryHistory({ initialEntries: [url] }));
  await router.load();
  const title = router.state.matches.at(-1)?.staticData.title;
  return { html: renderToString(<App router={router} />), title: title ? `${title} · Workspace` : "Workspace" };
}
