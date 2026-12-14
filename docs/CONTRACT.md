# Blade 3 contract

The single source for API, names, behaviour and public claims. Code, tests, docs and the website follow this file. Change it first, then change them. The code has not caught up yet; **Order of work** says what is done.

## Position

- EN: **Say what you want to build. An hour later it is online.**
- ZH: **说出你要做什么，一小时后它已经上线。**
- Your Claude Code, Codex or Gemini writes it. Blade makes sure that what it writes is right, tidy and can be shipped: database, login, API, page, long jobs and deployment are there from the first minute.
- Full name on first mention: "Blade for Java" (Laravel also has a Blade).
- For people who build products with agents. Many have never written Java.
- Deciding order when two designs compete: an agent writes it correctly at the first try; a mistake stops at startup and not in production; fewer things to choose; the smallest core.
- **Less is more.** Every word in an example must earn its place: no registration, no main method, no names for things that have one already.
- Not planned: dependency injection, an ORM, templates, a cloud or a server installer of our own, a second database, programs in a single file.

### What "an hour" means

A fresh machine, and an agent that has never seen Blade. The person has a GitHub account, a place that runs containers (one run with Dokploy, one with Railway, one of their choice), a domain and the keys of the services the product uses, says what they want and clicks to allow things. The clock starts at installing Blade and stops when a stranger has signed up at a public HTTPS address and used the main path, and a backup of the database has been restored once. Claude Code, Codex and Gemini each build all three:

1. **studio**: guests ask for a slot, the owner says yes, the guest pays.
2. **desk**: a small SaaS where customers share projects, files and comments.
3. **helper**: an agent that answers from documents, streams its answer, and asks before it does something risky.

Then processes are killed at random: nothing is lost and nothing happens twice. **Until all nine pass, "an hour" is not said in public.**

## A whole server

`blade new studio` gives a project that already runs, with sign-up, a page and one table. This is `studio` when it is finished, without its imports; `Stripe` is a class of its own with one method that calls Stripe and one that checks a signature.

```java
package studio;

class Bookings {
    enum Status { ASKED, DECLINED, TO_PAY, PAID, EXPIRED, REFUND }
    record Slot(long id, Instant startsAt, BigDecimal price) {}
    record Booking(long id, Instant startsAt, BigDecimal price, Status status, Optional<String> payUrl) {}

    final Stripe stripe = new Stripe();

    @Read(EVERYONE) List<Slot> slots() {
        return Db.list(Slot.class, """
            select id, starts_at, price from slot
            where starts_at > now() and not exists (
                select from booking where slot = slot.id and status in ('ASKED', 'TO_PAY', 'PAID'))
            order by starts_at""");
    }

    @Read List<Booking> bookings(User me) {
        return Db.list(Booking.class, """
            select b.id, s.starts_at, s.price, b.status, b.pay_url
            from booking b join slot s on s.id = b.slot
            where b.guest = ? order by b.id desc""", me.id());
    }

    @Write(about = "Ask for a slot. The studio says yes or no, then the guest has a day to pay.")
    Status book(Job job, User me, long slot) {
        var booking = job.save(this::hold, me.id(), slot);
        if (!job.ask("%s asks for %s. Accept?".formatted(me.name(), booking.startsAt())))
            return job.save(this::decline, booking.id());
        var url = job.retry(stripe::checkout, booking, job.key());
        return job.save(this::toPay, booking.id(), url);
    }

    @Write(EVERYONE) void paid(Request request) {
        var booking = stripe.paidBooking(request); // a Problem if the signature is wrong
        Db.run("""
            update booking set status = case status when 'TO_PAY' then 'PAID' else 'REFUND' end
            where id = ? and status in ('TO_PAY', 'EXPIRED')""", booking);
    }

    @Write(at = "*/10 * * * *") void expire() { // after Stripe's page has closed
        Db.run("update booking set status = 'EXPIRED' where status = 'TO_PAY' and to_pay_at < now() - interval '1 day'");
    }

    // hold: Problem.conflict(...).code("slot_taken") if the slot is taken, "too_many_held" if this guest already holds three. decline and toPay: one update each, only from the status before.
}
```

That is the whole server. There is no main method and nothing to register: Blade finds the classes of the project that have actions, and creates each with its constructor without arguments.

```tsx
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "./blade"; // generated from the Java methods
import { mutation, query } from "./blade.react";

export function Slots() {
  const slots = useQuery(query(api.bookings.slots));
  const book = useMutation(mutation(api.bookings.book));
  return slots.data?.map(slot =>
    <button key={slot.id} onClick={() => book.mutate({ slot: slot.id })}>{slot.startsAt}</button>);
}
```

## The project

```
studio/
  AGENTS.md  CLAUDE.md                  the one page an agent needs; CLAUDE.md points to it
  blade  blade.cmd                      every command starts here; brings what is missing
  pom.xml                               under 20 lines; libraries go here
  src/main/java/studio/                 one class for each part of the business
  src/main/resources/db/001-start.sql   changes to the tables, oldest first; sample.sql: data to try it with
  src/test/java/studio/                 tests, and evals for what a model does
  web/                                  React, Vite, TypeScript, Tailwind, coss ui, TanStack Router and Query,
                                        one Playwright test; web/src/blade.ts and blade.react.ts are generated
  Dockerfile  compose.yaml              the program and Postgres, for any platform
  .github/                              blade check for each pull request, and updates of libraries
  .mcp.json  .codex/  .gemini/          your agent is connected when it opens the directory
  .env                                  optional: settings fixed on your own computer, never in git
```

One way to do each thing. There is no other layout, no configuration file and no choice of database to make.

### Two ways to have a page

The contract between page and server is always generated from the Java methods. What differs is where the page lives.

| | Together, the default | Apart |
|---|---|---|
| Command | `blade new studio` | `blade new studio --api`: the same without `web/` |
| For | A new product | A page that exists, Next.js, a phone app, a mini program, another backend |
| Page | Inside the program: one address, one container, no Node online | Its own project and its own release |
| Contract | `web/src/blade.ts`, written by `blade run` | `blade client ../site/src/blade.ts` for TypeScript; `/openapi.json` for everything else |
| Login | Cookie | A browser: the page's server passes `/api/*` on to Blade, which is everything a page needs (one line in Next.js and Vite), so it is still one address and there is nothing to set for other origins. Not a browser: login also answers with the session as a token |
| Both change at once | The page that no longer fits does not compile | Add first, remove in the next release; `blade check` names what a change takes away from the last release |

Addresses have no `.html`. An address that is no file is answered by the page, so links work after a reload. The pages listed in `web/prerender.txt`, such as `/` and `/pricing`, are HTML from the start, for search engines and link previews. A product whose many public pages come from the database and must be found by search engines is better with Next.js, apart.

## Architecture

People say what they want, look at the evidence and click to allow. Agents write methods. Blade turns the methods into a product and stops the ones that are written wrong. Since people do not read the code, Blade's job is not features but guarantees: what is wrong does not start, what is right is a whole product, and what breaks online says where.

