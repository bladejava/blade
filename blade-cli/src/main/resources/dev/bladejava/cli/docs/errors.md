# Startup errors

What stops the program from starting, and the fix for each.

Each startup error names the file, the line, the fix and a docs page.

| Mistake | Fix | Page |
|---|---|---|
| SQL with a wrong table, column or number of arguments | Correct the SQL, or add a file in `db/` | [Database](database.md) |
| A column that does not fit the record | Change the type in the record | [Database](database.md) |
| SQL that is not a constant | Use `?`, or parts in braces | [Optional SQL](optional-sql.md) |
| An edited SQL file that was released | Undo the edit, add a new file | [Change tables](tables.md) |
| A change that takes away what the running version uses | Add now, remove in the next release | [Change tables](tables.md) |
| A method without a permission | Take a `User` and use it, or write `@Read(EVERYONE)` | [Who may call](who.md) |
| A `GUEST` method with a `Job` without a limit for all | `limit = "3/day, 500/day for all"` | [Who may call](who.md) |
| Two methods with the same name, two classes with the same name, or a name over 64 letters for a model | Rename one | [Read and write](read-write.md) |
| A type that is not supported | Use one from the list | [Types](types.md) |
| A class without a constructor without arguments | Create what it needs with `new` in a field | [What Blade is](what-is-blade.md) |
| A field that is not final, or holds something that changes | Move it into the database | [Read and write](read-write.md) |
| `System.getenv` | Write a `Settings` record | [Settings](settings.md) |
| `Settings.get` in a field or constructor, or a field with a `Secret` | Call it in the method | [Settings](settings.md) |
| The clock, random values, files, network, `Db` or a library in the body of a job | Put it in `save`, `retry` or `once`, or use `job.now()` | [Steps](steps.md) |
| Threads, files, network or a library in a write | Make it a job, or `@Pure` if it only computes | [Read and write](read-write.md) |
| A step that is not a reference to your own method | `job.save(this::add, id)` | [Steps](steps.md) |
| A tool name that does not exist | Correct the name in `think` | [Tools](tools.md) |
| Online: no `BLADE_SECRET` or `BLADE_URL` | Set it in your platform | [Docker](docker.md) |

## Next steps

- [Startup checks](startup-checks.md)
- [CLI](cli.md)
