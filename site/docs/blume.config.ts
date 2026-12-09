import { defineConfig } from "blume";

const font = (name: string, file: string) => ({
  name,
  variants: [400, 500, 600].map((weight) => ({ src: `./fonts/${file}.woff2`, weight })),
});

export default defineConfig({
  title: "Blade",
  description: "The full-stack Java framework for coding agents.",
  content: { root: "content" },
  deployment: { base: process.env.BLADE_BASE ?? "/m" },
  feedback: false,
  agents: {
    llmsTxt: false,
    agentReadability: false,
    catalog: false,
    skillMd: false,
    api: false,
    webmcp: false,
  },
  seo: {
    og: { enabled: false },
    robots: false,
    sitemap: false,
  },
  markdown: {
    code: {
      theme: { light: "github-light-high-contrast", dark: "github-dark-high-contrast" },
    },
  },
  i18n: {
    defaultLocale: "en",
    locales: [
      { code: "en", label: "English" },
      { code: "zh", label: "中文" },
    ],
  },
  theme: {
    accent: { light: "#3c6b12", dark: "#a9d67c" },
    background: { light: "#f8faf4", dark: "#050705" },
    fonts: {
      display: font("Geist", "geist"),
      body: font("Geist", "geist"),
      mono: font("Geist Mono", "geist-mono"),
    },
  },
});