1. **One model, and everything else is a view of it.** At startup the actions, types, SQL, settings and jobs are read into one `Program`. HTTP, `blade.ts`, OpenAPI, MCP, the forms on the Blade page and the startup checks all come from it; nothing keeps a second copy. `blade build` stores it with the release, and `blade check` compares the next one with it: a renamed action, a dropped column or a changed job step is named before it ships.
2. **One door.** A page, an agent, a model, the clock, a webhook and a test all call through the same place: who it is, whether they may, the limit, the input, the transaction or the job, the record. Each rule is written once and tested once.
3. **Blade is written with Blade.** Sign-in, account, settings, users, jobs and files are ordinary actions in the group `blade`, through the same door, and `/blade` is an ordinary page that uses only the generated client. So replacing a page needs no special mechanism: you get the same API we use. What we cannot write that way is a public capability that is missing, and we meet it first. A built-in action may use internal services such as the session; the proof is that it goes through the door and the client.
4. **A part is the unit of growth.** A part is actions, `db/`, `Settings` and an `.md` for agents. Your program is one, Blade's own is one, and later a jar somebody publishes is one: one line in `pom.xml` brings its API, tables, settings form and docs, and `./blade docs` finds it.

**Libraries or our own code.** A protocol that belongs to someone else, changes, and is a security incident when wrong comes from a mature library: OIDC, OAuth, SMTP, MCP, model APIs, JSON. What nobody does for us we write: the program model, the startup checks, durable jobs, the door, the generated client. Each library must keep the first request of an empty container within 200 ms, or this file says why it stays out.

**Packages.** One jar. Public types are in `dev.bladejava`; the rest is internal, and depends only downward:

| Package | Holds | May use |
|---|---|---|
| `dev.bladejava` | The types a program touches | One internal interface for each call into the engine |
| `.parts` | Sign-in, account, settings, admin, files and mail: actions and page resources | Public types, `.run`, `.data` |
| `.web` | HTTP, MCP, OpenAPI, client generation, static files | `.run`, `.model` |
| `.run` | The door, transactions, jobs | `.data`, `.model` |
| `.data` | Connections, SQL, migrations | `.model` |
| `.model` | The program model, types, startup checks | Annotations and values of the public types |

A cycle between packages fails `mvn verify`. No extension port opens before its second implementation exists, and there is no `eject`: the page source is already in `web/`.

**Fixed at the first release**, because changing them later breaks other people's programs: action ids `group.method` and their addresses; the error shape; the paging shape; a part's table prefix and migration numbers; the job record; the names of the built-in actions, which are public API from then on.

**After the first release:** loading parts from other jars; taking a failed job from production into a local test that is red, and replaying the recorded job to prove the fix. The first release only keeps the job record and the stored model complete enough for that.

## Public API

| Type | Members |
|---|---|
| `@Read`, `@Write` | `value`: who may call it, see **Who may call**. `about`: for people and AI, when the name does not say enough. `limit`: `"3/day"` for each user and each IP address, `"3/day, 500/day for all"` with a lid on the whole (works on both `@Read` and `@Write`). A `GUEST` action with a `Job` must have one with a lid, or startup stops. `@Write` also has `at`: a cron line in UTC. `role`: `"finance"`, see 3. `path`: its own address, see 5. |
| `@Prefix` | On a class: where its actions are instead of `/api/{class}`, see 5. |
| `@Pure` | On a method of the program that calls a library which only computes, such as checking a signature with an SDK or reading a cron line. Blade then does not look inside. |
| `Who` | `USER` (the default), `ANY_USER`, `GUEST`, `ADMIN`, `EVERYONE` |
| `Blade` | `run(Object... instead)` for tests, where an object given replaces the one Blade would create, such as bookings with a false Stripe, a `Settings` record, or a `Model`. It signs in a user, answers a question and moves the clock. `as(user).call(Bookings::book, slot)` runs an action through Blade as that user, with `Job` and `User` filled in, and answers its result, or the job when it waits. `port()`, `close()`. `java -cp ... dev.bladejava.Blade` runs the program, also from an IDE. |
| `Model` | For tests: `Model.of(turns...)` answers every `think` in turn instead of a real model; a turn is `Model.says(text)` or `Model.calls(action, args...)`. A `think` with no turn left fails the test. Evals use the real model, see 16. |
| `Db` | static: `list(Type, sql, args...)`, `one(Type, sql, args...)`, `run(sql, args...)`, `page(Type, paging, sql, args...)`, `after(Type, paging, sql, args...)`, `now()`: the time of this transaction, the same as `now()` in its SQL |
| `Paging` | A parameter of an action that returns a `Page` or a `Slice`: what the caller asked for, see 6. `Paging.page(page, size)` and `Paging.after(next, size)` make one for a test. |
| `Page`, `Slice` | `Page<T>(items, total, page, size)`, the result of `Db.page`; `Slice<T>(items, next)`, the result of `Db.after`, where `next` is empty after the last row. |
| `Job` | **Long work** below, and static `show(text)` |
| `User` | `id()`, `name()`, `email()`, `admin()`, `has(role)`. A guest has an empty name and email. |
| `Login` | Another way to sign in, such as GitHub, WeChat or a code by SMS. See 4. |
| `OnSignUp` | `void onSignUp(User user)`: discovered automatically and run inside the same write transaction whenever a new user signs up (email/password or first-time external `Login`). Transaction rules apply (`Db`, `Settings.get`, `Mail.send` allowed; network and threads forbidden). |
| `Upload` | `name()`, `type()`, `size()`, `bytes()`, `publicly()`, `isPublic()`, `delete()`; `Upload.of(name, type, bytes)` |
| `Request` | `body()`, `header(name)`, `query(name)`, `ip()`, `hmac(secret, text)`: a parameter of any action (a `@Write(EVERYONE)` whose only parameter is `Request` is a webhook). `Request.of(body, name, value, ...)` makes one for a test, with headers as names and values. |
| `Response` | `of(type, text or bytes)`, `redirect(url)`, each with `status(code)` and `header(name, value)`: for what is not JSON |
| `Settings` | A record that `implements Settings` is a form on the Blade page; static `get(Type)` reads it. See 21. |
| `Secret` | `new Secret(text)`, `value()`. Prints as `***`, is stored encrypted, and cannot be an argument or a result of an action or a step. |
| `Mail` | static `send(to, subject, text, args...)` |
| `Problem` | `new Problem(message)` or `Problem.at(field, message)` for bad input (400), `Problem.notFound`, `Problem.forbidden`, `Problem.conflict` (404, 403, 409); `.code("slot_taken")` gives it a code of its own. The caller reads the message and a program reads the code. |
| `Json` | `Json.write(value)`, `Json.read(text, Type.class)`. As a type it is any JSON, kept as it is. Reading ignores fields the record does not have and matches `snake_case` JSON keys to `camelCase` record fields. |
| `Cache` | `Cache.of(maxEntries, ttl)` creates a bounded, thread-safe in-process LRU + TTL `Cache<K, V>` with `get(key, loader)`, `getIfPresent(key)`, `put(key, value)`, `invalidate(key)`, and `clear()`. Allowed as a `final` field for recomputable read-heavy data; entries are lost on restart and not shared across servers. |

## Long work

A `@Write` **without** `Job` is one database transaction. A `@Write` **with** `Job` as its first parameter may take days: it runs again from the top after a restart, and what already finished is answered from the record. Such a call is a *job*.

