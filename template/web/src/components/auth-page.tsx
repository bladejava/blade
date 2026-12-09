import { useQuery } from "@tanstack/react-query";
import { Navigate } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { auth, type Me } from "@/blade";
import { query } from "@/blade.react";
import { Button } from "@/components/ui/button";

/** The frame of login and signup: leaves when signed in, and offers the other ways to sign in. */
export function AuthPage({
  title,
  invite,
  children,
}: {
  title: string;
  invite?: string;
  children: (me: Me | undefined) => ReactNode;
}) {
  const me = useQuery(query(auth.me)).data;
  const methods = useQuery(query(auth.logins)).data?.filter((method) => method.hasPage) ?? [];
  if (me?.user) return <Navigate to="/app" replace />;
  return (
    <div className="mx-auto flex max-w-sm flex-col gap-6 py-12">
      <h1 className="font-semibold text-xl">{title}</h1>
      {children(me)}
      {methods.map((method) => (
        <Button key={method.name} variant="outline" render={<a href={auth.loginUrl(method.name, invite)} />}>
          Continue with {method.label}
        </Button>
      ))}
    </div>
  );
}
