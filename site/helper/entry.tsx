// examples/helper's own page inside the homepage, with what it and Claude Code did (recorded.json, made from raw/ by build.mjs).
import { render } from "preact";
import { Recorded } from "@/recorded";
import { speak } from "@/words";
import recorded from "./recorded.json";
import "./out/style.css";

export function mount(el: HTMLElement, lang: "en" | "zh") {
  speak(lang);
  render(<Recorded recording={recorded[lang] as any} />, el);
}