| On `Job` | For | Killed in the middle |
|---|---|---|
| `save(method, args...)` | our own database, reading too | It and its record are one transaction: exactly once |
| `retry(method, args...)` | what may be repeated: model calls, reading from another service, an API that takes `key()` | Done again with the same arguments |
| `once(method, args...)` | what must not happen twice, at a service that does not take `key()` | The job is stuck until a person says whether it happened |
| `ask(question)`, `ask(userId, question)`, each also with a `Duration` at the end | a yes or no from an admin, from one user, or with `ask("finance", question)` from anyone with that role; no answer in time is a no. They are told by mail, or through `BLADE_ALERT_URL` | Still waiting after the restart |
| `sleep(duration)` | time | Wakes at the recorded time |
| `think(question, "search", "refund")`, `think(Type, question, ...)` | let a model answer, with these actions as its tools; the second form answers with a record | Goes on after the last recorded model call |
| `hear(duration)` | the next message of the user who started the job, from `useJob().say(text)`; empty when none comes in time | Still listening after the restart |
| `hear(Type, key, duration)` | news from outside: a payment, an approval, a button in a chat app. A webhook passes it on with `Job.say(key, value)`, which is part of its transaction | The same. What is said before anybody listens waits for 30 days |
| `now()`, `key()` | the time; a unique text for an API that ignores repeats | The same value again |
| `Job.start(key, this::method, args...)` | start a job from a transaction; the same key starts it once. It runs as the caller, or as nobody when a webhook or the clock started it; `Job.start(key, userId, this::method, args...)` runs it as that user, such as the one `logins` finds for a webhook | Part of the transaction it is called in |
| `Job.show(text)` | inside `retry`: text for whoever is watching, such as a model's answer as it comes | Not recorded; the result is |

## Behaviour

1. **What stops startup.** All mistakes are reported at once, each with file, line and fix. `blade check` reports the same without starting.
   - **Classes** with actions have a constructor without arguments.
   - **SQL.** The text given to `Db` must be a constant, so nobody can inject anything into it; parts of it can be left out, see 6. Each statement is prepared against the migrated database: a wrong table, column, number of arguments, or a column that does not fit the record stops startup.
   - **Who may call.** An action that does not say who may call it must take a `User` and use it. This catches forgetting the user; a wrong `where` is caught by the tests, see 22.
   - **Keys and switches** are `Settings`, see 21. `System.getenv` in the program is a mistake, and the message shows the record to write instead; the variable can stay. `Settings.get` in a constructor or a field, and a field that holds a `Secret`, are mistakes too: the value would be old after a change.
   - **Signatures.** Types below. An action is named after its class and method: `book` in `Bookings` is `bookings.book`, in the page `api.bookings.book`, at `/api/bookings/book`, and for a model the tool `bookings_book`, which has at most 64 characters. Two classes with actions cannot have the same name, and none is called `Blade`.
   - **Fields** of these classes are final and hold nothing that changes: that belongs in the database. Objects of libraries, such as an `HttpClient`, and `Cache` instances are allowed.
   - **The body of a job only decides.** It may compute and call the program's own code, but not the clock, random values, files, network, `Db` or another library: those go through `save`, `retry` or `once`.
   - **The clock is Blade's,** so a test can move it: a transaction asks `Db.now()` or SQL `now()`, a job `job.now()`. `Instant.now()`, `LocalDate.now()` and `System.currentTimeMillis()` in a transaction, and `current_timestamp`, `localtimestamp`, `clock_timestamp()` and `statement_timestamp()` in its SQL, stop startup with that fix. A read may use any clock.
   - **A transaction may run twice,** so it may use `Db`, random values, `Settings`, `java.security` and `javax.crypto`, but no threads, files, network or other library, except through `@Pure`. Computing classes such as `URI` and `URLEncoder`, `@Pure` methods, and logging are allowed in both places. **A read may use any library and the network**: it changes nothing here.
   - `save`, `retry`, `once` and `start` take a reference to one of the program's own methods, written inside the call.
2. **Types.** `String`, `int`, `long`, `double`, `boolean` and their boxes, `BigDecimal`, enums, `LocalDate`, `Instant`, `UUID`, `Upload`, `Json`, records, `List<T>`, `Map<String, T>`, `Optional<T>`; `void` as a return type; `Page<T>` and `Slice<T>` as a return type, with a `Paging` parameter. Only `Optional` parameters may be omitted. Unknown arguments are rejected, also inside records. In JSON a `BigDecimal` is text, so that JavaScript cannot round it, and a `long` is a number up to 2^53; a larger one is an error.
3. **Who may call.** `USER`: signed in, and the method uses its `User`. `ANY_USER`: anyone signed in. `ADMIN`. `role = "finance"`: users with that role, and admins; the Blade page lists the roles the code names and gives them to users. `GUEST`: try first, sign up later. A visitor who is not signed in becomes a `User` without a name, kept by a cookie, and may start jobs; signing up keeps the same `id` and everything made so far, with a new session. Becoming a guest is limited like a sign-up, and all guests together have the model tokens and the file space of one user, so a program that throws its cookies away gains nothing. Guests without an open job who do not come back for 30 days are deleted. `EVERYONE`: no login, no `User` and no `Job`. Not signed in: 401. Not allowed: 403.
4. **Login.** Email and password plus passwordless email 6-digit OTP / Magic Link work with nothing to set up. `BLADE_SIGNUP=invite` requires one-time invite links for new accounts, and `BLADE_SIGNUP=closed` closes sign-up altogether while still allowing existing users to sign in. `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` add Google; `OIDC_URL`, `OIDC_CLIENT_ID` and `OIDC_CLIENT_SECRET` add the login of a company, such as Entra, Okta or Keycloak (via Nimbus OIDC with PKCE S256, `nonce` and JWKS ID token verification). Sessions are rows in Postgres behind an `HttpOnly`, `SameSite=Lax` cookie, `Secure` online.
   - **Passwordless email OTP & Magic Link:** `POST /api/blade/login/email` (`{email, name?, invite?}`, rate-limited per IP and to 5 per hour per email address) generates a 6-digit code and a 32-byte one-time Magic Link token valid for 10 minutes, and queues both in `blade_mail` inside the same transaction. Only the newest code of an address counts, so a new request retires older codes, but older unused Magic Links keep working until used or expired: requesting codes cannot lock anybody out. `POST /api/blade/login/email/verify` (`{email, code}` or `{token}` — never a GET endpoint, so email link scanners cannot pre-consume tokens) invalidates a code after 5 wrong tries without touching its Magic Link, refuses every code for an address with 429 `rate_limited` once it got 10 wrong codes in the hour (Magic Links still work, and a successful sign-in clears the count), marks the email verified (`email_verified = true`, `email_verified_at`), runs `OnSignUp` atomically for new accounts, and enforces TOTP 2FA (`requires2fa: true`) when enabled.
   - Passwords: PBKDF2-HMAC-SHA256 with 600,000 rounds, at least 10 characters. One fewer password than there are processors is hashed at a time, so `/health` and other requests always keep a thread; the rest wait up to 10 seconds, then get 429. Changing a password, turning off two-factor login and deleting an account check the password before their transaction, holding no database connection. Attempts are counted in Postgres: too many from one IP address are refused, too many for one account only get slower, so nobody can lock out somebody else. The IP address comes from the last proxy only; `BLADE_PROXIES` says how many there are when it is not one. When `BLADE_PROXIES >= 1` and `BLADE_IP_HEADER` names a trusted header such as `CF-Connecting-IP` or `X-Real-IP`, Blade prefers its cleaned first IP and falls back to `X-Forwarded-For`; with `BLADE_PROXIES=0` proxy headers are ignored.
   - Disposable or unwanted email domains can be blocked at sign-up via `BLADE_BLOCKED_EMAIL_DOMAINS` (or `blockedEmailDomains` on `/blade`, comma-separated, case-insensitive, matching both the domain and its subdomains).
   - **Sign-up hook:** a class implementing `OnSignUp` is discovered automatically and called inside the same database write transaction whenever a new user completes sign-up (by email/password or first-time external `Login`), so starter credits or welcome mail succeed or roll back atomically with account creation.
   - Without a mail service nobody has proven that an email address is theirs. So an address decides nothing: it never makes anyone an admin, and a Google account is another account than a password account with the same address. Invite people with a link that works once, never by address.
   - **Any other way to sign in is one class** that `implements Login`, found like everything else. `page(back, state)` is the address to send people to; `person(request)` asks the other service who came back, and answers `Login.Person(id, name)`. Blade makes and checks the state, creates the user, sets the session and shows the button. Without `page`, such as for a mini program or a code by SMS, the page posts to `/api/blade/login/{name}`, with the limits of a login.
   - Accounts are told apart by the service and its `id`, never joined by address, also when mail is set up later. A signed-in user can add a second way to sign in.
   - An admin can block a user, which ends the sessions and tokens at once.
   - Two-factor login with an authenticator app (TOTP) and ten recovery codes: users turn it on in their account, `BLADE_2FA=admin` or `all` demands it. A code works once; after five wrong ones the next try waits, longer each time. A new password by mail does not skip it. Passkeys come next.
   - A forgotten password: an admin makes a link that works once, or it is mailed, see 15.
   - The first admin: on your own computer, the first account. Online, whoever opens the link that the log shows while there is no admin; it works once.
   - A session ends after 30 days without use. A new password ends all other sessions. Users can change their name and password and delete their account; what happens to their rows is in the `on delete` of the table. These, two-factor login and tokens are Blade's own actions, `api.blade.changeName` and so on at `/api/blade/{method}`, and are done in person: with the cookie or the token of a login, never with a token a user made, MCP or a model. A password or a code is checked there five times an hour.
   - Programs and agents use a token a user made on the Blade page, sent as `Authorization: Bearer`. It calls the program's actions as that user, and nothing else: no login, no account, no answers, no stuck jobs, no Blade page. Only the files of a call and the job it started can be sent and read with it.
   - A login at another service ends in the browser that began it, and one that adds a way to sign in needs the same user still signed in there.
   - Wrong passwords make the next try for that account wait, up to 4 seconds, and never keep out the right one. One address has 60 tries an hour for one account. The answer does not tell whether there is an account.
