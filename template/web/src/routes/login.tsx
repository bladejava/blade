import { useMutation } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useState } from "react";
import { auth } from "@/blade";
import { mutation } from "@/blade.react";
import { AuthPage } from "@/components/auth-page";
import { ActionForm, ErrorNote, TextField } from "@/components/form";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

export const Route = createFileRoute("/login")({
  validateSearch: (search: Record<string, unknown>): { magic?: string; invite?: string } => {
    const magic = typeof search.magic === "string" ? search.magic.trim() : "";
    const invite = typeof search.invite === "string" ? search.invite.trim() : "";
    return {
      ...(magic ? { magic } : {}),
      ...(invite ? { invite } : {}),
    };
  },
  component: Login,
  staticData: { title: "Sign in" },
});

function Login() {
  const { magic, invite } = Route.useSearch();
  const [mode, setMode] = useState<"password" | "email">("password");
  const [sentEmail, setSentEmail] = useState<string | null>(null);
  const login = useMutation(mutation(auth.login));
  const requestCode = useMutation({
    ...mutation(auth.requestEmailCode),
    onSuccess: (_data, vars) => setSentEmail(vars.email),
  });
  const verifyEmail = useMutation(mutation(auth.verifyEmailCode));
  const verify2fa = useMutation(mutation(auth.verify2fa));

  return (
    <AuthPage title="Sign in" invite={invite}>
      {(me) =>
        login.data?.requires2fa || verifyEmail.data?.requires2fa || me?.requires2fa ? (
          <ActionForm key="code" write={verify2fa} input={(values) => values.code ?? ""}>
            <TextField
              name="code"
              label="Verification code"
              hint="From your authenticator app, or a recovery code."
              autoComplete="one-time-code"
              autoFocus
              required
            />
            <Button type="submit" loading={verify2fa.isPending}>
              Verify
            </Button>
          </ActionForm>
        ) : magic ? (
          <div className="flex flex-col gap-4">
            <p className="text-muted-foreground text-sm">
              Click below to complete sign-in with your one-time email link.
            </p>
            {verifyEmail.error && <ErrorNote error={verifyEmail.error} />}
            <Button
              type="button"
              loading={verifyEmail.isPending}
              onClick={() => verifyEmail.mutate({ token: magic })}
            >
              Continue sign in
            </Button>
            <p className="text-muted-foreground text-sm">
              <Link to="/login" className="text-foreground underline underline-offset-4">
                Sign in another way
              </Link>
            </p>
          </div>
        ) : (
          <>
            <div className="grid grid-cols-2 gap-1 rounded-lg bg-muted p-1">
              <Button
                type="button"
                size="sm"
                variant={mode === "password" ? "default" : "ghost"}
                onClick={() => setMode("password")}
              >
                Password
              </Button>
              <Button
                type="button"
                size="sm"
                variant={mode === "email" ? "default" : "ghost"}
                onClick={() => setMode("email")}
              >
                Email code
              </Button>
            </div>

            {mode === "password" ? (
              <ActionForm
                key="password"
                write={login}
                input={(values) => ({ email: values.email ?? "", password: values.password ?? "" })}
              >
                <TextField name="email" label="Email" type="email" autoComplete="email" required />
                <TextField name="password" label="Password" type="password" autoComplete="current-password" required />
                <Button type="submit" loading={login.isPending}>
                  Sign in
                </Button>
              </ActionForm>
            ) : sentEmail ? (
              <div className="flex flex-col gap-4">
                <Alert variant="success">
                  <AlertDescription>
                    We sent a 6-digit code and sign-in link to <strong>{sentEmail}</strong>.
                  </AlertDescription>
                </Alert>
                <ActionForm
                  key="email-verify"
                  write={verifyEmail}
                  input={(values) => ({ email: sentEmail, code: values.code ?? "" })}
                >
                  <TextField
                    name="code"
                    label="6-digit code"
                    hint="Expires in 10 minutes."
                    inputMode="numeric"
                    maxLength={6}
                    autoComplete="one-time-code"
                    autoFocus
                    required
                  />
                  <Button type="submit" loading={verifyEmail.isPending}>
                    Verify and sign in
                  </Button>
                </ActionForm>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={() => {
                    setSentEmail(null);
                    requestCode.reset();
                    verifyEmail.reset();
                  }}
                >
                  Use a different email
                </Button>
              </div>
            ) : (
              <ActionForm
                key="email-request"
                write={requestCode}
                input={(values) => ({
                  email: (values.email ?? "").trim(),
                  ...(invite ? { invite } : {}),
                })}
              >
                <TextField name="email" label="Email" type="email" autoComplete="email" autoFocus required />
                <Button type="submit" loading={requestCode.isPending}>
                  Send 6-digit code
                </Button>
              </ActionForm>
            )}

            <p className="text-muted-foreground text-sm">
              New here?{" "}
              <Link to="/signup" className="text-foreground underline underline-offset-4">
                Create an account
              </Link>
            </p>
          </>
        )
      }
    </AuthPage>
  );
}
