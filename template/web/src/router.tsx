import { QueryCache, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createRouter, type RouterHistory, RouterProvider } from "@tanstack/react-router";
import { BladeError } from "./blade";
import { Failed, Loading } from "./components/states";
import { routeTree } from "./routeTree.gen";

export function createAppRouter(history?: RouterHistory) {
  const queryClient = new QueryClient({
    // A read that finds the session ended leads to the login page.
    queryCache: new QueryCache({
      onError: (error) => {
        if (error instanceof BladeError && error.status === 401) window.location.assign("/login");
      },
    }),
  });
  return createRouter({
    routeTree,
    history,
    context: { queryClient },
    scrollRestoration: true,
    defaultPendingComponent: Loading,
    defaultErrorComponent: ({ error, reset }) => <Failed error={error as Error} retry={reset} />,
  });
}

export function App({ router }: { router: ReturnType<typeof createAppRouter> }) {
  return (
    <QueryClientProvider client={router.options.context.queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  );
}

declare module "@tanstack/react-router" {
  interface Register {
    router: ReturnType<typeof createAppRouter>;
  }
  interface StaticDataRouteOption {
    title?: string;
  }
}
