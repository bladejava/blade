// examples/photo's own page inside the homepage. It starts with what the program really made of the three samples
// (photos/*.png, downloaded from it on 2026-12-09); an upload goes to the program itself, behind /m/cutout/api/.
import { hydrate, options, type VNode } from "preact";
import { App } from "@/app";
import { PICTURES } from "virtual:pictures";
import "./out/style.css";

// the PNG is for downloading; on the page the same pictures are smaller
const before = options.vnode; // preact/compat
options.vnode = (node: VNode<any>) => {
  before?.(node);
  const small = node.type === "img" && PICTURES.small[node.props.src];
  if (!small) return;
  if (node.props.draggable !== false && node.props.class.includes("object-cover")) node.props.src = small.thumb;
  else Object.assign(node.props, { src: small.page, srcSet: `${small.mob} 680w, ${small.page} 960w, ${small.big} 1440w`, sizes: "(max-width:640px) calc(100vw - 32px), 640px", fetchPriority: "high" });
};

const AT = "/m/cutout";
Object.assign(globalThis, {
  cutoutFetch: async (url: string, init?: RequestInit) => {
    if (url === "/api/blade/errors") return new Response();
    const answer = await globalThis["fetch"](AT + url, init); // build.mjs turns a plain fetch into this function
    return new Response((await answer.text()).replaceAll('"/api/', `"${AT}/api/`), answer);
  },
  CutoutEvents: class extends ((globalThis as any)["EventSource"] ?? Object) { constructor(url: string) { super(AT + url); } },
});

export const page = <App recorded={PICTURES.account} />;
if (typeof document !== "undefined") hydrate(page, document.querySelector(".cutout")!);
