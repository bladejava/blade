import { createFileRoute, redirect } from "@tanstack/react-router";
import { auth } from "@/blade";
import { query } from "@/blade.react";

// The one guard: every page under routes/_signed-in/ needs a signed-in user.
export const Route = createFileRoute("/_signed-in")({
  beforeLoad: async ({ context, location }) => {
    const { user } = await context.queryClient.fetchQuery({ ...query(auth.me), staleTime: 30_000 });
    if (!user) throw redirect({ to: "/login" });
    if (user.totpSetupRequired && location.pathname !== "/account") throw redirect({ to: "/account" });
  },
});
