# Backups and restore

Everything is in Postgres: data, files, jobs and settings. Back up that one database, and keep `BLADE_SECRET` somewhere else.

## Enable platform backups

Use the backups of your platform, once a day or more often. Blade makes none itself.

## Back up manually with pg_dump

```sh
pg_dump --format=custom --file=studio.dump "$DATABASE_URL"
```

## Restore one before you need it

Restore into an empty database and start the program with it:

```sh
createdb studio_test
pg_restore --no-owner --dbname=studio_test studio.dump
```

Sign in and look at `/blade`. Only then do you have a backup.

## Limits

- **A restored copy also has the open jobs.** With the real `BLADE_SECRET` it would go on with them: send mail, call services. For a test, use another secret; the keys then cannot be read.
- Without `BLADE_SECRET`, keys must be entered again, and two-factor login cannot check codes.
- Files in [S3](s3.md) are not part of it.

## Next steps

- [Docker](docker.md)
- [Runtime settings](settings.md)
- [Database queries](database.md)
