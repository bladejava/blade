import { useMutation, useSuspenseQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { api, auth } from "@/blade";
import { mutation, query } from "@/blade.react";
import { ActionForm, TextField } from "@/components/form";
import { TwoFactor } from "@/components/two-factor";
import {
  AlertDialog,
  AlertDialogClose,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogPopup,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";

export const Route = createFileRoute("/_signed-in/account")({ component: Account, staticData: { title: "Account" } });

function Account() {
  const user = useSuspenseQuery(query(auth.me)).data.user;
  const rename = useMutation(mutation(api.blade.changeName));
  const password = useMutation(mutation(api.blade.changePassword));
  if (!user) return null; // signed out meanwhile; the next navigation goes to the login page

  return (
    <div className="divide-y py-4">
      <Section title="Name" detail={user.email}>
        <ActionForm write={rename} input={(values) => ({ name: values.name ?? "" })}>
          <TextField name="name" label="Name" autoComplete="name" defaultValue={user.name} required />
          <Button type="submit" loading={rename.isPending} className="self-start">
            Save name
          </Button>
          {rename.isSuccess && <p className="text-muted-foreground text-sm">Saved.</p>}
        </ActionForm>
      </Section>

      <Section title="Password" detail="Changing it signs out your other sessions.">
        <ActionForm
          key={password.submittedAt && password.isSuccess ? password.submittedAt : 0}
          write={password}
          input={(values) => ({ currentPassword: values.currentPassword ?? "", newPassword: values.newPassword ?? "" })}
        >
          <TextField name="currentPassword" label="Current password" type="password" autoComplete="current-password" />
          <TextField name="newPassword" label="New password" type="password" autoComplete="new-password" required />
          <Button type="submit" loading={password.isPending} className="self-start">
            Change password
          </Button>
          {password.isSuccess && <p className="text-muted-foreground text-sm">Password changed.</p>}
        </ActionForm>
      </Section>

      <Section title="Two-factor login" detail="A code from your phone besides the password.">
        <TwoFactor enabled={user.totpEnabled} />
      </Section>

      <Section title="Delete account" detail="Removes your account and everything that is yours.">
        <DeleteAccount />
      </Section>
    </div>
  );
}

function Section({ title, detail, children }: { title: string; detail: string; children: ReactNode }) {
  return (
    <section className="grid gap-4 py-8 sm:grid-cols-[14rem_minmax(0,24rem)]">
      <div className="space-y-1">
        <h2 className="font-medium text-sm">{title}</h2>
        <p className="break-words text-muted-foreground text-sm">{detail}</p>
      </div>
      <div className="min-w-0">{children}</div>
    </section>
  );
}

function DeleteAccount() {
  // Not mutation(): nothing is left to load again, and a new page forgets the user.
  const remove = useMutation({
    mutationFn: (password: string) => api.blade.deleteAccount({ password }),
    onSuccess: () => window.location.assign("/"),
  });
  return (
    <AlertDialog onOpenChange={() => remove.reset()}>
      <AlertDialogTrigger render={<Button variant="destructive-outline" />}>Delete account</AlertDialogTrigger>
      <AlertDialogPopup>
        <AlertDialogHeader>
          <AlertDialogTitle>Delete your account?</AlertDialogTitle>
          <AlertDialogDescription>This cannot be undone. Enter your password to go on.</AlertDialogDescription>
        </AlertDialogHeader>
        <ActionForm write={remove} input={(values) => values.password ?? ""} className="gap-0">
          <div className="px-6 pb-4">
            <TextField name="password" label="Password" type="password" autoComplete="current-password" />
          </div>
          <AlertDialogFooter>
            <AlertDialogClose render={<Button variant="ghost" />}>Cancel</AlertDialogClose>
            <Button type="submit" variant="destructive" loading={remove.isPending}>
              Delete for good
            </Button>
          </AlertDialogFooter>
        </ActionForm>
      </AlertDialogPopup>
    </AlertDialog>
  );
}
