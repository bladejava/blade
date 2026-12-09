import { useMutation } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { auth } from "@/blade";
import { mutation } from "@/blade.react";
import { AuthPage } from "@/components/auth-page";
import { ActionForm, TextField } from "@/components/form";
import { Button } from "@/components/ui/button";

export const Route = createFileRoute("/signup")({
  validateSearch: (search: Record<string, unknown>): { invite?: string } => {
    const invite = typeof search.invite === "string" ? search.invite.trim() : "";
    return invite ? { invite } : {};
  },
  component: Signup,
  staticData: { title: "Create account" },
});

function Signup() {
  const { invite } = Route.useSearch();
  const signup = useMutation(mutation(auth.signup));
  return (
    <AuthPage title="Create your account" invite={invite}>
      {() => (
        <>
          <ActionForm
            write={signup}
            input={(values) => {
              const code = (values.invite ?? invite ?? "").trim();
              return {
                name: values.name ?? "",
                email: values.email ?? "",
                password: values.password ?? "",
                ...(code ? { invite: code } : {}),
              };
            }}
          >
            <TextField name="name" label="Name" autoComplete="name" required />
            <TextField name="email" label="Email" type="email" autoComplete="email" required />
            <TextField
              name="password"
              label="Password"
              type="password"
              autoComplete="new-password"
              hint="At least 10 characters."
              required
            />
            {invite && <TextField name="invite" label="Invite code" defaultValue={invite} autoComplete="off" required />}
            <Button type="submit" loading={signup.isPending}>
              Create account
            </Button>
          </ActionForm>
          <p className="text-muted-foreground text-sm">
            Already have an account?{" "}
            <Link to="/login" className="text-foreground underline underline-offset-4">
              Sign in
            </Link>
          </p>
        </>
      )}
    </AuthPage>
  );
}
