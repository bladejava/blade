import type { UseMutationResult } from "@tanstack/react-query";
import { type ComponentProps, type ReactNode, useMemo } from "react";
import { BladeError } from "@/blade";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Form } from "@/components/ui/form";
import { Input, type InputProps } from "@/components/ui/input";
import { cn } from "@/lib/utils";

/**
 * A form that calls one write. What the server says is wrong with an argument appears at the field with that name;
 * everything else appears above the fields.
 */
export function ActionForm<V, R>({
  write,
  input,
  className,
  children,
  ...props
}: {
  write: UseMutationResult<R, Error, V>;
  /** The arguments of the write, from the fields by name. */
  input: (values: Record<string, string>) => V;
  children: ReactNode;
} & Omit<ComponentProps<typeof Form>, "errors" | "onFormSubmit" | "children">) {
  const { error } = write;
  const field = error instanceof BladeError ? error.field : undefined;
  const errors = useMemo(() => (error && field ? { [field]: error.message } : {}), [error, field]);
  return (
    <Form
      errors={errors}
      onFormSubmit={(values) => write.mutate(input(values as Record<string, string>))}
      className={cn("flex w-full flex-col gap-4", className)}
      {...props}
    >
      {error && !field && <ErrorNote error={error} />}
      {children}
    </Form>
  );
}

export function ErrorNote({ error }: { error: Error }) {
  return (
    <Alert variant="error">
      <AlertDescription>{error.message}</AlertDescription>
    </Alert>
  );
}

export function TextField({
  name,
  label,
  hint,
  ...input
}: InputProps & { name: string; label: string; hint?: string }) {
  return (
    <Field name={name}>
      <FieldLabel>{label}</FieldLabel>
      <Input {...input} />
      <FieldError />
      {hint && <FieldDescription>{hint}</FieldDescription>}
    </Field>
  );
}
