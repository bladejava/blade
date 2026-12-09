// examples/wiki's own page inside the homepage, with its pages and what Claude Code asked it over MCP (recorded.json, 2026-12-09). Nothing here asks a server.
import { render } from "preact";
import { useEffect, useRef, useState } from "preact/hooks";
import { Check, ChevronRight, FileText, LoaderCircle } from "lucide-react";
import { NavGroup, NavItem, Wiki } from "@/components/wiki";
import { Button } from "@/components/ui/button";
import { WORDS } from "@/words";
import recorded from "./recorded.json";
import "./out/style.css";

type Lang = "en" | "zh";
type Asked = { question: string; calls: { tool: string; input: object; result: string }[]; answer: string };
const SAY = {
  en: { ask: "Ask Claude Code", via: "over MCP", none: "Nothing found", comma: ", ", running: "Calling tool…" },
  zh: { ask: "问 Claude Code", via: "经 MCP", none: "没找到", comma: "、", running: "调用工具中…" },
};
const calm = () => typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;

function Home({ lang }: { lang: Lang }) {
  const { pages, asked } = recorded[lang] as { pages: typeof recorded.en.pages; asked: Asked[] };
  const [at, setAt] = useState<{ page: number | null; asked?: Asked }>({ page: null, asked: asked[0] });
  const [seen] = useState(() => new Set<Asked>());
  const open = (page: number | null) => setAt({ page });
  return (
    <Wiki
      className="h-full"
      pages={pages}
      open={at.page}
      onOpen={open}
      words={WORDS[lang]}
      more={
        <NavGroup title={SAY[lang].ask}>
          {asked.map((one) => (
            <NavItem key={one.question} current={one === at.asked} onClick={() => setAt({ page: null, asked: one })}>
              <span>{one.question.split(/(?<=，)/).map((part) => <span key={part} className="inline-block">{part}</span>)}</span>
            </NavItem>
          ))}
        </NavGroup>
      }
    >
      {at.asked && <Session key={at.asked.question} asked={at.asked} seen={seen} lang={lang} onOpen={open} />}
    </Wiki>
  );
}

/** What was recorded, played like a real agent the first time: each MCP call runs then completes, then the answer streams out. */
function Session({ asked, seen, lang, onOpen }: { asked: Asked; seen: Set<Asked>; lang: Lang; onOpen: (page: number) => void }) {
  const say = SAY[lang];
  const [, answer, title, page] = asked.answer.match(/^(.*?)\s*\[(.+)\]\(#(\d+)\)$/s)!; // the link it ends with is the button
  const toolSteps = asked.calls.length * 2;
  const instant = seen.has(asked) || calm();
  const [step, setStep] = useState(instant ? toolSteps : 0);
  const [chars, setChars] = useState(instant ? answer.length : 0);
  const box = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const parent = box.current?.parentElement;
    if (parent && !instant && (step > 0 || chars > 0)) {
      parent.scrollTop = parent.scrollHeight;
    }
  }, [step, chars, instant]);

  useEffect(() => {
    if (step < toolSteps) {
      if (calm()) {
        setStep(toolSteps);
        setChars(answer.length);
        seen.add(asked);
        return;
      }
      const delay = step === 0 ? 180 : step % 2 === 1 ? 420 : 140;
      const timer = setTimeout(() => setStep(step + 1), delay);
      return () => clearTimeout(timer);
    }
    if (chars < answer.length) {
      if (calm()) {
        setChars(answer.length);
        seen.add(asked);
        return;
      }
      const chunk = lang === "zh" ? 2 : 4;
      const timer = setTimeout(() => setChars(Math.min(answer.length, chars + chunk)), chars === 0 ? 140 : 18);
      return () => clearTimeout(timer);
    }
    seen.add(asked);
  }, [step, chars, toolSteps, answer.length, lang, asked, seen]);

  const streaming = step >= toolSteps && chars > 0 && chars < answer.length;
  const answerDone = step >= toolSteps && chars >= answer.length;

  return (
    <div ref={box} className="flex flex-col gap-2.5 sm:gap-3.5">
      <p className="text-xs text-muted-foreground sm:text-sm"><b className="font-medium text-foreground">Claude Code</b> {say.via}</p>
      <p className="rounded-md bg-muted px-3 py-2 text-sm text-pretty sm:py-2.5 sm:text-base">{asked.question}</p>
      {asked.calls.slice(0, Math.ceil(step / 2)).map((call, i) => {
        const titles = (JSON.parse(call.result) as { title: string }[]).map((one) => one.title).join(say.comma) || say.none;
        const done = step >= i * 2 + 2;
        return (
          <details key={i} className="group font-mono text-xs sm:text-sm" data-tool-state={done ? "done" : "running"}>
            <summary className="flex min-h-11 cursor-pointer list-none items-start gap-2 rounded-md px-1.5 py-1.5 -mx-1.5 transition-colors hover:bg-accent/60 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
              {done ? (
                <ChevronRight className="mt-0.5 h-4 w-4 shrink-0 text-muted-foreground transition-transform duration-150 group-open:rotate-90" strokeWidth={2} aria-hidden="true" />
              ) : (
                <LoaderCircle className="mt-0.5 h-4 w-4 shrink-0 animate-spin text-ring" aria-hidden="true" />
              )}
              <span className="min-w-0 flex-1">
                <span className="inline-flex flex-wrap items-center">
                  <b className="font-medium text-ring">{call.tool.replace("mcp__wiki__", "")}</b>
                  <span>({Object.entries(call.input).map(([name, value]) => `${name}: ${JSON.stringify(value)}`).join(", ")})</span>
                  {done && <Check className="ml-1.5 inline h-3.5 w-3.5 text-ring" strokeWidth={2.5} aria-hidden="true" />}
                </span>
                <span className="block text-muted-foreground">{done ? titles : say.running}</span>
              </span>
            </summary>
            {done && <p className="mt-1 ml-6 rounded-sm bg-muted/60 p-2 text-xs text-muted-foreground wrap-anywhere whitespace-pre-wrap">{call.result}</p>}
          </details>
        );
      })}
      <div role="status">
        {chars > 0 && (
          <p className="text-sm leading-relaxed text-pretty whitespace-pre-line sm:text-base" data-streaming={streaming || undefined}>
            {answer.slice(0, chars)}
            {streaming && <span className="ml-0.5 inline-block h-[1em] w-[2px] align-[-0.15em] bg-current animate-pulse" aria-hidden="true" />}
          </p>
        )}
        {answerDone && (
          <Button variant="outline" className="mt-2.5 h-11 transition-transform active:scale-[0.98] sm:mt-3" onClick={() => onOpen(Number(page))}>
            <FileText className="h-4 w-4 shrink-0" strokeWidth={2} aria-hidden="true" />
            {title}
          </Button>
        )}
      </div>
    </div>
  );
}

export function mount(el: HTMLElement, lang: Lang) {
  render(<Home lang={lang} />, el);
}
