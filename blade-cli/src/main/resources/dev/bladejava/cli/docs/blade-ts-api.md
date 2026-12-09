# blade.ts API

What the generated files give a page, and how Java types look in TypeScript calls.

`blade.ts`, without dependencies. `createClient({ baseUrl, token, fetch })` gives the same for another address; `api`, `auth`, `jobs` and `files` are those of the page's own.

| Name | What |
|---|---|
| `api.tasks.add({ arg })` | Calls the Java method `add` of the class `Tasks`. `Job`, `User` and `Request` are not passed |
| `auth.me`, `logins`, `signup`, `login`, `requestEmailCode`, `verifyEmailCode`, `loginWith`, `loginUrl`, `verify2fa`, `resetPassword`, `logout` | Signing in (password, 6-digit email OTP / Magic Link, OIDC/OAuth, 2FA, password reset). With `requires2fa` in the answer, `verify2fa(code)` comes next |
| `api.blade.changeName`, `changePassword`, `deleteAccount`, `setup2fa`, `enable2fa`, `disable2fa`, `tokens`, `createToken`, `deleteToken` | The account page. Done in person: with the session of a login, not a token a user made |
| `jobs.list`, `get`, `questions`, `answer`, `say`, `watch` | [Jobs](progress.md) |
| `files.upload(blob)`, `files.presign({ name, type, size })` | Uploads a file (<= 25 MB) or requests a SigV4 presigned PUT URL (up to 5 GB when S3/R2 is configured) |
| `BladeError` | What a call throws: `status`, `code`, `message`, `field` |

`blade.react.ts`, for React with TanStack Query:

| Name | What |
|---|---|
| `query(api.tasks.list)`, `query(api.tasks.list, { arg })` | `queryOptions` for `useQuery` |
| `mutation(api.tasks.add)` | `mutationOptions` for `useMutation`. After success every Blade query loads again; for less, give `useMutation` your own `mutationFn` |
| `usePages(api.tasks.list, { arg })` | `useInfiniteQuery` over a `Page` or `Slice`: `items` holds all rows loaded so far, `fetchNextPage()` loads more, `hasNextPage` says whether there are more |
| `useJob(id)` | `state`, `steps`, `shown`, `result`, `error`, `question`, `say(text)` |

## Java to TypeScript type mapping

| Java | In the page |
|---|---|
| `BigDecimal` | Text |
| `Instant`, `LocalDate`, `UUID`, enum | Text |
| `Upload` as an argument | A browser `File` |
| `Optional<T>` | May be left out |

## What it does by itself

- Sends an `Idempotency-Key` with each write, so a repeated click or a lost connection does not do it twice.
- Reports errors in the page to the server.
- Loads a page that is older than the server anew at the next click.

## Next steps

- [Generated TypeScript client](blade-ts.md)
- [HTTP API](http-api.md)
- [Live job progress](progress.md)
