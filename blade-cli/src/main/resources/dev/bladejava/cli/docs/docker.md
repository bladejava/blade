# Docker

The project has a `Dockerfile`. Any place that runs containers builds it after `git push`.

## Required environment variables

| Variable | What |
|---|---|
| `DATABASE_URL` | `postgres://user:password@host/name`, Postgres 16 or newer |
| `BLADE_URL` | The public address, such as `https://studio.example.com` |
| `BLADE_SECRET` | 32 characters that encrypt your keys. Make them once: `openssl rand -hex 16` |

Everything else is on [`/blade`](settings.md). The program listens on port 9000, or on `PORT`. `/health` answers 200 when the database does.

## Run with Docker Compose

```sh
export BLADE_URL=https://studio.example.com
export BLADE_SECRET=$(openssl rand -hex 16)
echo "$BLADE_SECRET"
docker compose up -d
docker compose logs
```

Keep the secret that the third line shows. The log has a link that makes you the first admin. It works once.

## What the image contains

The program, its page and a Java 27 runtime, about 70 MB. No Node and no installed Java.

## Limits

- Blade expects HTTPS in front of it. Your platform does that, or a proxy such as Caddy.
- With more than one proxy in front, set `BLADE_PROXIES` to their number, or all visitors look like one IP address.
- Keep the same `BLADE_SECRET` for every release. With another one your keys cannot be read.

## Next steps

- [Dokploy](dokploy.md)
- [Backups and restore](backups.md)
- [Environment variables](environment.md)
