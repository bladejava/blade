import { useMutation, useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { Trash2 } from "lucide-react";
import { useState } from "react";
import { api, type Item } from "@/blade";
import { mutation, query } from "@/blade.react";
import { ActionForm, ErrorNote, TextField } from "@/components/form";
import { Failed, Loading } from "@/components/states";
import {
  AlertDialog,
  AlertDialogClose,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogPopup,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Empty, EmptyDescription, EmptyHeader, EmptyTitle } from "@/components/ui/empty";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";

export const Route = createFileRoute("/_signed-in/app")({ component: Items, staticData: { title: "Items" } });

function Items() {
  const items = useQuery(query(api.items.list));
  const add = useMutation(mutation(api.items.add));

  return (
    <div className="space-y-8 py-8">
      <h1 className="font-semibold text-xl">Items</h1>

      {/* A new key after each added item gives an empty form. */}
      <ActionForm
        key={add.data?.id}
        write={add}
        input={(values) => ({ title: values.title ?? "", note: values.note || null })}
        className="sm:flex-row sm:items-start sm:*:data-[slot=field]:flex-1"
      >
        <TextField name="title" label="Title" />
        <TextField name="note" label="Note (optional)" />
        <Button type="submit" loading={add.isPending} className="sm:mt-6">
          Add item
        </Button>
      </ActionForm>

      {items.isPending ? (
        <Loading />
      ) : items.isError ? (
        <Failed error={items.error} retry={() => items.refetch()} />
      ) : items.data.length === 0 ? (
        <Empty>
          <EmptyHeader>
            <EmptyTitle>No items yet</EmptyTitle>
            <EmptyDescription>Add the first one above.</EmptyDescription>
          </EmptyHeader>
        </Empty>
      ) : (
        <ItemTable items={items.data} />
      )}
    </div>
  );
}

function ItemTable({ items }: { items: Item[] }) {
  const remove = useMutation(mutation(api.items.remove));
  const [doomed, setDoomed] = useState<Item | null>(null);
  return (
    <>
      {remove.error && <ErrorNote error={remove.error} />}
      <Table className="table-fixed">
        <TableHeader>
          <TableRow>
            <TableHead>Title</TableHead>
            <TableHead>Note</TableHead>
            <TableHead className="hidden w-40 sm:table-cell">Added</TableHead>
            <TableHead className="w-12">
              <span className="sr-only">Delete</span>
            </TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {items.map((item) => (
            <TableRow key={item.id}>
              <TableCell className="whitespace-normal break-words font-medium">{item.title}</TableCell>
              <TableCell className="whitespace-normal break-words text-muted-foreground">{item.note}</TableCell>
              <TableCell className="hidden text-muted-foreground sm:table-cell">
                {new Date(item.createdAt).toLocaleDateString()}
              </TableCell>
              <TableCell>
                <Button
                  variant="ghost"
                  size="icon-sm"
                  aria-label={`Delete ${item.title}`}
                  onClick={() => setDoomed(item)}
                >
                  <Trash2 aria-hidden />
                </Button>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>

      <AlertDialog open={doomed !== null} onOpenChange={(open) => !open && setDoomed(null)}>
        <AlertDialogPopup>
          <AlertDialogHeader>
            <AlertDialogTitle>Delete this item?</AlertDialogTitle>
            <AlertDialogDescription>“{doomed?.title}” cannot be brought back.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogClose render={<Button variant="ghost" />}>Cancel</AlertDialogClose>
            <AlertDialogClose
              render={<Button variant="destructive" />}
              onClick={() => doomed && remove.mutate({ id: doomed.id })}
            >
              Delete
            </AlertDialogClose>
          </AlertDialogFooter>
        </AlertDialogPopup>
      </AlertDialog>
    </>
  );
}
