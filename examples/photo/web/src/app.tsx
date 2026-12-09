import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState, type FormEvent } from "react";
import { Download, LoaderCircle, Scissors, Upload as UploadIcon } from "lucide-react";
import { api, auth, BladeError, isJobRef, type Account, type Photo } from "@/blade";
import { mutation, query, useJob } from "@/blade.react";
import { Compare } from "@/components/compare";
import { Field, FormAlert } from "@/components/field";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { words } from "@/words";

const SAMPLES = ["dog", "boots", "chair"] as const;

/** Turned the right way up, at most 1440 pixels and a JPEG, whatever the phone or camera made. */
async function prepare(file: Blob): Promise<File> {
  const picture = await createImageBitmap(file).catch(() => {
    throw new Error(words.unreadable);
  });
  const scale = Math.min(1, 1440 / Math.max(picture.width, picture.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(picture.width * scale);
  canvas.height = Math.round(picture.height * scale);
  canvas.getContext("2d")!.drawImage(picture, 0, 0, canvas.width, canvas.height);
  const jpeg = await new Promise<Blob | null>((done) => canvas.toBlob(done, "image/jpeg", 0.9));
  return new File([jpeg!], "photo.jpg", { type: "image/jpeg" });
}

/**
 * Blade's homepage shows this with `recorded`: the three samples as this program did them before.
 * There nothing is asked of the program until somebody uploads a photo or wants to buy.
 */
export function App({ recorded }: { recorded?: Account }) {
  const [live, setLive] = useState(!recorded);
  const [sending, setSending] = useState<string | null>(null); // the photo on its way, as an address
  const [problem, setProblem] = useState<string | null>(null);
  const [chosen, setChosen] = useState<number | null>(null);
  const [buying, setBuying] = useState(false);

  const account = useQuery({
    ...query(api.photos.account),
    enabled: live,
    refetchInterval: (q) => (sending !== null || q.state.data?.photos.some((one) => !one.cutout) ? 700 : false),
  });
  const removeBackground = useMutation(mutation(api.photos.removeBackground));

  const shop = account.data ?? recorded;
  const photos = account.data?.photos ?? [];
  const samples = recorded?.photos ?? [];
  const photo = [...samples, ...photos].find((one) => one.id === chosen) ?? photos[0] ?? samples[0];
  const waiting = sending !== null || photos.some((one) => !one.cutout);

  async function connect(): Promise<boolean> {
    setProblem(null);
    if (live) return true;
    try {
      await api.photos.account(); // makes the visitor a guest, who may upload
      setLive(true);
      return true;
    } catch (error) {
      setProblem(error instanceof BladeError && error.status === 429 ? words.busy : words.off);
      return false;
    }
  }

  async function send(file: Blob) {
    const shown = URL.createObjectURL(file);
    setSending(shown);
    try {
      if (!(await connect())) return;
      setChosen(null);
      await removeBackground.mutateAsync({ photo: await prepare(file) });
    } catch (error) {
      // Without an answer the server may still have the photo, and account shows it when it is back.
      if (!(error instanceof TypeError)) setProblem(error instanceof Error ? error.message : words.failed);
    } finally {
      setSending(null);
      URL.revokeObjectURL(shown);
    }
  }

  const left = shop?.left ?? 0;
  const price = `$${(shop?.packCents ?? 0) / 100}`;
  const Title = recorded ? "p" : "h1";
  const accountError = account.error instanceof BladeError ? account.error : null;

  return (
    <div className="mx-auto flex max-w-4xl flex-col text-foreground">
      <header className="flex h-12 items-center gap-3 bg-background px-4">
        <Scissors className="h-4 w-4 shrink-0" strokeWidth={2} aria-hidden="true" />
        <Title className="text-sm font-semibold tracking-tight">Cutout</Title>
        {shop && (
          <>
            <span className="ml-auto text-sm tabular-nums text-muted-foreground">{words.left(left)}</span>
            <Button variant={left ? "outline" : "default"} size="sm" className="h-11 px-3 transition-transform active:scale-[0.98]" onClick={async () => setBuying(await connect())}>
              {words.buy(shop.packPhotos, price)}
            </Button>
          </>
        )}
      </header>

      <div className="photo">
        <Stage photo={photo} sending={sending} />
      </div>

      <div className="relative flex flex-col gap-2.5 bg-background px-2.5 py-1.5 sm:px-4 sm:py-1">
        {accountError?.status === 0 && <p role="status" className="text-sm text-muted-foreground">{words.away}</p>}
        <FormAlert message={problem ?? (accountError?.status ? accountError.message : null)} />

        <div className="flex items-center gap-1.5 sm:gap-2.5">
          <label
            className={`inline-flex h-11 shrink-0 cursor-pointer items-center gap-1.5 rounded-md bg-primary px-2.5 text-[13px] font-medium text-primary-foreground transition-opacity transition-transform hover:opacity-90 active:scale-[0.98] has-focus-visible:ring-2 has-focus-visible:ring-ring has-focus-visible:ring-offset-2 sm:gap-2 sm:px-4 sm:text-sm ${waiting || !left ? "pointer-events-none opacity-50" : ""}`}
          >
            <UploadIcon className="h-4 w-4 shrink-0" strokeWidth={2} aria-hidden="true" />
            {words.upload}
            <input
              type="file"
              accept="image/*"
              className="sr-only"
              disabled={waiting || !left}
              onChange={(e) => {
                const file = e.target.files?.[0];
                e.target.value = "";
                if (file) void send(file);
              }}
            />
          </label>
          <div className="flex shrink-0 items-center gap-1 sm:gap-2" role="group" aria-label={words.try}>
            {SAMPLES.map((name, i) => (
              <button
                key={name}
                type="button"
                aria-label={words[name]}
                aria-pressed={recorded && samples[i] === photo}
                disabled={sending !== null || (!recorded && (waiting || !left))}
                onClick={async () => {
                  if (recorded) setChosen(samples[i]!.id);
                  else void send(await (await fetch(`/samples/${name}.jpg`)).blob());
                }}
                className="h-11 w-11 shrink-0 cursor-pointer overflow-hidden rounded-sm border border-border transition-colors transition-transform hover:border-foreground active:scale-95 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-50 aria-pressed:border-foreground aria-pressed:ring-1 aria-pressed:ring-foreground sm:w-14"
              >
                <img src={samples[i]?.original.url ?? `/samples/${name}.jpg`} alt="" className="h-full w-full object-cover" />
              </button>
            ))}
          </div>
          {photo?.cutout && (
            <a
              href={photo.cutout.url}
              download="cutout.png"
              aria-label={words.download}
              className="ml-auto inline-flex h-11 min-w-11 items-center justify-center gap-2 rounded-md border border-input text-sm font-medium transition-colors transition-transform hover:bg-accent active:scale-[0.98] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring sm:px-4"
            >
              <Download className="h-4 w-4 shrink-0" strokeWidth={2} aria-hidden="true" />
              <span className="hidden sm:inline">{words.download}</span>
            </a>
          )}
        </div>

        {(photos.length > 1 || (recorded && photos[0] && photo !== photos[0])) && (
          <ul className={recorded ? "absolute bottom-full left-1/2 mb-3 flex -translate-x-1/2 gap-1.5" : "flex gap-2 overflow-x-auto border-t border-border pt-3"}>
            {photos.map((one) => (
              <li key={one.id}>
                <button
                  type="button"
                  aria-label={`${words.after} ${one.id}`}
                  aria-pressed={one === photo}
                  onClick={() => setChosen(one.id)}
                  className={`checker cursor-pointer overflow-hidden rounded-sm border border-border aria-pressed:border-foreground ${recorded ? "h-11 w-14" : "h-16 w-20"}`}
                >
                  <img src={(one.cutout ?? one.original).url} alt="" className="h-full w-full object-contain" />
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>

      <Dialog open={buying} onClose={() => setBuying(false)} title={words.buy(shop?.packPhotos ?? 0, price)}>
        {buying && account.data && (account.data.canBuy ? <Buy /> : <p role="status" className="text-sm">{words.noStripe}</p>)}
      </Dialog>
    </div>
  );
}

function Stage({ photo, sending }: { photo: Photo | undefined; sending: string | null }) {
  if (!sending && photo?.cutout) return <Compare key={photo.id} before={photo.original.url} after={photo.cutout.url} />;
  return (
    <div className="relative aspect-3/2 overflow-hidden rounded-md bg-muted sm:aspect-16/9">
      <img src={sending ?? photo?.original.url ?? "/samples/dog.jpg"} alt="" className="h-full w-full object-contain" />
      {(sending || photo) && (
        <p role="status" className="absolute bottom-3 left-3 flex items-center gap-2 rounded-sm bg-foreground px-3 py-2 text-sm text-background">
          <LoaderCircle className="h-4 w-4 animate-spin" aria-hidden="true" />
          {words.working}
        </p>
      )}
    </div>
  );
}

/** Guests make an account first, so that what they buy does not hang on a cookie. Their photos come along. */
function Buy() {
  const client = useQueryClient();
  const me = useQuery(query(auth.me));
  const user = me.data?.user ?? null;
  const [jobId, setJobId] = useState<number | null>(null);
  const job = useJob<string>(jobId);
  const [problem, setProblem] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!user) return;
    api.photos.buy().then(
      (answer: unknown) => (isJobRef(answer) ? setJobId(answer.job) : location.assign(String(answer))),
      (error: Error) => setProblem(error.message),
    );
  }, [user?.id]);

  useEffect(() => {
    if (job.state === "done" && job.result) location.assign(job.result);
  }, [job.state, job.result]);

  async function signUp(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = new FormData(e.currentTarget);
    const text = (name: string) => String(form.get(name));
    setProblem(null);
    setBusy(true);
    try {
      await auth.signup({ name: text("name"), email: text("email"), password: text("password") });
      await client.invalidateQueries({ queryKey: ["blade"] });
    } catch (error) {
      setProblem(error instanceof BladeError ? error.message : words.failed);
    } finally {
      setBusy(false);
    }
  }

  if (problem && user) return <FormAlert message={problem} />;
  if (job.state && ["unset", "stuck", "failed"].includes(job.state)) {
    return <p role="status" className="text-sm">{job.state === "unset" ? words.noStripe : words.failed}</p>;
  }
  if (me.isPending || user) return <LoaderCircle className="h-5 w-5 animate-spin" aria-label="…" />;
  return (
    <form onSubmit={signUp} className="space-y-4">
      <p className="text-sm">
        {words.signUp}
        <span className="block text-muted-foreground">{words.signUpWhy}</span>
      </p>
      <FormAlert message={problem} />
      <Field id="name" label={words.name}><Input id="name" name="name" autoComplete="name" required /></Field>
      <Field id="email" label={words.email}><Input id="email" name="email" type="email" autoComplete="email" required /></Field>
      <Field id="password" label={words.password}>
        <Input id="password" name="password" type="password" minLength={10} autoComplete="new-password" required />
      </Field>
      <Button type="submit" disabled={busy} className="h-11 w-full">{words.create}</Button>
    </form>
  );
}