5. **HTTP.** `@Read` is `GET /api/{class}/{method}?arg=value`, `@Write` is `POST /api/{class}/{method}` with a JSON object, the class with a small first letter. `/health` answers 200 when the database does. Errors are `{"error":"message","code":"invalid"}`, with `"field"` when one argument is wrong, so a form can show it there. The codes Blade gives are `invalid` 400, `unauthorized` 401, `forbidden` 403, `not_found` 404, `conflict` 409, `duplicate` 409, `rate_limited` 429 and `failed` 500; a `Problem` has its own status and code. What the database refuses is a `Problem` too: a unique key is `duplicate` 409 and a `check` is `invalid` 400, both with the column as `"field"` when it is one column, so a rule written once in SQL reaches the form. Any other exception is 500 with a generic message and the details in the log only. A failed job keeps the code. `void` answers 204. In an address a list repeats its name, `?tag=a&tag=b`.
   - **Its own address:** `@Read(value = EVERYONE, path = "/feed.xml") Response feed()`, `path = "/photo/{id}"`, or `"DELETE /v1/items/{id}"` on a `@Write`. `@Prefix("/v1/items")` on the class moves all its actions there, and a `path` then starts after it: `"/"`, `"/{id}"`, `"DELETE /{id}"`. All other rules stay the same. With `Response` that is RSS, a sitemap, a redirect, a download, or an API that somebody else has defined. An `Upload` answered at its own address is the file itself, for as long as the action allows it. `/blade`, `/mcp`, `/health` and `/api/blade` are taken.
   - Requests with a cookie: a browser must say `Sec-Fetch-Site: same-origin`, or without that header have our own address as `Origin`, so that previews and several domains work with nothing to set. A read may have neither, as when a page's server calls, and opening an address by hand is allowed for reads. Requests with a token and no cookie skip this. Writes need `Content-Type: application/json`. Every response forbids framing. When `BLADE_CORS_ORIGINS` is set (comma-separated origins, or configured on `/blade`), Blade answers `OPTIONS` preflight requests and emits `Access-Control-Allow-Origin`, `Access-Control-Allow-Headers` (`Authorization`, `Content-Type`, `Idempotency-Key`, `X-Filename`) and `Access-Control-Allow-Methods` for those origins; unset, it stays strictly same-origin.
   - `EVERYONE` writes, login and sign-up are limited for each IP address: 60 a minute, 10 sign-ups an hour, then 429. Those that fail count too. Webhooks are not.
   - `/openapi.json` describes all actions (OpenAPI 3.1), for admins and on your own computer.
   - JSON limits: 1 MB, 64 levels, no duplicate keys, number exponents to ±1000, numbers to 1,100 characters.
   - **A webhook** is an `EVERYONE` write whose only parameter is a `Request`. It takes any POST up to 1 MB as it is, with no `Origin` check and no key, and checks the signature itself.
6. **Database.** Postgres 16 or newer, found through `DATABASE_URL`, written `postgres://user:password@host/name` as platforms do. Files in `db/` run once each, in order, each in a transaction, under a lock so that two servers starting together run them once. An edited old one stops startup. If the database is newer than the code, the program runs, and SQL that no longer fits is a warning, so that going back to an older version works.
   - **Changing tables** means adding a file, `db/002-price.sql`, in plain SQL. `blade run` applies it when it is saved. A file that has not been released may still be edited: `blade run` then says that the local database no longer fits, and `blade db reset` makes a new one, keeps the settings, and fills it from `db/sample.sql`, which never runs online.
   - `blade check` runs all files on an empty database.
   - **A file that destroys data does not run by itself.** `drop table`, `drop column`, `truncate`, `delete` or `update` without `where`, and `alter column ... type` are refused, with `blade run` and online: the whole file is undone, and the message names what would be lost and how many rows hold it. Postgres says what a statement does, not its text, so it counts in a `with` too, and a `where` that does not look at the rows of the table is none. Where Blade cannot see which rows a `do` block or a function changed, it refuses as well. Tables made since the program began to start have nothing to lose. A file cannot hold `commit` or other transaction commands. `BLADE_FORCE_DB=003-drop-notes.sql` lets that one file through, once it was read; `blade db reset` on your own computer needs nothing.
   - **A release cannot take away tables or columns that the running version uses.** Running servers keep the list of their SQL in the database. A new version checks that list against the new tables before it commits them. If something no longer fits, such as a column that was dropped, it changes nothing and does not start, so a platform that starts the new one first keeps the old one. It does not see everything: a new column that is `not null` without a default still breaks old inserts, so it is refused while a version runs, and taken on a new or stopped database. The fix it names: add now, remove in the next release. `BLADE_FORCE_DB=002-price.sql` lets that one file through, and once it has run the database keeps it, so no check, test or later release needs it again.
   - A server that starts waits at most 10 seconds for a lock. There is no way down, only a next file. Backups are the platform's work: the first thing on the page for each platform is to turn them on and restore one.
   - `Db.one(Type, "insert ... returning ...")` writes and reads back. `Db.one(Long.class, ...)` reads a single column. A `List` argument fits `= any(?)`, a `jsonb` column a record, `Map` or `Json`, an array a `List`. The views `users(id, name, email)` and `logins(user_id, login, login_id)` can be read and joined: `login` is `password`, `google`, `oidc` or the name of a `Login` class, and `login_id` the id that service gave, so a webhook that names a GitHub or WeChat id finds its user.
   - **Parts that can be left out** are in braces: `where true {and city = ?} {and price < ?} {order by price}`. An empty `Optional` leaves its part out; a part without `?` takes a `boolean`. Startup prepares the statement without parts and with each one, so a search form is still one constant text.
   - **A list a page at a time.** `@Read Page<File> files(User me, long project, Paging paging)` answers `Db.page(File.class, paging, sql, args...)`, for pages with numbers; `@Read Slice<Comment> comments(..., Paging paging)` answers `Db.after(...)`, for "load more" in a list that grows. The caller sends `page` and `size`, or `after` and `size`: `size` is 20 unless given, at most 100, and `after` is the `next` of the slice before, which holds only values for bind parameters. The SQL ends with an `order by` and has no `limit` or `offset`; Blade adds them, and startup prepares the count of a page and both statements of `after` with the rest. `after` puts the order by outside: `select * from (the SQL without its order by) q where (columns) > (?, ...) order by ... limit size + 1`, with `<` when it sorts `desc`. So its sort columns are in the result and in the record, are not null, sort the same way, and the last one has a unique index; a window function, which would change under the `where`, is refused. Two rows with the same sort values where a slice ends are an error and not a lost row.
   - A write, and each `save`, is one `serializable` transaction, run again by Blade when it collides with another; after five tries it answers 503. Each statement of a read stands alone and cannot change anything, so a read that waits for another service holds no connection. A statement ends after 30 seconds (`BLADE_DB_STATEMENT_SECONDS`, `0` for never) and a transaction that waits 60 seconds between two statements is ended, so neither holds a connection or a lock for long; changes to the tables have no limit. A server has 16 connections (`BLADE_DB_CONNECTIONS`, 1 to 1000). A statement that failed undoes the whole transaction, also when the program caught the exception.
   - Columns are matched to record components by name, `starts_at` to `startsAt`. `one` with no row is `Problem.notFound`, 404; with several it is an error. When an update depends on what was read, `if (Db.run("update … where id = ? and version = ?", …) == 0) throw Problem.conflict("Changed by someone else");`. Tables that start with `blade_` are refused. A second program in the same database is refused too: each has its own database.
   - `Db` works inside `@Read`, `@Write` without `Job`, and `save`; inside `retry` and `once` it can only read.
