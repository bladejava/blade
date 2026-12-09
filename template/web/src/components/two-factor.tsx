import { useMutation } from "@tanstack/react-query";
import { renderSVG } from "uqr";
import { api } from "@/blade";
import { mutation } from "@/blade.react";
import { ActionForm, ErrorNote, TextField } from "@/components/form";
import { Button } from "@/components/ui/button";

export function TwoFactor({ enabled }: { enabled: boolean }) {
  const setup = useMutation(mutation(api.blade.setup2fa));
  const enable = useMutation(mutation(api.blade.enable2fa));
  const disable = useMutation(mutation(api.blade.disable2fa));

  // Shown once, right after it was turned on.
  if (enable.data) {
    return (
      <div className="space-y-3 text-sm">
        <p>Two-factor login is on. Keep these recovery codes: each works once when your phone is not at hand.</p>
        <ul className="grid grid-cols-2 gap-1 rounded-sm border p-3 font-mono">
          {enable.data.recoveryCodes.map((code) => (
            <li key={code}>{code}</li>
          ))}
        </ul>
        <Button
          variant="outline"
          onClick={() => {
            enable.reset();
            setup.reset();
          }}
        >
          I have saved them
        </Button>
      </div>
    );
  }

  if (enabled) {
    return (
      <ActionForm write={disable} input={(values) => ({ password: values.password ?? "", code: values.code ?? "" })}>
        <p className="text-sm">Two-factor login is on.</p>
        <TextField name="password" label="Password" type="password" autoComplete="current-password" />
        <TextField name="code" label="Verification code" autoComplete="one-time-code" required />
        <Button type="submit" variant="outline" loading={disable.isPending} className="self-start">
          Turn off
        </Button>
      </ActionForm>
    );
  }

  if (setup.data) {
    return (
      <ActionForm write={enable} input={(values) => ({ code: values.code ?? "" })}>
        <p className="text-sm">Scan this with an authenticator app, then enter the code it shows.</p>
        <img
          src={`data:image/svg+xml,${encodeURIComponent(renderSVG(setup.data.uri))}`}
          alt="QR code for the authenticator app"
          className="size-44 rounded-sm bg-white p-2"
        />
        <p className="text-muted-foreground text-xs">
          Or type the key: <code className="break-all font-mono text-foreground">{setup.data.secret}</code>
        </p>
        <TextField name="code" label="Verification code" inputMode="numeric" autoComplete="one-time-code" required />
        <Button type="submit" loading={enable.isPending} className="self-start">
          Turn on
        </Button>
      </ActionForm>
    );
  }

  return (
    <div className="space-y-3">
      {setup.error && <ErrorNote error={setup.error} />}
      <Button variant="outline" loading={setup.isPending} onClick={() => setup.mutate()}>
        Set up two-factor login
      </Button>
    </div>
  );
}
