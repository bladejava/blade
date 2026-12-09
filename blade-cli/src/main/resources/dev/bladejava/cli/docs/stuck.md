# Stuck jobs and recovery

A stuck job waits for a person or for better code. Nothing is lost.

## Why it is stuck

| Cause | What to do |
|---|---|
| A `once` was cut off or threw an exception | Find out at the other service whether it happened, then say so on `/blade` |
| A `retry` failed five times | Fix the cause, then press `retry` |
| A bug in your code | Fix it and release. The job goes on |
| The code changed while the job was open | See [changing code](changing-jobs.md) |

## Resolve a stuck job on /blade

| Answer | Result |
|---|---|
| `happened` | The job goes on with the result you enter |
| `not happened` | The step is done now |
| `retry` | Try again |
| `stop` | End the job |

## Reproduce a stuck or failed job locally

Run `./blade replay <job-id>` (pass `--db <DATABASE_URL>` for a remote database, or `--out <file>` for a custom path). It reads `blade_job`, `blade_step`, and `blade_model_call` without modifying the database, prints a diagnostic summary, and generates a JUnit 5 test prefilled with the recorded inputs and `Model` turns. Run `./blade check` to reproduce the failure, fix the code, then keep or remove the test.

## Receive alerts via BLADE_ALERT_URL

Set `BLADE_ALERT_URL` on `/blade`. It gets a POST when a job is stuck or waits for a setting.

## Limits

- Only an admin can answer. Users can stop their own jobs, between two steps.
- “Not happened” is offered only after the old call must have ended.
- A job that waits for a [setting](settings.md) is not stuck. Its state is `unset`, and it goes on by itself.

## Next steps

- [Job steps (save, retry, once)](steps.md)
- [Job versioning](changing-jobs.md)
- [Logs, errors and OpenTelemetry](logs.md)