7. **Jobs.** Everything about a job is in Postgres: caller, arguments, steps, results, question, state, number of tries. Waiting costs no memory. States: `working`, `asking`, `listening`, `sleeping`, `unset` (waits for a setting), `stuck`, `done`, `failed`. Finished `done` jobs and their steps are deleted after 30 days (`BLADE_JOB_RETENTION_DAYS`, `0` disables deletion; other states are never deleted). Arguments and results of remaining finished jobs are deleted after 90 days, a setting; keys stay. Users can stop their own jobs, between two steps.
   - **Any server goes on with any job.** One that has not reported for 20 seconds, by the clock of the database, counts as dead and others take its jobs. Each recorded step checks, in the same transaction, that the job is still ours. Before a `once` goes out, the server makes sure that its claim is fresh.
   - A step is recognised by its position and must have the same kind, method and arguments as before; renaming a method that open jobs have called makes them stuck. So does a new step in the middle. `blade check` compares jobs with the last release and says so; the way out is a new action next to the old one. Servers whose code does not fit leave the job to others; once newer code is running, older servers take no new jobs. If no code fits, the job is stuck.
   - A `Problem` from `save` or `retry` is recorded and thrown into the body; from the body it ends the job as `failed`. Any other exception: `retry` tries again after 1, 5, 25 and 125 seconds, then the job is stuck. `save` and the body: stuck if anything is recorded, failed otherwise. `once`: always stuck, because an error does not say whether it happened; a clear refusal is a return value. **A bug does not lose a job: fix the code, release it, and it goes on.**
   - Only an admin settles a stuck job: `happened` with its result, `not happened`, which does it now, `retry` or `stop`. Every answer is one conditional update, so of two people one wins and the other gets 409. "Not happened" is offered only after the old server's call must have ended. That makes the window for paying twice small, not zero, and the docs say so.
   - A job a server cannot finish is never silent: `BLADE_ALERT_URL` gets a POST when one gets stuck or waits for a setting. When even recording that it is stuck fails, the server tries once more on another connection; a job that is the server's in the database but runs nowhere on it is stuck after a few seconds, so none waits for a restart.
   - Limits: 10,000 steps and 20 MB of results a job; 64 `retry` and `once` calls at a time on one server (`BLADE_MAX_JOBS_CONCURRENT`); for one user who is not an admin 4 running (`BLADE_MAX_JOBS_PER_USER`) and 100 open jobs, and 1 GB of files.
8. **Answering the caller.** A write that ends within a second answers like any method. A job that takes longer, asks, sleeps or is stuck answers 202 with `{"job":17,"state":"asking"}`. `GET /api/blade/jobs/{id}` shows it, and `GET /api/blade/jobs/{id}/events` streams its steps and what `Job.show` sends (server-sent events; a `retry` that starts again says so, and after a reconnect the recorded steps come again, shown text does not). Only the user who started a job and admins see it, and only admins one that a webhook or the clock started; questions for a user are at `GET /api/blade/questions`.
   - `Idempotency-Key` makes a repeated call return the first one's result; with other arguments it is refused. Keys are separate for each user and action. A job needs one; `blade.ts` always sends one, also with `say`. What a user says while the job does not listen waits its turn.
   - Events are `step` (`index`, `kind`, `name`, `state`, `attempt`), `show` (text), `retry` (forget the text shown so far) and `state` (`state`, `result`, `error`, `question`).
