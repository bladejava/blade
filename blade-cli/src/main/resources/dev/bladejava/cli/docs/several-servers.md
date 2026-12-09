# Multiple servers

Start the same container twice or more with the same database. There is nothing to set up.

## How state is coordinated through Postgres

| Thing | With several servers |
|---|---|
| Sessions, limits, settings | In Postgres, the same on all |
| Jobs | Any server goes on with any job |
| [Schedules](schedules.md) | Run once, not once on each |
| [Table changes](tables.md) | Run once, under a lock |

## Automatic job takeover on failure

A server that has not reported for 20 seconds counts as dead, and others take its jobs.

When it is stopped normally (SIGTERM), it takes nothing new, finishes requests for up to 10 seconds and hands its jobs over at once.

## Limits

- All servers need the same `DATABASE_URL`, `BLADE_URL` and `BLADE_SECRET`.
- Keep nothing that changes in a field. Startup checks that.
- Postgres is still one. Its availability is the platform’s work.

## Next steps

- [Durable jobs](jobs.md)
- [Docker](docker.md)
- [Job versioning](changing-jobs.md)
