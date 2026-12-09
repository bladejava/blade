import chrome from "../chrome.json";

export interface PageMeta {
  tab: string;
  tabName: string;
  tabHref: string;
  group: string;
  groupName: string;
  prev: { slug: string; title: string; href: string } | null;
  next: { slug: string; title: string; href: string } | null;
}

const LANDING_TABS: Record<string, string> = {
  "": "docs",
  guides: "docs",
  examples: "examples",
  deploy: "deploy",
  reference: "reference",
};

export function resolvePage(route: string) {
  const i = /^\/zh(\/|$)/.test(route) ? 1 : 0;
  const clean = route.replace(/^\/zh(?=\/|$)/, "").replace(/^\/docs(?=\/|$)/, "").replace(/^\/|\/$/g, "");
  const slug = clean;
  const isLanding = slug in LANDING_TABS;
  const baseRoot = i ? "/m/zh/docs" : "/m/docs";
  const basePrefix = i ? "/m/zh/docs/" : "/m/docs/";
  const enHref = slug ? `/m/docs/${slug}` : "/m/docs";
  const zhHref = slug ? `/m/zh/docs/${slug}` : "/m/zh/docs";
  const selfHref = i ? zhHref : enHref;
  const otherHref = i ? enHref : zhHref;
  const mdHref = slug
    ? `${basePrefix}${slug}.md`
    : i ? "/m/zh/docs.md" : "/m/docs.md";

  const whereMap = chrome.where as Record<string, [string, string, string]>;
  const tabMeta = chrome.tabMeta as Record<string, { slug: string; name: [string, string] }>;
  const orderMap = chrome.order as Record<string, Array<{ slug: string; title: [string, string] }>>;

  let tab = LANDING_TABS[slug] ?? "docs";
  let group = "";
  let groupName = "";
  if (!isLanding && whereMap[slug]) {
    const [t, g, gn] = whereMap[slug];
    tab = t;
    group = g;
    groupName = (chrome.groupNames as Record<string, [string, string]>)[g]?.[i] ?? gn;
  } else if (slug === "guides") {
    groupName = i ? "指南" : "Guides";
  }

  const tm = tabMeta[tab] ?? tabMeta.docs;
  const tabName = tm.name[i];
  const tabHref = tm.slug ? `${basePrefix}${tm.slug}` : baseRoot;

  let prev: PageMeta["prev"] = null;
  let next: PageMeta["next"] = null;
  const seq = orderMap[tab] ?? [];
  if (isLanding) {
    if (slug === "" || slug === tm.slug) {
      const first = seq[0];
      if (first) next = { slug: first.slug, title: first.title[i], href: `${basePrefix}${first.slug}` };
    } else if (slug === "guides") {
      const firstGuide = seq.find((x) => whereMap[x.slug]?.[1] === "server");
      if (firstGuide) next = { slug: firstGuide.slug, title: firstGuide.title[i], href: `${basePrefix}${firstGuide.slug}` };
    }
  } else {
    const idx = seq.findIndex((x) => x.slug === slug);
    if (idx > 0) {
      const p = seq[idx - 1];
      prev = { slug: p.slug, title: p.title[i], href: `${basePrefix}${p.slug}` };
    }
    if (idx >= 0 && idx < seq.length - 1) {
      const n = seq[idx + 1];
      next = { slug: n.slug, title: n.title[i], href: `${basePrefix}${n.slug}` };
    }
  }

  const editUrl = isLanding
    ? null
    : `${chrome.repo}/edit/main/${i ? "site/docs/pages/zh" : "blade-cli/src/main/resources/dev/bladejava/cli/docs"}/${slug}.md`;

  return {
    i,
    slug,
    isLanding,
    tab,
    tabName,
    tabHref,
    group,
    groupName,
    enHref,
    zhHref,
    selfHref,
    otherHref,
    mdHref,
    editUrl,
    prev,
    next,
  };
}

export function sidebarHtml(route: string) {
  const { i, slug, tab, selfHref } = resolvePage(route);
  const raw = (chrome.sidebars as Record<string, [string, string]>)[tab][i];
  if (!slug) {
    return raw.replace(`href="${selfHref}"`, '$& aria-current="page"');
  }
  return raw.replace(`href="${selfHref}"`, '$& aria-current="page"');
}
