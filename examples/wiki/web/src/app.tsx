import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState, type FormEvent } from "react";
import { api, auth, type Wiki_Page as Page } from "@/blade";
import { mutation, query } from "@/blade.react";
import { Field, FormAlert } from "@/components/field";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Wiki } from "@/components/wiki";
import { cn } from "@/lib/utils";
import { lang, WORDS } from "@/words";

const words = WORDS[lang];
const pageInAddress = () => Number(location.hash.slice(1)) || null;

export function App() {
  const me = useQuery(query(auth.me));
  const user = me.data?.user ?? null;
  const pages = useQuery({ ...query(api.wiki.pages), enabled: Boolean(user) });
  const [open, setOpen] = useState(pageInAddress); // /#3 is page 3, so people can send each other a link
  const [draft, setDraft] = useState<Page | "new" | null>(null);

  useEffect(() => {
    const follow = () => {
      setDraft(null);
      setOpen(pageInAddress());
    };
    addEventListener("hashchange", follow);
    return () => removeEventListener("hashchange", follow);
  }, []);

  if (me.isPending) return null;
  if (!user) return <SignIn />;

  const all = pages.data ?? [];
  const page = all.find((one) => one.id === open) ?? all[0];

  function go(id: number | null) {
    setDraft(null);
    setOpen(id);
    location.hash = id === null ? "" : String(id);
  }

  return (
    <Wiki
      className="mx-auto h-dvh max-w-5xl"
      pages={all}
      open={open}
      onOpen={go}
      words={words}
      action={!draft && (
        <div className="flex gap-2">
          {page && <Button variant="outline" className={cn("h-11 sm:h-9", open === null && "max-sm:hidden")} onClick={() => setDraft(page)}>{words.edit}</Button>}
          <Button className="h-11 sm:h-9" onClick={() => setDraft("new")}>{words.add}</Button>
        </div>
      )}
    >
      {draft ? <Write page={draft === "new" ? null : draft} onDone={go} onCancel={() => setDraft(null)} />
        : pages.error ? <FormAlert message={pages.error.message} />
        : pages.data && !page ? <p>{words.empty}</p> : undefined}
    </Wiki>
  );
}

/** Runs a form's work once at a time, and keeps what went wrong for showing. */
function useSend(work: (text: (name: string) => string) => Promise<unknown>) {
  const [problem, setProblem] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  async function send(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = new FormData(e.currentTarget);
    setProblem(null);
    setBusy(true);
    try {
      await work((name) => String(form.get(name)));
    } catch (error) {
      setProblem(error instanceof Error ? error.message : words.failed);
    } finally {
      setBusy(false);
    }
  }
  return { problem, busy, send };
}

function Write({ page, onDone, onCancel }: { page: Page | null; onDone: (id: number) => void; onCancel: () => void }) {
  const add = useMutation(mutation(api.wiki.add));
  const edit = useMutation(mutation(api.wiki.edit));
  const { problem, busy, send } = useSend(async (text) => {
    const written = { title: text("title"), text: text("text") };
    onDone((await (page ? edit.mutateAsync({ id: page.id, version: page.version, ...written }) : add.mutateAsync(written))).id);
  });
  return (
    <form onSubmit={send} className="flex h-full flex-col gap-4">
      <FormAlert message={problem} />
      <Field id="title" label={words.title}><Input id="title" name="title" defaultValue={page?.title} required autoFocus className="h-11" /></Field>
      <label htmlFor="text" className="text-xs font-medium">{words.text}</label>
      <textarea
        id="text"
        name="text"
        defaultValue={page?.text}
        required
        className="-mt-2 min-h-40 w-full flex-1 resize-none rounded-md border border-input bg-background p-3 text-base leading-relaxed focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
      />
      <div className="flex gap-2">
        <Button type="submit" disabled={busy} className="h-11">{words.save}</Button>
        <Button variant="outline" onClick={onCancel} className="h-11">{words.cancel}</Button>
      </div>
    </form>
  );
}

function SignIn() {
  const client = useQueryClient();
  const { problem, busy, send } = useSend(async (text) => {
    await auth.login({ email: text("email"), password: text("password") });
    await client.invalidateQueries({ queryKey: ["blade"] });
  });
  return (
    <form onSubmit={send} className="mx-auto max-w-sm space-y-4 px-4 pt-24">
      <h1 className="text-xl font-semibold tracking-tight">Wiki</h1>
      <FormAlert message={problem} />
      <Field id="email" label={words.email}><Input id="email" name="email" type="email" autoComplete="email" required className="h-11" /></Field>
      <Field id="password" label={words.password}><Input id="password" name="password" type="password" autoComplete="current-password" required className="h-11" /></Field>
      <Button type="submit" disabled={busy} className="h-11 w-full">{words.signIn}</Button>
      <a href="/blade/login" className="flex h-11 items-center justify-center text-sm text-muted-foreground underline">{words.signUp}</a>
    </form>
  );
}
