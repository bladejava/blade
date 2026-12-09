import { useEffect, useRef, useState, type CSSProperties, type PointerEvent } from "react";
import { ChevronsLeftRight } from "lucide-react";
import { words } from "@/words";

/** The photo on the left of the line, the same photo without its background on the right. */
export function Compare({ before, after }: { before: string; after: string }) {
  const [at, setAt] = useState<number | null>(null); // null until somebody moves the line
  const [dragging, setDragging] = useState(false);
  const [cover, setCover] = useState(true); // landscape photos fill the 16:9 stage cleanly; square/portrait uploads use contain
  const pic = useRef<HTMLImageElement>(null);
  const line = at ?? 50;
  const fit = cover ? "object-cover" : "object-contain";
  const checkFit = (img: HTMLImageElement | null) => {
    if (img?.naturalHeight) setCover(img.naturalWidth / img.naturalHeight >= 1.35);
  };
  useEffect(() => checkFit(pic.current), [before]);
  const touched = useRef<number | null>(null); // where a finger came down, until it moves sideways

  function follow(e: PointerEvent<HTMLDivElement>) {
    const box = e.currentTarget.getBoundingClientRect();
    setAt(Math.min(100, Math.max(0, ((e.clientX - box.left) / box.width) * 100)));
  }

  return (
    <div
      className="compare group relative aspect-3/2 cursor-ew-resize touch-pan-y overflow-hidden rounded-md select-none has-focus-visible:ring-2 has-focus-visible:ring-ring sm:aspect-16/9"
      data-still={at === null || undefined}
      style={{ "--at": `${line}%` } as CSSProperties}
      onPointerDown={(e) => {
        if (e.button !== 0) return;
        e.currentTarget.setPointerCapture(e.pointerId);
        setDragging(true);
        touched.current = e.pointerType === "mouse" ? null : e.clientX;
        if (e.pointerType === "mouse") follow(e);
      }}
      onPointerMove={(e) => {
        if (!e.currentTarget.hasPointerCapture(e.pointerId)) return;
        if (touched.current !== null && Math.abs(e.clientX - touched.current) < 8) return; // it may be scrolling the page
        touched.current = null;
        follow(e);
      }}
      onPointerUp={() => setDragging(false)}
      onPointerCancel={() => setDragging(false)}
    >
      <div className="checker absolute inset-0 [clip-path:inset(0_0_0_var(--at))]">
        <img src={after} alt={words.after} draggable={false} className={`h-full w-full ${fit}`} />
      </div>
      <div className="absolute inset-0 bg-muted [clip-path:inset(0_calc(100%-var(--at))_0_0)]">
        <img
          ref={pic}
          src={before}
          alt={words.before}
          draggable={false}
          onLoad={(e) => checkFit(e.currentTarget)}
          className={`h-full w-full ${fit}`}
        />
      </div>
      <span className="absolute bottom-3 left-3 rounded-sm bg-foreground px-2 py-1 text-xs font-medium text-background">{words.before}</span>
      <span className="absolute right-3 bottom-3 rounded-sm bg-foreground px-2 py-1 text-xs font-medium text-background">{words.after}</span>
      <div className="absolute inset-y-0 left-(--at) w-0.5 -translate-x-1/2 bg-white shadow-[0_0_0_1px_rgb(0_0_0/0.25)]">
        <span className={`absolute top-1/2 left-1/2 grid h-11 w-11 -translate-1/2 place-items-center rounded-md bg-white text-black shadow-md transition-transform duration-150 ${dragging ? "scale-95" : "group-hover:scale-105"}`}>
          <ChevronsLeftRight className="h-5 w-5" strokeWidth={2} aria-hidden="true" />
        </span>
      </div>
      <input
        type="range"
        min={0}
        max={100}
        value={Math.round(line)}
        onChange={(e) => setAt(Number(e.target.value))}
        aria-label={words.compare}
        className="pointer-events-none absolute inset-0 h-full w-full opacity-0"
      />
    </div>
  );
}
