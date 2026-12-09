# Dokploy

Put a project online with Dokploy on your own server.

## First-time setup in Dokploy

1. Push the project to GitHub.
2. In Dokploy, make a project and add a Postgres database, version 16 or newer.
3. **Turn on backups for it, and restore one.** See [backups](backups.md).
4. Add an application, choose the repository, and the build type `Dockerfile`.
5. Set its environment:

```sh
DATABASE_URL=postgres://user:password@host:5432/name
BLADE_URL=https://studio.example.com
BLADE_SECRET=32-characters-from-openssl-rand
```

Take `DATABASE_URL` from the internal connection of the database, and make the secret with `openssl rand -hex 16`.

6. Add the domain with port 9000 and HTTPS, then deploy.
7. Open the link in the log. It makes you the first admin.

## Deploy updates with git push

```sh
git push
```

## Limits

- For releases without a gap, set a health check on `/health` in the Swarm settings of the application. Then the old version stays when the new one does not start.
- Dokploy changes its pages now and then, so a button may have another name.

## Next steps

- [Docker](docker.md)
- [Backups and restore](backups.md)