9. **At a time.** `@Write(at = "0 9 * * *")` runs at that minute in UTC, once however many servers there are. It takes nothing, or only a `Job`, and by hand only an admin can call it. A time that passed while no server ran is made up for once.
10. **Files.** An `Upload` parameter or field is a file of up to 25 MB, kept in Postgres by default: one backup, no second service. When `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY_ID` and `S3_SECRET_ACCESS_KEY` (with optional `S3_REGION`, default `auto`, and optional `S3_PUBLIC_URL`) are set in the environment or on `/blade`, Blade stores file bytes in that S3/R2-compatible bucket using built-in AWS SigV4 with zero external SDK dependencies and keeps only metadata and `storage_key` in `blade_file` (`data` stays empty). All together at most `BLADE_FILES_GB`, 10 unless set; a user whose address is not proven has 50 MB. What each owner keeps is counted in `blade_file_usage`, so a quota reads one row instead of adding up every file: the limit of one person is exact, while the shared limits (`BLADE_FILES_GB`, and 1 GB for all guests) can be passed by the uploads under way at the same moment. An upload whose `Content-Length` cannot fit is refused before its body is read; uploads are read into memory, so a quarter of the heap at most is used for them at once (2 to 16 uploads), and more get 503. `bytes()` refuses a file larger than 25 MB, which only a presigned upload can make: hand out its `url` instead. `blade.ts` takes a browser `File`, sends it to `POST /api/blade/files` as raw bytes with its name in `X-Filename`, and passes its id to the action; only the user who sent it can pass it. When S3/R2 is configured, `POST /api/blade/files/presign` (taking `{name, type, size}`, enforcing quotas) returns `{id, uploadUrl, method: "PUT", headers, url}` so browsers can upload large files (up to 5 GB) directly to object storage without buffering in Java memory. When the program has a `GUEST` action that takes an `Upload`, a first-time visitor becomes a guest automatically on `POST /api/blade/files` and `POST /api/blade/files/presign`. In a table it is a `uuid` column, and a record reads it back as an `Upload`; calling `file.publicly()` marks a file public so that with `S3_PUBLIC_URL` configured its serialized `url` is the long-lived CDN URL (`{S3_PUBLIC_URL}/{storage_key}`) instead of an expiring signed URL; calling `file.delete()` inside a `@Write` or `job.save` transaction deletes the stored file (and removes the remote object after commit) and frees space. Who may download is decided by the action that returns it: the answer has a 1-hour signed address (or the long-lived `S3_PUBLIC_URL` for public files). Only PNG, JPEG, GIF, WebP, PDF, MP4 and MP3 open in the browser; everything else is downloaded, with `nosniff` and a `sandbox` policy.
11. **`blade.ts`.** Generated, plain TypeScript without dependencies: `createClient({ baseUrl, token, fetch })` with a typed function for each action, sign-up and login with two factors, the account, jobs and files. Beside it `blade.react.ts`, for React with TanStack Query: `query()` and `mutation()` give the options of `useQuery` and `useMutation`, after a write that succeeded every Blade query loads again, `usePages(api.desk.comments, { projectId })` loads a `Page` or a `Slice` one after the other, for "load more", and `useJob` follows a job. `blade run` writes them again when a method changes, so a page that no longer fits does not compile. `blade.ts` reports errors in the page to the server, and loads a page that is older than the server, by the header `X-Blade-Version`, anew at the next click. `GET /api/blade/me` answers `{"user":null}` when nobody is signed in.
12. **Models.** An agent in one line: `return job.think(question, "search", "refund");`. Each `think` in a job goes on with the same conversation, so **a job is a conversation**: `think`, `hear`, `think`. What the model should know and how it should behave is in `src/main/resources/think/support/answer.md`, named after the class and the action. The names are constants, checked at startup; a tool of another class is written `"orders.refund"`. Each model call is a `retry`, and what it writes goes to whoever is watching. A tool without `Job` is a `save`; one with `Job` runs inside this job, so it can `ask` first. Tools run as the user who started the job, with that user's rights. `MODEL` names the model, such as `claude-opus-5-5`; the key comes from `ANTHROPIC_API_KEY`, `OPENAI_API_KEY` or `GEMINI_API_KEY`; `openrouter/...` and `deepseek/...` work the same with `OPENROUTER_API_KEY` and `DEEPSEEK_API_KEY`; `MODEL_URL` and `MODEL_KEY` are for anything else that speaks the OpenAI protocol. `job.model("deepseek/...").think(...)` uses another model for one call. Images, music and video have no common protocol: they are one method with an `HttpClient`, called with `retry`, and a loop of `sleep` and `retry` until the result is there. At most 50 model calls in one `think`. **Strangers can sign up, so spending has a limit:** `MODEL_TOKENS_PER_DAY`, 2 million for the program and a tenth of that for one user unless set; beyond it jobs wait for the next day and the alert is sent. Searching documents uses the full-text search of Postgres; `pgvector` is not needed. Anything more special uses the provider's own SDK inside `retry`.
13. **MCP.** Nothing to type: `blade new` writes the project settings of Claude Code, Codex and Gemini, so an agent opened in the directory can use the running program once the person allows it. They start `blade mcp`, which finds the program of this directory, whatever its port, and reads a secret from `data/`: no web page can do that. The agent acts as the first admin. Online, `/mcp` offers the actions as tools, for the user of the token. 2026-07-28 Streamable HTTP; the official conformance suite decides. `@Read` sends `readOnlyHint: true`, `@Write` `destructiveHint: true`. **No MCP tool answers a question.** **People paste only the address into Claude or ChatGPT, sign in and click Allow.** For that Blade is its own OAuth 2.1 server: PKCE, client ID metadata documents, dynamic registration for clients that still need it, and a list of allowed programs in the account. The page with Allow shows the domain the answer goes to, because a program can call itself anything. Addresses that a client gives are fetched only over HTTPS, from public addresses, up to 64 KB. Such a token calls actions as that user, and nothing else.
14. **The Blade page,** at `/blade`, for admins: what waits for a person, settings, stuck jobs, recent jobs with their steps, users, the rows of each table, one form per action, mail, errors, and AI usage (today UTC and last 24h tokens, calls, per-model and top-user breakdowns via `GET /api/blade/admin/usage`). Users make tokens there. Keyboard usable, works at 390 px, light and dark, no external requests.
15. **Mail.** `Mail.send(to, "You are invited", "[Join %s](%s)", team, url)`, one line in a `@Write` without `Job` or in a `save`. It is stored in the same transaction (`blade_mail`) and goes out after it, so a write that failed sends nothing; transient failures (`429`, `5xx`, network/SMTP errors) are retried with backoff until the mail service accepts it, so in rare cases a mail arrives twice. The text is a constant with paragraphs, lists, bold and links, and goes out as text and HTML. Arguments are shown as they are, so nobody can put a link into your mail with their name. Delivery is **HTTP-first** with zero extra dependencies for HTTP APIs: (1) `RESEND_API_KEY` sends via the Resend HTTP API (`POST /emails`), (2) `MAIL_API_URL` (with optional `MAIL_API_KEY`) posts JSON to a Cloudflare Email Worker or generic HTTP mail gateway (HTTPS required online), and (3) `SMTP_URL` falls back to Angus Mail SMTP with verified TLS hostnames and no silent plaintext downgrade. Without any channel configured, mail appears on the Blade page locally; online it is flagged as a missing setting, see 21. With mail set up, sign-up proves the address and passwordless email login works out of the box.
16. **Evals.** An eval is a test whose subject is a model. It runs `think` with the real model several times, and passes when enough of the runs do: which actions were called, with what, whether it asked first, and a sentence a second model judges. `blade eval` prints passes, tokens and seconds for each, `blade eval --model ...` compares two models, and it stops at its own token limit. Every model call of a real job is recorded, so the Blade page turns a bad answer into an eval with one click. The exact form is settled while writing `helper`.
17. **Logs.** To the standard output: one line for each request, step and error, as text on your own computer and as JSON online, each with request, user and job. What the program logs through SLF4J or `System.Logger` gets the same three. Arguments, results and secrets are never logged. SQL over half a second is. Every answer has a `Request-Id`, and a 500 shows it, so a user can report it.
18. **Errors.** The Blade page groups errors of the server and of the page by place in the code, with how often and since when. A new one goes to `BLADE_ALERT_URL`. On your own computer an agent reads logs, errors and jobs through MCP.
19. **Traces and metrics.** With `OTEL_EXPORTER_OTLP_ENDPOINT`, requests, SQL, steps and model calls with their tokens go to any OpenTelemetry service as OTLP over HTTP. Nothing to install, and no cost without it.
20. **Stopping.** On SIGTERM a server takes nothing new, finishes requests for up to 10 seconds and hands its jobs over at once.
21. **Settings.** The environment says where the program runs. Everything else is changed on the Blade page and counts from the next call, on all servers, without a restart.

    ```java
    record Sms(Secret key, String sender) implements Settings {}

    record Shop(int freePhotos, boolean open) implements Settings {
        Shop() { this(3, true); } // what it starts with
    }

    if (!Settings.get(Shop.class).open()) throw new Problem("Closed until Monday."); // anywhere Db works
    ```

   - **The record is the form.** Blade finds it, as it finds actions. Components are text, numbers, `boolean`, enums, `Secret`, and `Optional` of these for what may stay empty. A `Problem` from its constructor is shown at the form. A new component starts with its default. Renaming one, or changing its type, empties it, so `blade check` names that against the last release. An empty secret field in the form means no change; if somebody else saved in the meantime, the answer is 409. Tests pass one to `Blade.run(new Shop(...))`.
   - **Not filled in yet.** `get` needs the whole record, so keys and switches are separate records. The program starts, because somebody has to be able to fill it in. The Blade page and the log name what is missing. A call that needs it answers 503; a `save` or `retry` waits, and goes on by itself once it is filled in; a `once` is stuck, as after any exception.
   - **Blade's own settings are on the same page:** mail, models with their keys and limits, Google, sign-up, blocked email domains (`BLADE_BLOCKED_EMAIL_DOMAINS`), two-factor, CORS origins (`BLADE_CORS_ORIGINS`), alerts, file space. Mail and models have a button that tries them. So are the `at` and `limit` of each action: until the page changes one, the code decides; after that the page does, also after a release, and it shows what the code says with a button to go back to it. A lid that the code must have can be moved there, not removed.
   - **One value, one place.** A variable of the same name, `SMS_KEY` or `SMTP_URL`, fixes a setting, for CI and for people who keep them in their platform. The page then shows it as fixed by the environment and cannot change it. There is no other order to remember. The variables named in this contract are these names.
   - **Secrets** are encrypted with `BLADE_SECRET` (AES-256-GCM), as are the keys of two-factor login. Nobody can read one back, only replace it; changing an address, such as `MODEL_URL`, `S3_ENDPOINT`, `OIDC_URL` or `MAIL_API_URL`, empties the key that would be sent there, and `SMTP_URL` is a secret as a whole. A backup or a copy of the database without `BLADE_SECRET` has no usable keys, so a copy on your own computer cannot charge a real card. With the wrong `BLADE_SECRET` the page says that they cannot be read; they never look empty. Online it must be set and have 32 characters, or startup stops: one that Blade made up would be gone after the next release. `BLADE_SECRET=new,old` changes it: at startup everything is encrypted with the first, and the log says when the old one can go.
   - Only an admin in a browser changes settings: no token and no MCP tool does. An agent says which form to open, so keys do not pass through a chat. Who changed what, and when, is kept; of secrets only that they changed.
   - **The environment:** `DATABASE_URL`, `BLADE_URL` (the public address) and `BLADE_SECRET` are what a server needs. `PORT` (9000 by default; `blade run` takes the next free one when it is busy), `BLADE_PROXIES`, `BLADE_IP_HEADER`, `BLADE_DB_CONNECTIONS`, `BLADE_DB_STATEMENT_SECONDS`, `BLADE_FORCE_DB` and `OTEL_EXPORTER_OTLP_ENDPOINT` are only for those who need them. On your own computer none is needed: `blade run` makes the secret and keeps it in `data/`. Without `BLADE_URL` Blade listens on 127.0.0.1 and refuses any other `Host`; in a container that is an error which says what to set. With it, it listens everywhere, and expects HTTPS in front of it.

