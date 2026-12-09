import { useEffect } from "react";
import { reportError } from "@/blade";
import { Alert, AlertAction, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";

export function Loading() {
  return (
    <div className="space-y-3 py-10" role="status" aria-label="Loading">
      <Skeleton className="h-7 w-40" />
      <Skeleton className="h-24 w-full" />
    </div>
  );
}

export function Failed({ error, retry }: { error: Error; retry: () => void }) {
  useEffect(() => reportError(error), [error]);
  return (
    <Alert variant="error" className="my-10">
      <AlertDescription>{error.message}</AlertDescription>
      <AlertAction>
        <Button variant="outline" size="sm" onClick={retry}>
          Try again
        </Button>
      </AlertAction>
    </Alert>
  );
}
