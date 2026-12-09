import { useMutation } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { auth } from "@/blade";
import { mutation } from "@/blade.react";
import { AuthPage } from "@/components/auth-page";
import { ActionForm, TextField } from "@/components/form";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

export const Route = createFileRoute("/reset")({
  validateSearch: (search: Record<string, unknown>): { token?: string } => {
    const token = typeof search.token === "string" ? search.token.trim() : "";
    return token ? { token } : {};
  },
  component: ResetPassword,
  staticData: { title: "Reset password" },
});

function ResetPassword() {
  const { token } = Route.useSearch();
  const reset = useMutation(mutation(auth.resetPassword));

  return (
    <AuthPage title="Reset your password">
      {() =>
        reset.isSuccess ? (
          <>
            <Alert variant="success">
              <AlertDescription>Password updated. Sign in with your new password.</AlertDescription>
            </Alert>
            <Button render={<Link to="/login" />}>Sign in</Button>
          </>
        ) : (
          <>
            <ActionForm
              write={reset}
              input={(values) => ({
                token: token ?? values.token ?? "",
                newPassword: values.newPassword ?? "",
              })}
            >
              {!token && <TextField name="token" label="Reset code" autoComplete="off" autoFocus required />}
              <TextField
                name="newPassword"
                label="New password"
                type="password"
                autoComplete="new-password"
                hint="At least 10 characters."
                autoFocus={Boolean(token)}
                required
              />
              <Button type="submit" loading={reset.isPending}>
                Set new password
              </Button>
            </ActionForm>
            <p className="text-muted-foreground text-sm">
              Remembered your password?{" "}
              <Link to="/login" className="text-foreground underline underline-offset-4">
                Sign in
              </Link>
            </p>
          </>
        )
      }
    </AuthPage>
  );
}
