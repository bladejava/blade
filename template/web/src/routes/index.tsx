import { createFileRoute, Link } from "@tanstack/react-router";
import { Button } from "@/components/ui/button";

export const Route = createFileRoute("/")({ component: Home });

function Home() {
  return (
    <div className="space-y-4 py-16">
      <h1 className="text-balance font-semibold text-3xl">Workspace</h1>
      <p className="text-muted-foreground">Say here what your product does.</p>
      <Button render={<Link to="/app" />}>Get started</Button>
    </div>
  );
}
