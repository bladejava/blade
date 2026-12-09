# Startup checks

Blade checks your code before it starts. All mistakes come at once, each with file, line and fix.

## Run checks with blade check

```sh
./blade check
```

## Rules verified before startup

| Rule | Why |
|---|---|
| SQL fits the tables, its arguments and the record, and its text is a constant | No wrong column in production, no injection |
| A method says who may call it, or takes a `User` and uses it | Nobody forgets a permission |
| A job calls the clock, random values, files, the network and `Db` only in [steps](steps.md) | It must run the same way again after a restart |
| A write uses no threads, files, network or other library, except through `@Pure` | It may run twice |
| Fields are final and hold nothing that changes | There may be several servers |
| No `System.getenv`, and no `Settings.get` in a field or constructor | Settings change without a restart |
| A `GUEST` method with a `Job` has a limit `for all` | Strangers cannot spend your money without end |
| Two classes with such methods do not have the same name, and none is called `Blade` | `bookings.book` is the name of `book` in `Bookings` for the page, HTTP and models |
| An SQL file that was released is not edited | All databases stay the same |
| Classes with such methods have a constructor without arguments | Blade creates them |

## What still needs tests

- A `where` that lets one user see what belongs to another. The [tests](tests.md) catch that: each `USER` read is made again by a stranger.
- Whether the product does what you meant.

## Next steps

- [Startup errors](errors.md)
- [Testing](tests.md)
- [Security defaults](security.md)
