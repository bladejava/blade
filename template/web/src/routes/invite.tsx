import { createFileRoute, Link, Navigate, useNavigate } from "@tanstack/react-router";
import { AuthPage } from "@/components/auth-page";
import { TextField } from "@/components/form";
import { Button } from "@/components/ui/button";
import { Form } from "@/components/ui/form";

export const Route = createFileRoute("/invite")({
  validateSearch: (search: Record<string, unknown>): { code?: string } => {
    const raw = typeof search.code === "string" ? search.code : typeof search.invite === "string" ? search.invite : "";
    const code = raw.trim();
    return code ? { code } : {};
  },
  component: Invite,
  staticData: { title: "Accept invite" },
});

function Invite() {
  const { code } = Route.useSearch();
  const navigate = useNavigate();

  if (code) {
    return <Navigate to="/signup" search={{ invite: code }} replace />;
  }

  return (
    <AuthPage title="Join with an invite">
      {() => (
        <>
          <Form
            className="flex w-full flex-col gap-4"
            onFormSubmit={(values) => {
              const invite = String(values.code ?? "").trim();
              if (!invite) return;
              void navigate({ to: "/signup", search: { invite } });
            }}
          >
            <TextField
              name="code"
              label="Invite code"
              hint="Paste the one-time invite code from your administrator."
              autoComplete="off"
              autoFocus
              required
            />
            <Button type="submit">Continue to sign up</Button>
          </Form>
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