22. **Tests are the evidence for a person who does not read the code.** `blade check` ends with a list of sentences, one for each thing that was asked for.
   - **The name of a test is the sentence.** `aGuestWhoDoesNotPayLosesTheSlotAfterADay()` is printed as "A guest who does not pay loses the slot after a day". `AGENTS.md` asks for one test for each wish, and for a bug first a test that fails.
   - The whole program runs, with a real Postgres. The test signs people in, answers questions and moves the clock. Other services are objects given to `Blade.run`. In a test, settings come only from `Blade.run` and the environment is ignored, so a test has no real key and cannot charge a card or send a mail.
   - **Blade tests the accidents.** In a test each job is stopped after every recorded step and goes on from the record, and each call with a key is sent twice. The result must be the same. Nobody writes a test for that.
   - **Blade tests who may read.** In a test each call of a `USER` read is made a second time by a stranger, a new user of the same test. If the stranger gets the same answer and it is not empty, the test fails and shows both. Data that is meant to be shared is `ANY_USER` or `EVERYONE`.
   - **The clock moves everything:** `job.now()`, `at`, `sleep`, the time limits of `ask` and `hear`, and `now()` in SQL. A model is a `Model` given to `Blade.run`, so a test of `think` costs nothing and gives the same answer each time.
   - **The page** is used by Playwright on a phone and on a desktop. Each page it passes is kept as a picture in `data/check/`, and the agent shows the pictures with the list.

## What a product needs

Nobody should have to ask for these. **First** is in the first release, **next** follows it, **other** is better done by somebody else, and the docs have a page that shows how.

| | First | Next | Other |
|---|---|---|---|
| Build | actions, checked input, database and its changes, login with Google, a company or anything else, two-factor, guests, roles, files, mail, times, webhooks, form errors, OpenAPI, typed page, search with Postgres, settings and switches without a restart, tests, CI | changes by others shown live, connections that stay open (a message queue, Discord), languages | payments (Stripe and others), maps, SMS, analytics, protection against bots, switches for a share of the users |
| AI | tools, streaming, asking first, conversations, limits on spending, evals, MCP with OAuth | evals against recorded jobs on each pull request | vector databases |
| Run | containers, health, clean stop, logs, errors, traces, metrics, alerts, rate limits, safe changes to tables | who did what, for audits; an agent that reads what went wrong online; an admin sees the product as one user does; users take their data with them | HTTPS, backups, several servers, going back: the platform |
| Teams | projects shared by several users (`desk`), invitations, admin | organisations, passkeys | |

## Command line

Made for agents: no questions asked, plain output, exit code 0 only when it worked.

| Command | Result |
|---|---|
| `blade new studio` | The project above. It compiles, has a login and passes its test. |
| `blade run` | Starts Postgres, the program and the page; restarts or reloads what changed. A compile or startup mistake leaves the last working version running. |
| `blade check` | Compiles Java and TypeScript, applies every startup rule, runs the tests. The one command an agent runs before it says that it is done. |
| `blade db` | Opens `psql`; `blade db reset` makes the local database new. |
| `blade docs` | Lists the pages, one line each; `blade docs login` prints one, `blade docs --find refund` searches. Works without a network. |
| `blade client FILE` | Writes `blade.ts` for a page that lives elsewhere. |
| `blade eval` | Runs the evals. Costs money, so `blade check` does not. |
| `blade build` | The program with its page and a Java runtime of about 70 MB, for Linux on x64 or arm64, from macOS, Windows or Linux. `--file` packs it into one file of about 25 MB that needs nothing on the server. |
| `blade upgrade` | The newest Blade with its Java. `blade check` says when there is a security fix. |

- **Going online is `git push`.** Dokploy, Railway or anything else that runs containers builds the `Dockerfile`, or takes the image from CI. The image has its own health check. We test Dokploy and Railway. `compose.yaml` runs the same with Postgres on any machine with Docker. Blade has no deploy command: people already have a platform. `AGENTS.md` links one page for each platform, written for agents.
- The Dockerfile runs `blade build`, then starts from an image without Java. While it builds, the project's tests train Java, so the machine code is there when the program starts; if that fails, the program only starts slower. The image it builds in already has Java, Node and Postgres.
- **Whatever is on the computer, it runs.** No Java, Java 8, a wrong `JAVA_HOME`: it makes no difference, because Blade never looks for a Java. The project has its own small script, `./blade` (`blade.cmd` on Windows), which names its Blade version and gets that version with its Java into `~/.blade` if it is not there. So `git clone` and `./blade run` is all for the next person, the next agent and CI. No administrator rights, no new terminal, no change to `PATH` or to the Java that is there.
  - The script clears `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS`, `JDK_JAVA_OPTIONS` and `CLASSPATH`: an option left over from Java 8 stops a new Java. Maven runs inside Blade, with Blade's Java. There is no `mvnw`, which would take the Java of the computer.
  - **For agents:** `AGENTS.md` names only `./blade` commands. A command never asks, can be run again after it was cut off, and ends with one line that says what to do next. Behind a proxy or without a network the message names the address it could not reach and the variable to set.
  - Tested from an empty machine, with Java 8 and `JAVA_HOME` set to it, with a `JAVA_HOME` that does not exist, with old options in `JAVA_TOOL_OPTIONS`, and with a space in the path, on macOS, Windows and Linux.
