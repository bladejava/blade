# Limits

Every number in one place.

| What | Limit |
|---|---|
| JSON body | 1 MB, 64 levels |
| A number in JSON | 1,100 characters, exponents to ±1000. A `long` up to 2^53 |
| A webhook | 1 MB |
| `EVERYONE` writes and login | 60 a minute for each IP address |
| Passwords tried for one account | 60 an hour for each IP address |
| Sign-ups, and new guests | 10 an hour for each IP address |
| One file | 25 MB |
| Files of one user | 1 GB, or 50 MB while the address is not proven |
| All files | 10 GB, can be changed |
| Address of a file | Works for an hour |
| Steps of a job | 10,000, and 20 MB of results |
| Jobs of one user | 4 running (`BLADE_MAX_JOBS_PER_USER`), 100 open. Not for admins |
| `retry` and `once` on one server | 64 at a time (`BLADE_MAX_JOBS_CONCURRENT`) |
| Tries of a `retry` | Five: after 1, 5, 25 and 125 seconds |
| Finished jobs | `DONE` jobs and their steps are deleted after 30 days (`BLADE_JOB_RETENTION_DAYS`, `0` disables); `FAILED` and other states are never deleted. Remaining finished jobs forget arguments and results after 90 days (`BLADE_JOB_DAYS`) |
| News that nobody hears yet | 30 days |
| Sent mail | 7 days |
| Errors | 30 days, the count of each place stays |
| Model tokens | 2 million a day, a tenth for one user. Can be changed |
| Model calls in one `think` | 50 |
| A write that collides with others | Five tries, then 503 |
| Session | 30 days without use |
| Password | At least 10 characters |
| Guest without an open job | Deleted after 30 days away |
| Stopping | 10 seconds for open requests |
| A dead server | Noticed after 20 seconds |

## Next steps

- [File uploads](files.md)
- [Durable jobs](jobs.md)
- [Token limits](spending.md)
- [Environment variables](environment.md)
