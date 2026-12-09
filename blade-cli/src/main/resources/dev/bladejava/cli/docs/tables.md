# Schema migrations

Every change to the tables is a new SQL file in `db/`. Blade runs each once, in order.

## Add a numbered SQL migration

Save this as `src/main/resources/db/002-price.sql`. `./blade run` applies it at once:

```sql
alter table slot add column price numeric(10, 2) not null default 0;
```

## Edit locally and guard destructive SQL

- **You want to edit the file again.** You can until it is released. `./blade run` then says that the local database no longer fits, and `./blade db reset` makes a new one, fills it from `db/sample.sql` and keeps your settings.
- **You want to look inside:** `./blade db` opens `psql`.
- **You want to remove or rename a column.** Do it in two releases: first add the new one and stop using the old one, then remove the old one.

## SQL that destroys data

`drop table`, `drop column`, `truncate`, a new column type, and `delete` or `update` without a `where` on that table are refused when rows would be lost. So are `do` blocks and functions that change rows that were there. The whole file is undone, and the message says what would be lost. If you want it, start once with `BLADE_FORCE_DB` and the name of the file.

## Zero-downtime column removal

While a new version starts, the old one still runs. The new one checks the SQL of the old one against the new tables. If something no longer fits, it changes nothing and does not start, and the old one stays.

## Limits

- An edited file that was already released stops startup.
- A new column that is `not null` needs a default while a version runs, because that version could no longer insert. On a new or stopped database it needs none.
- Each file is one transaction, so it cannot hold `begin`, `commit` or `rollback`.
- There is no way down, only a next file. `sample.sql` never runs online.
- A starting server waits at most 10 seconds for a lock.
- `BLADE_FORCE_DB=002-price.sql` lets that one file through. The running version may then fail. Once it has run, the database keeps it, so it is never needed again for that file.

## Next steps

- [Database queries](database.md)
- [Multiple servers](several-servers.md)