- macOS, Windows and Linux are equal: `install.sh` and `install.ps1` bring Blade's own Java into `~/.blade` and change nothing else. `blade run` gets Postgres, and Node when there is none, the same way. CI runs on all three. Every download is checked against a SHA-256 in the source, so `BLADE_MIRROR` can point to any mirror.
- Later, after the three programs: replaying recorded jobs against changed code.

## Order of work

| Step | Done when |
|---|---|
| 1. Engine: Postgres, `Db`, jobs on several servers, SQL checked at startup | Two servers, one killed at random 30 times: no payment twice, every job goes on within 30 seconds. A read-then-write counter loses nothing with 64 callers. 100,000 sleeping jobs add under 20 MB. `@Write` over HTTP reaches 70% of the same SQL in plain JDBC. **Container gate:** `blade build` on macOS, Windows and Linux makes an image that starts on an empty Debian, answers its first request from the database within 200 ms, and passes the kill test. |
| 2. Page: `blade.ts`, the `web/` template, `blade run` and `blade build` with a page | Changing a Java record makes `tsc` fail on the page that uses it. |
| 3. Login, who may call, settings, the Blade page | One attack test for each rule in 3, 4, 5 and 21. With two servers, a changed setting counts on both at the next call. |
| 4. `think`, `show` and events, `Upload`, `Request`, `Mail`, `at`, `Job.start`, evals | `studio`, `desk` and `helper` run, written by us. |
| 5. Online: containers, logs, errors, OpenTelemetry, stopping | Dokploy and Railway from an empty account; a second release while jobs run; a release that would break the running version is refused and the old one stays. |
| 6. The hour | The nine runs above. |

## Engineering

- Coordinates `dev.bladejava:blade`, version `3.0.0-alpha.2`. **Java 27** (released 2026-09-15, Eclipse Temurin builds). Blade brings its own Java, so nobody has to install it, and moves to each new Java within a month instead of waiting for long-term versions — the next Java (March 2027) will bring AOT machine code (JEP 544) through `blade upgrade` without changing user code. Preview features, deprecated APIs and for-removal APIs are forbidden (`-Xlint:deprecation,removal -Werror`): nothing in Blade or its examples may tie a program to one version or break on the next Java.
- Runtime dependencies: `postgresql`, `HikariCP`, an SLF4J bridge to the JDK logger, Nimbus `oauth2-oidc-sdk` (OpenID Connect, OAuth for MCP, signed tokens: protocols that are a security incident when written by hand) and Angus Mail (SMTP with STARTTLS that cannot be stripped and a checked host name). Each new one needs a reason here. HTTP stays with the JDK's server: HTTPS always ends at a proxy in front of it. If 1,000 open event streams do not work, Jetty replaces it.
- Tests use JUnit only and a real Postgres. The three programs compile and run in CI.
- A pushed tag `v3.*` publishes `blade` to Maven Central and `blade-cli.jar` with its SHA-256 as a GitHub release.

## Code standard

The code is meant to be read as an example of good modern Java. Each rule names where it comes from, what it decides here and how it is checked. When two rules pull apart, Kent Beck's order settles it: passes the tests, reveals intention, no duplication, fewest elements.

| Rule | In Blade | Check |
|---|---|---|
| **As small as possible; when in doubt, leave it out.** Joshua Bloch, *How to Design a Good API* | Only the public types listed above. Nothing is public because it might be useful. | A test lists every public type and member and fails on any addition. |
| **Usage first, and hard to misuse.** Bloch | Examples are written before the code behind them. An awkward example changes the API, not the documentation. | The examples compile and run in CI. |
| **Fail fast, with the facts.** Bloch | A wrong signature stops startup. The message has the method, the value and the fix. | One test for each startup error. |
| **Make illegal states unrepresentable; validate at the boundary.** Brian Goetz, *Data-Oriented Programming in Java* | Reflection types are turned once, at startup, into a small sealed model of records. Later code switches over that model with no `default`. Everything about one scalar (parse, print, schema, error text) is defined in one place. Inside the boundary there are no repeated checks. | Supporting a new scalar is one edit. Raw `Type` does not leave `Types`. |
| **Names reveal intent; a method does one thing; no flag arguments.** Robert C. Martin, *Clean Code* | Methods read from top to bottom at one level. Two behaviours are two names, not a boolean. | Review |
| **Deep modules.** John Ousterhout, *A Philosophy of Software Design* | Few methods in front, the hard part behind them. Split a method only if the part makes sense without reading its caller. Martin and Ousterhout disagree on how far to split, and both accept that splitting too far is possible. | Review: a newcomer can explain a file after one reading. |
| **Comments say what code cannot.** Where both books agree | Contracts, invariants and reasons. Never a restatement of the next line. | Review |
| **Write down the locking policy.** Goetz, Bloch, Lea and others, *Java Concurrency in Practice* | The database decides who owns a job and which write wins; no lock in memory does. Every shared mutable field says what guards it. | Concurrent test with real threads. |

## Claims we may publish

Written for a reader who distrusts frameworks, Java and AI text: short sentences, commands, numbers, limits. No adjectives about ourselves. "Exactly once" only for `save`, where it is true, with the reason next to it.

Only numbers produced by a command in this repository, with that command next to them. A page must never imply that a simulated demo is live.

## Website and docs

Made for agents first, and nicer for people because of it.

- Each page exists twice: `/docs/login` and `/docs/login.md`, also for `Accept: text/markdown`. `/llms.txt` is the one page an agent needs, from installing to online, and lists every doc page. Nothing on the site sends anybody to the source code to learn how to use Blade.
- The main button copies one sentence that points to `/llms.txt`. Each docs page has "Copy for your agent", which copies the sentence with that page's `.md` address.
- **An agent has the docs on the computer.** No model was trained on Blade 3, so it must be able to read, not guess. Blade installs the `.md` pages of its own version. `AGENTS.md` has the rules and one line for each guide, and says to read the guide before using a feature. A startup mistake names its page. The website shows the same files.
- **Docs have five parts,** named as other docs name them: Getting started, Guides (every feature, complete), Examples (a product or a service, put together), Deploy, and Reference (to look things up). A thing is explained in one place and linked from the others. Docs, Examples, Deploy and Reference are tabs at the top; the sidebar shows one tab, at most two levels deep. Each page has its place in the trail above the title, what is on it at the side, the page before and after, a link to edit it and its `.md` address.
- Examples are questions people ask: "Log in with Google and 2FA", "Send mail", "Use OpenRouter or DeepSeek", "Build a support agent", "Build a site like this photo tool". Each answer is a program in `examples/` that CI compiles and runs; the code on the page is cut out of it. Guides cut theirs out of the same programs or a test. **Until its program runs, a page says at the top that it is a design and does not run yet.**
- The name is Blade. "3" is a small version label, and stands in `/llms.txt` and page titles so that models do not write code for any older framework they were trained on. It is not a headline.
