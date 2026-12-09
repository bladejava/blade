import { type QueryClient, useQuery } from "@tanstack/react-query";
import { createRootRouteWithContext, Link, Outlet, useMatches } from "@tanstack/react-router";
import { Monitor, Moon, Sun } from "lucide-react";
import { useEffect, useState } from "react";
import { auth } from "@/blade";
import { query } from "@/blade.react";
import { Button } from "@/components/ui/button";

export const Route = createRootRouteWithContext<{ queryClient: QueryClient }>()({
  component: Layout,
  notFoundComponent: () => (
    <div className="space-y-4 py-16">
      <h1 className="font-semibold text-2xl">Page not found</h1>
      <Button variant="outline" render={<Link to="/" />}>
        Back home
      </Button>
    </div>
  ),
});

function Layout() {
  const user = useQuery(query(auth.me)).data?.user;
  const title = useMatches({ select: (matches) => matches.at(-1)?.staticData.title });
  useEffect(() => {
    document.title = title ? `${title} · Workspace` : "Workspace";
  }, [title]);

  async function signOut() {
    await auth.logout();
    window.location.assign("/"); // a new page, so nothing of this user stays in memory
  }

  const link =
    "rounded-sm px-2 py-1 text-muted-foreground text-sm hover:text-foreground aria-[current=page]:text-foreground";
  return (
    <div className="isolate flex min-h-svh flex-col">
      <header className="border-b">
        <nav className="mx-auto flex h-14 max-w-4xl items-center gap-1 px-4">
          <Link to="/" className="me-auto truncate font-semibold text-sm">
            Workspace
          </Link>
          {user ? (
            <>
              <Link to="/app" className={link}>
                Items
              </Link>
              <Link to="/account" className={link}>
                Account
              </Link>
              <button type="button" className={link} onClick={signOut}>
                Sign out
              </button>
            </>
          ) : (
            <Link to="/login" className={link}>
              Sign in
            </Link>
          )}
          <ThemeButton />
        </nav>
      </header>
      <main className="mx-auto w-full max-w-4xl flex-1 px-4">
        <Outlet />
      </main>
    </div>
  );
}

const themes = { system: Monitor, light: Sun, dark: Moon };
type Theme = keyof typeof themes;

/** Steps through system, light and dark. The script in index.html applies the choice. */
function ThemeButton() {
  const [theme, setTheme] = useState<Theme>("system");
  useEffect(() => setTheme((localStorage.getItem("theme") as Theme | null) ?? "system"), []);
  const Icon = themes[theme];

  function next() {
    const names = Object.keys(themes) as Theme[];
    const chosen = names[(names.indexOf(theme) + 1) % names.length] as Theme;
    localStorage.setItem("theme", chosen);
    window.dispatchEvent(new Event("theme"));
    setTheme(chosen);
  }

  return (
    <Button variant="ghost" size="icon-sm" onClick={next} aria-label={`Theme: ${theme}`} title={`Theme: ${theme}`}>
      <Icon aria-hidden />
    </Button>
  );
}
