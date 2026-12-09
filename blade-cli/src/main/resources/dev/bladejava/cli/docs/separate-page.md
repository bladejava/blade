# Separate frontend

Keep the page in its own project: Next.js, a phone app, a mini program or a page that exists already.

## Create an API-only project and client

```sh
blade new studio --api
cd studio
./blade client ../site/src/blade.ts
```

The project has no `web/`. The last line writes the typed functions into the other project; with `--react` also the hooks. Run it again when a method changes.

## Proxy /api/* from Next.js

Pass `/api/*` on to Blade in `next.config.ts`. The browser then sees one address, so login works and there is nothing to set for other origins:

```ts
export default {
  rewrites: async () => [{ source: "/api/:path*", destination: "http://localhost:9000/api/:path*" }],
};
```

Online, put the address of your Blade program there.

## Or allow cross-origin requests directly (CORS)

If a browser page calls Blade directly on another origin without a proxy, set `BLADE_CORS_ORIGINS` (comma-separated, such as `https://app.example.com`) or configure **CORS origins** on `/blade`. Blade then answers `OPTIONS` preflight requests and emits `Access-Control-Allow-Origin`, `Access-Control-Allow-Headers` (`Authorization`, `Content-Type`, `Idempotency-Key`, `X-Filename`) and `Access-Control-Allow-Methods`. When unset, Blade stays strictly same-origin.

## Authenticate native apps with Bearer tokens

Not a browser, so no cookie: login also answers with the session as a token. Send it as `Authorization: Bearer`. For languages other than TypeScript, make the client from `/openapi.json`.

## Coordinate backend and frontend releases

Add first, remove in the next release. `./blade check` names what a change takes away from the last release.

## Limits

- Two projects mean two releases. For a new product, keep the page [inside](project.md).
- `/openapi.json` is for admins, and open on your own computer.

## Next steps

- [Generated TypeScript client](blade-ts.md)
- [HTTP API](http-api.md)
- [Prerendered pages](prerender.md)
