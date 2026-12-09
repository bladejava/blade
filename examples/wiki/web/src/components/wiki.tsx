import type { ReactNode } from "react";
import { ArrowLeft, BookOpen } from "lucide-react";
import type { Wiki_Page as Page } from "@/blade";
import { cn } from "@/lib/utils";
import type { Words } from "@/words";

/** The list on the left and one page on the right; on a phone one of the two. */
export function Wiki({ pages, open, onOpen, words, action, more, children, className }: {
  pages: readonly Page[];
  open: number | null;
  onOpen: (id: number | null) => void;
  words: Words;
  action?: ReactNode;
  more?: ReactNode; // below the list
  children?: ReactNode; // in place of a page
  className?: string;
}) {
  const page = pages.find((one) => one.id === open) ?? pages[0];
  const list = open === null && !children; // what a phone shows

  return (
    <div className={cn("flex flex-col bg-background text-foreground", className)}>
      <header className="flex h-11 shrink-0 items-center gap-3 border-b border-border px-4 sm:h-12">
        <div className={cn("items-center gap-3 sm:flex", list ? "flex" : "hidden")}>
          <BookOpen className="h-4 w-4 shrink-0" strokeWidth={2} aria-hidden="true" />
          <p className="text-sm font-semibold tracking-tight">Wiki</p>
        </div>
        {!list && (
          <button type="button" onClick={() => onOpen(null)} className="flex h-11 cursor-pointer items-center gap-2 rounded-md px-2 -ml-2 text-sm font-medium transition-colors hover:bg-accent active:scale-[0.98] focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none sm:hidden">
            <ArrowLeft className="h-4 w-4 shrink-0" strokeWidth={2} aria-hidden="true" />
            {words.back}
          </button>
        )}
        {action && <div className="ml-auto">{action}</div>}
      </header>
      <div className="flex min-h-0 flex-1">
        <nav className={cn("w-full shrink-0 overflow-y-auto border-border p-2 sm:block sm:w-48 sm:border-r", !list && "hidden")}>
          <NavGroup title={words.pages}>
            {pages.map((one) => (
              <NavItem key={one.id} current={!children && one === page} onClick={() => onOpen(one.id)}>{one.title}</NavItem>
            ))}
          </NavGroup>
          {more}
        </nav>
        <div className={cn("min-w-0 flex-1 overflow-y-auto p-3.5 sm:block sm:p-5", list && "hidden")}>
          {children ?? (page && <Article page={page} />)}
        </div>
      </div>
    </div>
  );
}

function Article({ page }: { page: Page }) {
  return (
    <article className="max-w-prose">
      <h2 className="text-xl font-semibold tracking-tight">{page.title}</h2>
      <p className="mt-3 text-base leading-relaxed wrap-anywhere whitespace-pre-line">{page.text}</p>
    </article>
  );
}

export function NavGroup({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="pb-2">
      <p className="px-2 py-1.5 text-sm text-muted-foreground">{title}</p>
      {children}
    </div>
  );
}

export function NavItem({ current, onClick, children }: { current: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button
      type="button"
      aria-current={current || undefined}
      onClick={onClick}
      className={cn(
        "flex min-h-11 w-full cursor-pointer items-center rounded-md px-2 py-1.5 text-left text-sm text-balance transition-colors hover:bg-accent active:scale-[0.99] focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none focus-visible:ring-inset",
        current && "sm:bg-accent sm:font-medium",
      )}
    >
      {children}
    </button>
  );
}
