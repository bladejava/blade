package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Problems;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.internal.data.RateLimiter;

import dev.bladejava.Login;
import dev.bladejava.Problem;
import dev.bladejava.User;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Limit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Users, sessions, personal API tokens, roles, PBKDF2 password login, TOTP 2FA + recovery codes,
 * custom Login linking, one-time invite/reset/first-admin links, and account blocking.
 */
public final class Users {
    /** Becoming a guest or signing up is limited to 10/hour per IP. */
    public static final Limit GUESTS = Limit.parse("10/hour");
    public static final Limit SIGNUP_LIMIT = Limit.parse("10/hour");
    public static final Limit LOGIN_LIMIT = Limit.parse("60/minute");
    public static final Limit EMAIL_CODE_ADDRESS_LIMIT = Limit.parse("5/hour");
    public static final int MAX_EMAIL_CODE_ATTEMPTS = 5;
    /** Wrong 6-digit codes for one address within the hour; past it only Magic Links sign in, so guessing cannot lock out the owner. */
    private static final int MAX_EMAIL_CODE_FAILURES = 10;
    private static final String EMAIL_CODE = "blade/login/email/code";
    /** Of one address for one account. Other addresses only wait longer, so nobody can lock out somebody else. */
    private static final Limit ACCOUNT_LIMIT = Limit.parse("60/hour");
    private static final String ACCOUNT = "blade/login/account";
    private static final int FREE_FAILURES = 3;
    private static final Duration MAX_PAUSE = Duration.ofSeconds(4); // a pause holds a connection of the HTTP server
    /** Checked when an account is not there, so that this takes as long. */
    private static final String NOBODY = Crypto.hashPassword(Crypto.randomToken(32));
    public static final int LOGIN_MINUTES = 10;
    public static final Limit EVERYONE_WRITE_LIMIT = Limit.parse("60/minute");
    public static final int MIN_PASSWORD_LENGTH = 10;
    private static final String API_TOKEN_PREFIX = "blade_tok_";
    public static final String OAUTH_TOKEN_PREFIX = "blade_mcp_";
    private static final int RECOVERY_CODE_COUNT = 10;

    public enum AuthKind { COOKIE, SESSION_BEARER, API_TOKEN }


    /** Resolved caller identity and authentication mechanism. A session is renewed at its first use in a day. */
    public record Principal(User user, AuthKind kind, boolean pending2fa, boolean totpEnabled, String sessionHash, boolean renewed) {
        public boolean isBrowserSession() {
            return kind == AuthKind.COOKIE;
        }
    }

    /** Result of a sign-up or login attempt. */
    public record SignedIn(User user, String token, boolean requires2fa, boolean totpEnabled, boolean totpSetupRequired) {}

    /** Result of TOTP setup before confirmation. */
    public record TotpSetup(String secret, String uri) {}

    /** Result of creating an API token (plaintext shown once). */
    public record CreatedToken(long id, String name, String token) {}

    /** OAuth state stored for a pending external login redirect or OAuth consent. */
    public record OAuthState(String state, String login, Optional<Long> person, String back,
                             Optional<String> invite, Optional<String> codeVerifier, Optional<String> nonce) {}

    /** Password lookup result fetched before PBKDF2 runs outside any database connection. */
    public record LoginCandidate(String email, Optional<Long> userId, String passwordHash) {}

    /** Newly issued 6-digit email OTP + Magic Link token (plaintext kept in memory only for mail enqueue). */
    public record EmailCodeIssued(String email, String code, String linkToken) {}

    /** Verification outcome returned from the write transaction so failed attempt counts commit cleanly. */
    public sealed interface EmailVerifyOutcome {
        record Accepted(SignedIn signedIn) implements EmailVerifyOutcome {}
        record Rejected(String message) implements EmailVerifyOutcome {}
    }

    private record EmailCodeRow(long id, String email, String codeHash, Optional<String> name, Optional<String> invite, int attempts) {}

    private record EmailLinkRow(long id, String email, Optional<String> name, Optional<String> invite) {}

    private record SessionRow(long id, String name, Optional<String> email, boolean admin, boolean guest, boolean blocked,
                              List<String> roles, boolean totpEnabled, boolean pending2fa, boolean seenToday) {
        public User user() {
            return Bridge.newUser(id, name, email.orElse(""), admin, guest, roles == null ? Set.of() : Set.copyOf(roles));
        }
    }

    private record UserRow(long id, String name, Optional<String> email, Optional<String> passwordHash, boolean admin,
                           boolean guest, boolean emailVerified, boolean blocked, List<String> roles, Optional<String> totpSecret,
                           boolean totpEnabled, Optional<Long> totpLastStep, int totpFailures,
                           Optional<Instant> totpLockedUntil, Instant createdAt) {
        public User user() {
            return Bridge.newUser(id, name, email.orElse(""), admin, guest, roles == null ? Set.of() : Set.copyOf(roles));
        }

        UserRow withClearedUnverifiedCredentials() {
            return new UserRow(id, name, email, Optional.empty(), admin, guest, true, blocked, roles,
                    Optional.empty(), false, Optional.empty(), 0, Optional.empty(), createdAt);
        }
    }

    public record ApiToken(long id, String name, Instant createdAt, Optional<Instant> lastUsedAt) {}

    private record RecoveryRow(long id, String hash) {}

    private record LinkRow(String kind, Optional<Long> person) {}

    private Users() {}

    // ---- Session & Token Lookup

    public static Optional<User> find(String token) {
        return findSession(token, AuthKind.SESSION_BEARER)
                .filter(p -> !p.pending2fa)
                .map(Principal::user);
    }

    public static Optional<Principal> findSession(String token, AuthKind kind) {
        if (token == null || token.isEmpty()) return Optional.empty();
        var hash = hash(token);
        var row = Sql.list(SessionRow.class, """
                select u.id, u.name, u.email, u.admin, u.guest, u.blocked, u.roles, u.totp_enabled, s.pending_2fa,
                       s.seen_at > now() - interval '1 day' as seen_today
                from blade_user u join blade_session s on s.person = u.id
                where s.hash = ? and not u.blocked and (not s.expires or s.seen_at > now() - interval '30 days')""", hash).stream().findFirst();
        if (row.isEmpty()) return Optional.empty();
        if (!row.get().seenToday) Sql.run("update blade_session set seen_at = now() where hash = ?", hash);
        return Optional.of(new Principal(row.get().user(), kind, row.get().pending2fa, row.get().totpEnabled, hash, !row.get().seenToday));
    }

    public static Optional<Principal> findBearer(String token) {
        if (token == null || token.isEmpty()) return Optional.empty();
        if (token.startsWith(API_TOKEN_PREFIX)) return findApiToken(token);
        if (token.startsWith(OAUTH_TOKEN_PREFIX)) return findOAuthToken(token);
        return findSession(token, AuthKind.SESSION_BEARER);
    }

    public static boolean isApiToken(String token) {
        return token.startsWith(API_TOKEN_PREFIX) || token.startsWith(OAUTH_TOKEN_PREFIX);
    }

    private static Optional<Principal> findApiToken(String token) {
        var hash = hash(token);
        var row = Sql.list(SessionRow.class, """
                select u.id, u.name, u.email, u.admin, u.guest, u.blocked, u.roles, u.totp_enabled, false as pending_2fa,
                       coalesce(t.last_used_at > now() - interval '1 day', false) as seen_today
                from blade_user u join blade_token t on t.person = u.id
                where t.hash = ? and not u.blocked and not u.guest""", hash).stream().findFirst();
        if (row.isEmpty()) return Optional.empty();
        if (!row.get().seenToday) Sql.run("update blade_token set last_used_at = now() where hash = ?", hash);
        return Optional.of(new Principal(row.get().user(), AuthKind.API_TOKEN, false, row.get().totpEnabled, hash, false));
    }

    private static Optional<Principal> findOAuthToken(String token) {
        var hash = hash(token);
        var row = Sql.list(SessionRow.class, """
                select u.id, u.name, u.email, u.admin, u.guest, u.blocked, u.roles, u.totp_enabled, false as pending_2fa,
                       coalesce(t.last_used_at > now() - interval '1 day', false) as seen_today
                from blade_user u join blade_oauth_token t on t.person = u.id
                where t.hash = ? and t.revoked_at is null and t.expires_at > now() and not u.blocked and not u.guest""", hash).stream().findFirst();
        if (row.isEmpty()) return Optional.empty();
        if (!row.get().seenToday) Sql.run("update blade_oauth_token set last_used_at = now() where hash = ?", hash);
        return Optional.of(new Principal(row.get().user(), AuthKind.API_TOKEN, false, row.get().totpEnabled, hash, false));
    }

    public static Optional<User> byId(long id) {
        return Sql.list(SessionRow.class, """
                select id, name, email, admin, guest, blocked, roles, totp_enabled, false as pending_2fa, true as seen_today
                from blade_user where id = ?""", id).stream().findFirst().map(SessionRow::user);
    }

    public static Optional<User> firstAdmin() {
        return Sql.list(Long.class, "select id from blade_user where admin and not guest and not blocked order by id limit 1").stream()
                .findFirst().flatMap(Users::byId);
    }

    /** Signs in a user with this name, who is made when there is none. The first one is an admin. Returns the token of the session. */
    public static String signIn(String name) {
        var token = UUID.randomUUID().toString();
        var email = name.toLowerCase(Locale.ROOT).replace(' ', '.') + "@example.com";
        var id = Sql.list(Long.class, """
                with person as (
                    insert into blade_user(name, email, admin, email_verified) values(?, ?, not exists (select from blade_user where not guest), true)
                    on conflict (email) do update set name = excluded.name returning id),
                link as (
                    insert into blade_login(user_id, login, login_id) select id, 'password', ? from person on conflict do nothing)
                insert into blade_session(hash, person, expires) select ?, id, false from person returning person""",
                name, email, email, hash(token)).getFirst();
        return token;
    }

    /** A user who is never an admin and whom nobody else knows, for asking what a stranger would see. */
    public static User stranger() {
        var id = Sql.list(Long.class, "insert into blade_user(name, email) values('Stranger', ?) returning id",
                "stranger." + UUID.randomUUID() + "@example.com").getFirst();
        return Bridge.newUser(id, "Stranger", "", false, false, Set.of());
    }

    /** A visitor who is not signed in becomes a guest: a user without a name. Returns the token of the session. */
    public static String guest() {
        var token = UUID.randomUUID().toString();
        Sql.run("""
                with person as (insert into blade_user(name, guest) values('', true) returning id)
                insert into blade_session(hash, person) select ?, id from person""", hash(token));
        return token;
    }

    /** Guests without an open job who did not come back for 30 days, plus expired sessions and OAuth states, and MCP clients registered over 30 days ago that hold no live code or token. */
    public static int forgetGuests() {
        Sql.run("delete from blade_session where expires and seen_at < now() - interval '30 days'");
        Sql.run("delete from blade_oauth_state where created_at < now() - interval '1 hour'");
        Sql.run("delete from blade_oauth_code where expires_at < now()");
        Sql.run("""
                delete from blade_oauth_client c where created_at < now() - interval '30 days'
                    and not exists (select from blade_oauth_code k where k.client_id = c.client_id)
                    and not exists (select from blade_oauth_token t where t.client_id = c.client_id and t.revoked_at is null and t.expires_at > now())""");
        Sql.run("delete from blade_email_code where expires_at < now() - interval '1 hour' or (used_at is not null and used_at < now() - interval '1 hour')");
        return Sql.run("""
                delete from blade_user u where guest
                    and not exists (select from blade_session s where s.person = u.id and s.seen_at > now() - interval '30 days')
                    and not exists (select from blade_job j where j.person = u.id and j.state not in ('DONE', 'FAILED'))""");
    }

    // ---- Password Sign-up & Login

    /** Validates and hashes a new password outside any database transaction. */
    public static String hashNewPassword(String password) {
        validatePassword(password);
        return Crypto.hashPassword(password);
    }

    /** Validates signup input before hashing so invalid requests fail without CPU work or a transaction. */
    public static void validateSignupInput(String name, String rawEmail, String password) {
        validateSignupInput(name, rawEmail, password, List.of());
    }

    /** Validates signup input including blocked email domains before hashing. */
    public static void validateSignupInput(String name, String rawEmail, String password, List<String> blockedEmailDomains) {
        var cleanName = name == null ? "" : name.strip();
        if (cleanName.isEmpty()) throw Problems.of("Name is required", Optional.of("name"));
        var email = normalizeEmail(rawEmail);
        checkBlockedEmailDomain(email, blockedEmailDomains);
        validatePassword(password);
    }

    public static SignedIn signup(String name, String rawEmail, String passwordHash, Optional<String> inviteToken,
                           Optional<Principal> currentGuest, boolean online, String signupMode, String twoFactorPolicy,
                           List<String> blockedEmailDomains, Consumer<User> onSignUp) {
        var cleanName = name == null ? "" : name.strip();
        if (cleanName.isEmpty()) throw Problems.of("Name is required", Optional.of("name"));
        var email = normalizeEmail(rawEmail);
        checkBlockedEmailDomain(email, blockedEmailDomains);
        boolean makeAdmin = isFirstHere(online);
        if (!makeAdmin) checkInvite(signupMode, inviteToken);

        if (!Sql.list(Long.class, "select id from blade_user where lower(email) = ?", email).isEmpty()) {
            throw Problems.of("An account with this email already exists", Optional.of("email"));
        }

        long userId;
        if (currentGuest.isPresent() && Bridge.isGuest(currentGuest.get().user)) {
            userId = currentGuest.get().user.id();
            Sql.run("update blade_user set name = ?, email = ?, password_hash = ?, guest = false, admin = ? where id = ? and guest",
                    cleanName, email, passwordHash, makeAdmin, userId);
            Sql.run("delete from blade_session where person = ?", userId);
        } else {
            userId = Sql.list(Long.class,
                    "insert into blade_user(name, email, password_hash, admin) values(?, ?, ?, ?) returning id",
                    cleanName, email, passwordHash, makeAdmin).getFirst();
        }
        Sql.run("insert into blade_login(user_id, login, login_id) values(?, 'password', ?) on conflict do nothing", userId, email);

        var token = Crypto.randomToken(32);
        Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, false)", hash(token), userId);
        var user = Bridge.newUser(userId, cleanName, email, makeAdmin, false, Set.of());
        if (onSignUp != null) onSignUp.accept(user);
        boolean setupReq = requires2faSetup(user, false, twoFactorPolicy);
        return new SignedIn(user, token, false, false, setupReq);
    }

    /** On your own computer the first account is the admin. Online that is whoever opens the link in the log. */
    private static boolean isFirstHere(boolean online) {
        return !online && Sql.list(Long.class, "select id from blade_user where not guest limit 1").isEmpty();
    }

    private static void checkInvite(String signupMode, Optional<String> token) {
        if ("closed".equals(signupMode)) throw Problem.forbidden("Sign-up is closed");
        if (!"invite".equals(signupMode)) return;
        if (token.isEmpty() || token.get().isBlank()) throw Problems.of("Sign-up requires an invite link", Optional.of("invite"));
        int consumed = Sql.run("""
                update blade_link set used_at = now()
                where hash = ? and kind = 'invite' and used_at is null and expires_at > now()""", hash(token.get().strip()));
        if (consumed != 1) throw Problems.of("This invite link is invalid or has already been used", Optional.of("invite"));
    }

    private static void checkInviteAvailable(String signupMode, Optional<String> token) {
        if ("closed".equals(signupMode)) throw Problem.forbidden("Sign-up is closed");
        if (!"invite".equals(signupMode)) return;
        if (token.isEmpty() || token.get().isBlank()) throw Problems.of("Sign-up requires an invite link", Optional.of("invite"));
        var found = Sql.list(Integer.class, """
                select 1 from blade_link
                where hash = ? and kind = 'invite' and used_at is null and expires_at > now()""", hash(token.get().strip()));
        if (found.isEmpty()) throw Problems.of("This invite link is invalid or has already been used", Optional.of("invite"));
    }

    // ---- Email 6-digit OTP & Magic Link Passwordless Login

    /** Applies both per-IP and per-email rate limits before issuing a sign-in code. */
    public static void takeEmailCodeLimit(String rawEmail, String ip) {
        RateLimiter.take(LOGIN_LIMIT, "blade/login/email", Optional.empty(), ip);
        RateLimiter.take(EMAIL_CODE_ADDRESS_LIMIT, "blade/login/email/address", Optional.empty(), hash(cleanEmail(rawEmail)));
    }

    /** Creates a single-use 6-digit OTP + Magic Link row. Only the newest row's code counts; older Magic Links stay valid until used or expired. */
    public static EmailCodeIssued issueEmailCode(String rawEmail, Optional<String> name, Optional<String> invite,
                                                 boolean online, String signupMode, List<String> blockedEmailDomains) {
        var email = normalizeEmail(rawEmail);
        checkBlockedEmailDomain(email, blockedEmailDomains);
        var existing = findUserByEmail(email);
        if (existing.isPresent()) {
            if (existing.get().blocked) throw Problem.forbidden("This account has been blocked");
        } else {
            boolean makeAdmin = isFirstHere(online);
            if (!makeAdmin) checkInviteAvailable(signupMode, invite);
        }
        var code = Crypto.randomDigits(6);
        var linkToken = Crypto.randomToken(32);
        var cleanName = name.map(String::strip).filter(s -> !s.isEmpty());
        var cleanInvite = invite.map(String::strip).filter(s -> !s.isEmpty());
        Sql.run("""
                insert into blade_email_code(email, code_hash, link_hash, name, invite, expires_at)
                values(?, ?, ?, ?, ?, now() + interval '10 minutes')""",
                email, emailCodeHash(email, code), emailLinkHash(linkToken), cleanName, cleanInvite);
        return new EmailCodeIssued(email, code, linkToken);
    }

    /**
     * Verifies either a Magic Link {@code token} or an {@code email + 6-digit code} pair.
     * Returns {@link EmailVerifyOutcome.Rejected} instead of throwing on wrong codes so incremented attempt counts
     * (and invalidation after 5 failed tries) commit atomically inside the caller's write transaction.
     */
    public static EmailVerifyOutcome verifyEmailCode(Optional<String> rawEmail, Optional<String> rawCode, Optional<String> rawToken,
                                                     Optional<Principal> currentGuest, boolean online, String signupMode,
                                                     String twoFactorPolicy, List<String> blockedEmailDomains,
                                                     Crypto crypto, Consumer<User> onSignUp) {
        if (rawToken.isPresent() && !rawToken.get().isBlank()) {
            var token = rawToken.get().strip();
            var matched = Sql.list(EmailLinkRow.class, """
                    update blade_email_code set used_at = now()
                    where link_hash = ? and used_at is null and expires_at > now()
                    returning id, email, name, invite""", emailLinkHash(token)).stream().findFirst();
            if (matched.isEmpty()) {
                return new EmailVerifyOutcome.Rejected("Invalid or expired sign-in link");
            }
            var row = matched.get();
            if (row.invite.isPresent()) {
                Sql.run("update blade_email_code set invite = null where id = ?", row.id);
            }
            Sql.run("delete from blade_limit where action = ? and who = ?", EMAIL_CODE, hash(row.email));
            var signedIn = completeEmailLogin(row.email, row.name, row.invite, currentGuest, online, signupMode,
                    twoFactorPolicy, blockedEmailDomains, crypto, onSignUp);
            return new EmailVerifyOutcome.Accepted(signedIn);
        }

        if (rawEmail.isEmpty() || rawEmail.get().isBlank() || rawCode.isEmpty() || rawCode.get().isBlank()) {
            throw new Problem("Provide either email and code, or a sign-in token");
        }
        var email = normalizeEmail(rawEmail.get());
        var code = rawCode.get().strip();
        var wrong = hash(email);
        int failures = Sql.list(Integer.class, "select count from blade_limit where action = ? and who = ? and since = date_trunc('hour', now())",
                EMAIL_CODE, wrong).stream().findFirst().orElse(0);
        if (failures >= MAX_EMAIL_CODE_FAILURES) {
            throw new Limit.Reached("Too many wrong codes for this email. Use the sign-in link in the email, or try again later.");
        }
        // Only the newest row of the address can match, so retiring or exhausting it never brings back an older code.
        var active = Sql.list(EmailCodeRow.class, """
                select id, email, code_hash, name, invite, attempts
                from blade_email_code
                where id = (select max(id) from blade_email_code where email = ?) and used_at is null and expires_at > now()
                for update""", email).stream().findFirst();
        if (active.isEmpty() || active.get().attempts >= MAX_EMAIL_CODE_ATTEMPTS
                || !Crypto.same(active.get().codeHash, emailCodeHash(email, code))) {
            // Counts the code only: its Magic Link stays valid.
            active.ifPresent(row -> Sql.run("update blade_email_code set attempts = attempts + 1 where id = ?", row.id));
            Sql.run("""
                    insert into blade_limit(action, who, since, count) values(?, ?, date_trunc('hour', now()), 1)
                    on conflict (action, who, since) do update set count = blade_limit.count + 1""", EMAIL_CODE, wrong);
            return new EmailVerifyOutcome.Rejected("Invalid or expired verification code");
        }
        var row = active.get();
        int consumed = Sql.run("""
                update blade_email_code set used_at = now(), invite = null
                where id = ? and used_at is null and expires_at > now() and attempts < ?""",
                row.id, MAX_EMAIL_CODE_ATTEMPTS);
        if (consumed != 1) {
            return new EmailVerifyOutcome.Rejected("Invalid or expired verification code");
        }
        Sql.run("delete from blade_limit where action = ? and who = ?", EMAIL_CODE, wrong);
        var signedIn = completeEmailLogin(row.email, row.name, row.invite, currentGuest, online, signupMode,
                twoFactorPolicy, blockedEmailDomains, crypto, onSignUp);
        return new EmailVerifyOutcome.Accepted(signedIn);
    }

    private static SignedIn completeEmailLogin(String email, Optional<String> storedName, Optional<String> storedInvite,
                                               Optional<Principal> currentGuest, boolean online, String signupMode,
                                               String twoFactorPolicy, List<String> blockedEmailDomains,
                                               Crypto crypto, Consumer<User> onSignUp) {
        var existing = findUserByEmail(email);
        if (existing.isPresent()) {
            var row = existing.get();
            if (row.blocked) throw Problem.forbidden("This account has been blocked");
            if (!row.emailVerified) {
                // Wipe any credentials created before email ownership was proven to prevent pre-registration takeover.
                Sql.run("""
                        update blade_user set email_verified = true, email_verified_at = now(),
                               password_hash = null, totp_secret = null, totp_enabled = false,
                               totp_last_step = null, totp_failures = 0, totp_locked_until = null
                        where id = ?""", row.id);
                Sql.run("delete from blade_session where person = ?", row.id);
                Sql.run("delete from blade_token where person = ?", row.id);
                Sql.run("delete from blade_oauth_token where person = ?", row.id);
                Sql.run("delete from blade_oauth_code where person = ?", row.id);
                Sql.run("delete from blade_recovery_code where person = ?", row.id);
                Sql.run("delete from blade_link where person = ? and kind = 'reset'", row.id);
                Sql.run("delete from blade_login where user_id = ? and login = 'password'", row.id);
                row = row.withClearedUnverifiedCredentials();
            } else {
                Sql.run("update blade_user set email_verified_at = coalesce(email_verified_at, now()) where id = ?", row.id);
            }
            Sql.run("insert into blade_login(user_id, login, login_id) values(?, 'email', ?) on conflict do nothing", row.id, email);
            return completeLogin(row, Optional.empty(), crypto, twoFactorPolicy);
        }
        checkBlockedEmailDomain(email, blockedEmailDomains);
        boolean makeAdmin = isFirstHere(online);
        if (!makeAdmin) checkInvite(signupMode, storedInvite);
        String displayName = storedName.map(String::strip).filter(s -> !s.isEmpty()).orElseGet(() -> defaultNameFromEmail(email));
        long userId;
        if (currentGuest.isPresent() && Bridge.isGuest(currentGuest.get().user)) {
            userId = currentGuest.get().user.id();
            Sql.run("""
                    update blade_user set name = ?, email = ?, email_verified = true, email_verified_at = now(), guest = false, admin = ?
                    where id = ? and guest""", displayName, email, makeAdmin, userId);
            Sql.run("delete from blade_session where person = ?", userId);
        } else {
            userId = Sql.list(Long.class, """
                    insert into blade_user(name, email, admin, email_verified, email_verified_at)
                    values(?, ?, ?, true, now()) returning id""", displayName, email, makeAdmin).getFirst();
        }
        Sql.run("insert into blade_login(user_id, login, login_id) values(?, 'email', ?) on conflict do nothing", userId, email);
        var sessionToken = Crypto.randomToken(32);
        Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, false)", hash(sessionToken), userId);
        var user = Bridge.newUser(userId, displayName, email, makeAdmin, false, Set.of());
        if (onSignUp != null) onSignUp.accept(user);
        boolean setupReq = requires2faSetup(user, false, twoFactorPolicy);
        return new SignedIn(user, sessionToken, false, false, setupReq);
    }

    private static String defaultNameFromEmail(String email) {
        int at = email.indexOf('@');
        var local = at > 0 ? email.substring(0, at).strip() : email;
        return local.isEmpty() ? "User" : local;
    }

    private static String emailCodeHash(String normalizedEmail, String code) {
        return hash("email-code:" + normalizedEmail + ":" + code);
    }

    private static String emailLinkHash(String linkToken) {
        return hash("email-link:" + linkToken);
    }

    /**
     * Counts a try, and says how long it waits: longer the more wrong passwords this account got within the hour. The right one waits too, or
     * the pause would tell which it is. Nothing here depends on whether the account is there.
     */
    public static Duration loginPause(String rawEmail, String ip) {
        RateLimiter.take(LOGIN_LIMIT, "blade/login", Optional.empty(), ip);
        var account = hash(cleanEmail(rawEmail));
        RateLimiter.take(ACCOUNT_LIMIT, ACCOUNT, Optional.empty(), ip + " " + account);
        int failures = Sql.list(Integer.class, "select count from blade_limit where action = ? and who = ? and since = date_trunc('hour', now())",
                ACCOUNT, "wrong:" + account).stream().findFirst().orElse(0);
        if (failures < FREE_FAILURES) return Duration.ZERO;
        var pause = Duration.ofSeconds(1L << Math.min(failures - FREE_FAILURES, 10));
        return pause.compareTo(MAX_PAUSE) < 0 ? pause : MAX_PAUSE;
    }

    /** Reads the stored password hash so PBKDF2 can run after releasing the database connection. */
    public static LoginCandidate findLoginCandidate(String rawEmail, String password) {
        var email = cleanEmail(rawEmail);
        if (email.isEmpty() || password == null || password.isEmpty()) {
            throw new Problem("Email and password are required");
        }
        var found = findUserByEmail(email);
        return new LoginCandidate(email, found.map(UserRow::id), found.flatMap(UserRow::passwordHash).orElse(NOBODY));
    }

    /** Verifies PBKDF2 600k rounds with no database connection held; dummy-hashes missing accounts for constant work. */
    public static boolean verifyLoginPassword(String password, LoginCandidate candidate) {
        return Crypto.verifyPassword(password, candidate.passwordHash()) && candidate.userId().isPresent();
    }

    public static SignedIn finishPasswordLogin(LoginCandidate candidate, boolean passwordValid, Optional<String> code, Crypto crypto, String twoFactorPolicy) {
        var wrong = "wrong:" + hash(candidate.email());
        if (!passwordValid || candidate.userId().isEmpty()) {
            Sql.run("""
                    insert into blade_limit(action, who, since, count) values(?, ?, date_trunc('hour', now()), 1)
                    on conflict (action, who, since) do update set count = blade_limit.count + 1""", ACCOUNT, wrong);
            throw new Unauthorized("Invalid email or password");
        }
        var row = findUserById(candidate.userId().get()).orElseThrow(() -> new Unauthorized("Invalid email or password"));
        if (row.blocked) throw Problem.forbidden("This account has been blocked");
        Sql.run("delete from blade_limit where action = ? and who = ?", ACCOUNT, wrong);
        return completeLogin(row, code, crypto, twoFactorPolicy);
    }

    private static SignedIn completeLogin(UserRow row, Optional<String> code, Crypto crypto, String twoFactorPolicy) {
        var user = row.user();
        var token = Crypto.randomToken(32);
        if (row.totpEnabled) {
            if (code.isPresent() && !code.get().isBlank()) {
                verifySecondFactor(row, code.get(), crypto);
                Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, false)", hash(token), row.id);
                return new SignedIn(user, token, false, true, false);
            }
            Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, true)", hash(token), row.id);
            return new SignedIn(user, token, true, true, false);
        }
        Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, false)", hash(token), row.id);
        boolean setupReq = requires2faSetup(user, false, twoFactorPolicy);
        return new SignedIn(user, token, false, false, setupReq);
    }

    public static User verifyPending2fa(Principal principal, String code, Crypto crypto) {
        if (!principal.pending2fa) throw new Problem("This session is not waiting for two-factor verification");
        var row = findUserById(principal.user.id()).orElseThrow(() -> new Unauthorized("Sign in again"));
        if (row.blocked) throw Problem.forbidden("This account has been blocked");
        verifySecondFactor(row, code, crypto);
        Sql.run("update blade_session set pending_2fa = false, seen_at = now() where hash = ?", principal.sessionHash);
        return row.user();
    }

    private static void verifySecondFactor(UserRow row, String code, Crypto crypto) {
        if (code == null || code.isBlank()) throw Problems.of("Verification code is required", Optional.of("code"));
        var now = Sql.list(Instant.class, "select now()").getFirst();
        if (row.totpLockedUntil.isPresent() && now.isBefore(row.totpLockedUntil.get())) {
            long waitSecs = Math.max(1, Duration.between(now, row.totpLockedUntil.get()).toSeconds());
            throw new Limit.Reached("Too many wrong two-factor codes. Try again in " + waitSecs + " seconds.");
        }
        var secretEnc = row.totpSecret.orElseThrow(() -> new Problem("Two-factor authentication is not configured"));
        var secret = crypto.decrypt(secretEnc).plaintext();
        var lastStep = row.totpLastStep.map(OptionalLong::of).orElseGet(OptionalLong::empty);
        var matchedStep = Totp.verify(secret, code, now, lastStep);
        if (matchedStep.isPresent()) {
            // Atomically advance totp_last_step so two simultaneous replays cannot both pass!
            int updated = Sql.run("""
                    update blade_user set totp_last_step = ?, totp_failures = 0, totp_locked_until = null
                    where id = ? and (totp_last_step is null or totp_last_step < ?)""",
                    matchedStep.getAsLong(), row.id, matchedStep.getAsLong());
            if (updated == 1) return;
        }
        // Check one-time recovery codes
        var normalizedRecovery = code.strip().toUpperCase(Locale.ROOT);
        var recoveryHash = hash(normalizedRecovery);
        int usedRecovery = Sql.run("""
                update blade_recovery_code set used = true
                where id = (select id from blade_recovery_code where person = ? and hash = ? and not used limit 1)
                and not used""", row.id, recoveryHash);
        if (usedRecovery == 1) {
            Sql.run("update blade_user set totp_failures = 0, totp_locked_until = null where id = ?", row.id);
            return;
        }
        // Failed: track consecutive failures; after 5 wrong ones apply exponential backoff
        int failures = row.totpFailures + 1;
        if (failures >= 5) {
            long waitSecs = Math.min(300, 5L * (1L << Math.min(6, failures - 5)));
            Sql.run("update blade_user set totp_failures = ?, totp_locked_until = now() + (? || ' seconds')::interval where id = ?",
                    failures, String.valueOf(waitSecs), row.id);
        } else {
            Sql.run("update blade_user set totp_failures = ? where id = ?", failures, row.id);
        }
        throw new Unauthorized("Invalid two-factor code");
    }

    public static boolean requires2faSetup(User user, boolean totpEnabled, String twoFactorPolicy) {
        if (totpEnabled || Bridge.isGuest(user)) return false;
        return "all".equals(twoFactorPolicy) || ("admin".equals(twoFactorPolicy) && user.admin());
    }

    // ---- 2FA Enrollment

    public static TotpSetup setup2fa(User user, String appName, Crypto crypto) {
        var secret = Totp.generateSecret();
        var enc = crypto.encrypt(secret);
        Sql.run("update blade_user set totp_secret = ?, totp_enabled = false, totp_last_step = null, totp_failures = 0, totp_locked_until = null where id = ?",
                enc, user.id());
        var account = user.email().isEmpty() ? user.name() : user.email();
        return new TotpSetup(secret, Totp.otpauthUri(appName, account, secret));
    }

    public static List<String> enable2fa(User user, String code, Crypto crypto) {
        var row = findUserById(user.id()).orElseThrow(() -> new Problem("User not found"));
        var enc = row.totpSecret.orElseThrow(() -> new Problem("Start two-factor setup first"));
        var secret = crypto.decrypt(enc).plaintext();
        var now = Sql.list(Instant.class, "select now()").getFirst();
        var step = Totp.verify(secret, code, now, OptionalLong.empty());
        if (step.isEmpty()) throw Problems.of("Invalid verification code", Optional.of("code"));
        Sql.run("update blade_user set totp_enabled = true, totp_last_step = ?, totp_failures = 0, totp_locked_until = null where id = ?",
                step.getAsLong(), user.id());
        Sql.run("delete from blade_recovery_code where person = ?", user.id());
        var codes = Totp.generateRecoveryCodes(RECOVERY_CODE_COUNT);
        for (var recovery : codes) {
            Sql.run("insert into blade_recovery_code(person, hash) values(?, ?)", user.id(), hash(recovery));
        }
        return codes;
    }

    public static void disable2fa(User user, CheckedPassword password, String code, Crypto crypto, String twoFactorPolicy) {
        if (requires2faSetup(user, false, twoFactorPolicy)) {
            throw new Problem("Two-factor authentication is required by server policy and cannot be disabled");
        }
        var row = findUserById(user.id()).orElseThrow(() -> new Problem("User not found"));
        requirePassword(row, password, "password", "Current password is wrong");
        if (row.totpEnabled) verifySecondFactor(row, code, crypto);
        Sql.run("update blade_user set totp_enabled = false, totp_secret = null, totp_last_step = null, totp_failures = 0, totp_locked_until = null where id = ?",
                user.id());
        Sql.run("delete from blade_recovery_code where person = ?", user.id());
    }

    // ---- Account Management

    public static void logout(String sessionHash) {
        if (sessionHash != null && !sessionHash.isEmpty()) {
            Sql.run("delete from blade_session where hash = ?", sessionHash);
        }
    }

    public static User updateName(User user, String name) {
        var clean = name == null ? "" : name.strip();
        if (clean.isEmpty()) throw Problems.of("Name is required", Optional.of("name"));
        Sql.run("update blade_user set name = ? where id = ?", clean, user.id());
        return Bridge.newUser(user.id(), clean, user.email(), user.admin(), false, Bridge.userRoles(user));
    }

    /**
     * A password checked before the write transaction, so that PBKDF2 holds no database connection:
     * the hash it was checked against, whether it was right, and the hash of the new password when there is one.
     */
    public record CheckedPassword(Optional<String> seen, boolean right, Optional<String> newHash) {}

    /** Reads the hash in a statement of its own and does the PBKDF2 work after it, outside any transaction. */
    public static CheckedPassword checkPassword(BladeApp app, User user, String password, Optional<String> newPassword) {
        newPassword.ifPresent(Users::validatePassword);
        var seen = app.statement(() -> findUserById(user.id()).orElseThrow(() -> new Problem("User not found")).passwordHash);
        boolean right = seen.isEmpty() || Crypto.verifyPassword(password, seen.get());
        return new CheckedPassword(seen, right, right ? newPassword.map(Crypto::hashPassword) : Optional.empty());
    }

    private static void requirePassword(UserRow row, CheckedPassword checked, String field, String wrong) {
        if (!checked.seen().equals(row.passwordHash)) throw new Problem("The password was changed meanwhile. Try again.");
        if (!checked.right()) throw Problems.of(wrong, Optional.of(field));
    }

    public static void changePassword(Principal principal, CheckedPassword checked) {
        var row = findUserById(principal.user.id()).orElseThrow(() -> new Problem("User not found"));
        requirePassword(row, checked, "currentPassword", "Current password is wrong");
        Sql.run("update blade_user set password_hash = ? where id = ?", checked.newHash().orElseThrow(), principal.user.id());
        // Contract 4: A new password ends all other sessions.
        Sql.run("delete from blade_session where person = ? and hash <> ?", principal.user.id(), principal.sessionHash);
    }

    public static void deleteAccount(User user, CheckedPassword password) {
        var row = findUserById(user.id()).orElseThrow(() -> new Problem("User not found"));
        requirePassword(row, password, "password", "Password is wrong");
        Sql.run("delete from blade_user where id = ?", user.id());
    }

    // ---- Personal API Tokens

    public static CreatedToken createToken(User user, String name) {
        var clean = name == null ? "" : name.strip();
        if (clean.isEmpty()) throw Problems.of("Token name is required", Optional.of("name"));
        if (clean.length() > 80) throw Problems.of("Token name is too long", Optional.of("name"));
        var plain = API_TOKEN_PREFIX + Crypto.randomToken(32);
        var id = Sql.list(Long.class, "insert into blade_token(person, name, hash) values(?, ?, ?) returning id",
                user.id(), clean, hash(plain)).getFirst();
        return new CreatedToken(id, clean, plain);
    }

    public static List<ApiToken> listTokens(User user) {
        return Sql.list(ApiToken.class, "select id, name, created_at, last_used_at from blade_token where person = ? order by id desc", user.id());
    }

    public static boolean deleteToken(User user, long tokenId) {
        return Sql.run("delete from blade_token where id = ? and person = ?", tokenId, user.id()) == 1;
    }

    // ---- Custom Login (OAuth & Direct POST)

    /** The row has a hash of the state together with the secret of the browser, so the state alone, in a link, is worth nothing. */
    public static String createOAuthState(String loginName, String browser, Optional<Long> linkingUserId, String back) {
        return createOAuthState(loginName, browser, linkingUserId, back, Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static String createOAuthState(String loginName, String browser, Optional<Long> linkingUserId, String back, Optional<String> invite) {
        return createOAuthState(loginName, browser, linkingUserId, back, invite, Optional.empty(), Optional.empty());
    }

    public static String createOAuthState(String loginName, String browser, Optional<Long> linkingUserId, String back,
                                          Optional<String> codeVerifier, Optional<String> nonce) {
        return createOAuthState(loginName, browser, linkingUserId, back, Optional.empty(), codeVerifier, nonce);
    }

    public static String createOAuthState(String loginName, String browser, Optional<Long> linkingUserId, String back,
                                          Optional<String> invite, Optional<String> codeVerifier, Optional<String> nonce) {
        var state = Crypto.randomToken(32);
        storeOAuthState(state, loginName, browser, linkingUserId, back, invite, codeVerifier, nonce);
        return state;
    }

    public static void storeOAuthState(String state, String loginName, String browser, Optional<Long> linkingUserId, String back,
                                       Optional<String> invite, Optional<String> codeVerifier, Optional<String> nonce) {
        Sql.run("insert into blade_oauth_state(state, login, person, back, invite, code_verifier, nonce) values(?, ?, ?, ?, ?, ?, ?)",
                hash(state + " " + browser), loginName, linkingUserId, back, invite, codeVerifier, nonce);
    }

    public static Optional<OAuthState> consumeOAuthState(String state, String browser, String loginName) {
        if (state.isBlank() || browser.isBlank()) return Optional.empty();
        return Sql.list(OAuthState.class, """
                delete from blade_oauth_state
                where state = ? and login = ? and created_at > now() - make_interval(mins => ?)
                returning state, login, person, back, invite, code_verifier, nonce""", hash(state + " " + browser), loginName, LOGIN_MINUTES).stream().findFirst();
    }

    public static SignedIn completeCustomLogin(String loginName, Login.Person person, Optional<Long> linkingUserId,
                                        Optional<Principal> currentGuest, Optional<String> inviteToken,
                                        boolean online, String signupMode, String twoFactorPolicy, Crypto crypto,
                                        Consumer<User> onSignUp) {
        var existingUserId = Sql.list(Long.class,
                "select user_id from blade_login where login = ? and login_id = ?", loginName, person.id()).stream().findFirst();

        if (linkingUserId.isPresent()) {
            long targetUserId = linkingUserId.get();
            if (existingUserId.isPresent() && existingUserId.get() != targetUserId) {
                throw new Problem("This " + loginName + " account is already linked to another user");
            }
            Sql.run("insert into blade_login(user_id, login, login_id) values(?, ?, ?) on conflict do nothing",
                    targetUserId, loginName, person.id());
            var row = findUserById(targetUserId).orElseThrow(() -> new Problem("User not found"));
            return completeLogin(row, Optional.empty(), crypto, twoFactorPolicy);
        }

        if (existingUserId.isPresent()) {
            var row = findUserById(existingUserId.get()).orElseThrow(() -> new Unauthorized("Account not found"));
            if (row.blocked) throw Problem.forbidden("This account has been blocked");
            return completeLogin(row, Optional.empty(), crypto, twoFactorPolicy);
        }

        // New user via external Login: never merge by email!
        boolean makeAdmin = isFirstHere(online);
        if (!makeAdmin) checkInvite(signupMode, inviteToken);
        long userId;
        if (currentGuest.isPresent() && Bridge.isGuest(currentGuest.get().user)) {
            userId = currentGuest.get().user.id();
            Sql.run("update blade_user set name = ?, guest = false, admin = ? where id = ? and guest",
                    person.name(), makeAdmin, userId);
            Sql.run("delete from blade_session where person = ?", userId);
        } else {
            userId = Sql.list(Long.class, "insert into blade_user(name, admin) values(?, ?) returning id",
                    person.name(), makeAdmin).getFirst();
        }
        Sql.run("insert into blade_login(user_id, login, login_id) values(?, ?, ?)", userId, loginName, person.id());
        var token = Crypto.randomToken(32);
        Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, false)", hash(token), userId);
        var user = Bridge.newUser(userId, person.name(), "", makeAdmin, false, Set.of());
        if (onSignUp != null) onSignUp.accept(user);
        return new SignedIn(user, token, false, false, requires2faSetup(user, false, twoFactorPolicy));
    }

    // ---- Admin Operations: Users, Roles, Block, Invites, Password Resets, First Online Admin

    public static List<Map<String, Object>> listAllUsers() {
        return Sql.list(UserRow.class, """
                select id, name, email, password_hash, admin, guest, email_verified, blocked, roles, totp_secret, totp_enabled,
                       totp_last_step, totp_failures, totp_locked_until, created_at
                from blade_user where not guest order by id""").stream()
                .map(r -> JsonCodec.object(
                        "id", r.id,
                        "name", r.name,
                        "email", r.email.orElse(""),
                        "admin", r.admin,
                        "blocked", r.blocked,
                        "roles", r.roles == null ? List.of() : r.roles,
                        "totpEnabled", r.totpEnabled,
                        "createdAt", r.createdAt.toString()))
                .toList();
    }

    public static void setRoles(long userId, List<String> roles) {
        var clean = new LinkedHashSet<String>();
        for (var role : roles) {
            if (role == null || !role.matches("[a-zA-Z0-9_-]{1,64}")) {
                throw new Problem("Invalid role name: " + role);
            }
            clean.add(role);
        }
        int updated = Sql.run("update blade_user set roles = ? where id = ? and not guest", List.copyOf(clean), userId);
        if (updated != 1) throw new Problem("There is no user " + userId);
    }

    public static void setBlocked(long userId, boolean blocked, User actor) {
        if (blocked && userId == actor.id()) throw new Problem("You cannot block yourself");
        int updated = Sql.run("update blade_user set blocked = ? where id = ? and not guest", blocked, userId);
        if (updated != 1) throw new Problem("There is no user " + userId);
        if (blocked) {
            // Immediately end all sessions and tokens.
            Sql.run("delete from blade_session where person = ?", userId);
            Sql.run("delete from blade_token where person = ?", userId);
            Sql.run("delete from blade_oauth_token where person = ?", userId);
            Sql.run("delete from blade_oauth_code where person = ?", userId);
        }
    }

    public static String createInviteLink(User admin) {
        var token = Crypto.randomToken(32);
        Sql.run("insert into blade_link(hash, kind, created_by, expires_at) values(?, 'invite', ?, now() + interval '7 days')",
                hash(token), admin.id());
        return token;
    }

    public static String createPasswordResetLink(long userId, User admin) {
        if (findUserById(userId).filter(u -> !u.guest).isEmpty()) throw new Problem("There is no user " + userId);
        var token = Crypto.randomToken(32);
        Sql.run("insert into blade_link(hash, kind, person, created_by, expires_at) values(?, 'reset', ?, ?, now() + interval '24 hours')",
                hash(token), userId, admin.id());
        return token;
    }

    public static void resetPasswordWithLink(String token, String passwordHash) {
        if (token == null || token.isBlank()) throw Problems.of("Reset token is required", Optional.of("token"));
        var rows = Sql.list(LinkRow.class, """
                update blade_link set used_at = now()
                where hash = ? and kind = 'reset' and used_at is null and expires_at > now()
                returning kind, person""", hash(token.strip()));
        if (rows.isEmpty() || rows.getFirst().person.isEmpty()) {
            throw Problems.of("This password reset link is invalid or has already been used", Optional.of("token"));
        }
        long userId = rows.getFirst().person.get();
        // Contract 4: A new password does NOT skip 2FA, and ends all sessions.
        Sql.run("update blade_user set password_hash = ? where id = ?", passwordHash, userId);
        Sql.run("delete from blade_session where person = ?", userId);
    }

    /** Creates a one-time setup link for the first online admin if no admin exists yet. */
    public static Optional<String> ensureFirstAdminLink() {
        boolean hasAdmin = !Sql.list(Long.class, "select id from blade_user where admin and not guest limit 1").isEmpty();
        if (hasAdmin) return Optional.empty();
        var token = Crypto.randomToken(32);
        Sql.run("delete from blade_link where kind = 'first_admin' and used_at is null");
        Sql.run("insert into blade_link(hash, kind, expires_at) values(?, 'first_admin', now() + interval '7 days')", hash(token));
        return Optional.of(token);
    }

    public static SignedIn claimFirstAdmin(String token, String name, String rawEmail, String passwordHash,
                                           String twoFactorPolicy, Consumer<User> onSignUp) {
        if (token == null || token.isBlank()) throw Problems.of("Setup token is required", Optional.of("token"));
        var cleanName = name == null ? "" : name.strip();
        if (cleanName.isEmpty()) throw Problems.of("Name is required", Optional.of("name"));
        var email = normalizeEmail(rawEmail);

        int consumed = Sql.run("""
                update blade_link set used_at = now()
                where hash = ? and kind = 'first_admin' and used_at is null and expires_at > now()
                  and not exists (select from blade_user where admin and not guest)""", hash(token.strip()));
        if (consumed != 1) {
            throw new Problem("This admin setup link is invalid, expired, or an admin already exists");
        }
        if (!Sql.list(Long.class, "select id from blade_user where lower(email) = ?", email).isEmpty()) {
            throw Problems.of("An account with this email already exists", Optional.of("email"));
        }
        long userId = Sql.list(Long.class,
                "insert into blade_user(name, email, password_hash, admin) values(?, ?, ?, true) returning id",
                cleanName, email, passwordHash).getFirst();
        Sql.run("insert into blade_login(user_id, login, login_id) values(?, 'password', ?) on conflict do nothing", userId, email);
        var session = Crypto.randomToken(32);
        Sql.run("insert into blade_session(hash, person, pending_2fa) values(?, ?, false)", hash(session), userId);
        var user = Bridge.newUser(userId, cleanName, email, true, false, Set.of());
        if (onSignUp != null) onSignUp.accept(user);
        return new SignedIn(user, session, false, false, requires2faSetup(user, false, twoFactorPolicy));
    }

    // ---- Helpers & Exceptions

    public static final class Unauthorized extends RuntimeException {
        public Unauthorized(String message) { super(message); }
    }


    private static Optional<UserRow> findUserByEmail(String email) {
        return Sql.list(UserRow.class, """
                select id, name, email, password_hash, admin, guest, email_verified, blocked, roles, totp_secret, totp_enabled,
                       totp_last_step, totp_failures, totp_locked_until, created_at
                from blade_user where lower(email) = ? and not guest""", email).stream().findFirst();
    }

    private static Optional<UserRow> findUserById(long id) {
        return Sql.list(UserRow.class, """
                select id, name, email, password_hash, admin, guest, email_verified, blocked, roles, totp_secret, totp_enabled,
                       totp_last_step, totp_failures, totp_locked_until, created_at
                from blade_user where id = ?""", id).stream().findFirst();
    }

    private static String cleanEmail(String rawEmail) {
        return rawEmail == null ? "" : rawEmail.strip().toLowerCase(Locale.ROOT);
    }

    private static String normalizeEmail(String rawEmail) {
        var email = cleanEmail(rawEmail);
        if (email.isEmpty() || !email.contains("@") || email.startsWith("@") || email.endsWith("@") || email.length() > 254) {
            throw Problems.of("Enter a valid email address", Optional.of("email"));
        }
        return email;
    }

    private static void checkBlockedEmailDomain(String normalizedEmail, List<String> blockedEmailDomains) {
        if (blockedEmailDomains == null || blockedEmailDomains.isEmpty()) return;
        var domain = normalizedEmail.substring(normalizedEmail.lastIndexOf('@') + 1);
        for (var raw : blockedEmailDomains) {
            var blocked = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
            while (blocked.startsWith(".") || blocked.startsWith("@")) blocked = blocked.substring(1);
            while (blocked.endsWith(".")) blocked = blocked.substring(0, blocked.length() - 1);
            if (!blocked.isEmpty() && (domain.equals(blocked) || domain.endsWith("." + blocked))) {
                throw Problem.at("email", "Email addresses from this domain are not allowed");
            }
        }
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw Problems.of("Password must be at least " + MIN_PASSWORD_LENGTH + " characters", Optional.of("password"));
        }
    }

    /** The token is random, so a plain SHA-256 hash is enough. */
    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every Java has SHA-256", e);
        }
    }

    public static Map<String, Object> toJson(User user, boolean totpEnabled, boolean totpSetupRequired) {
        var obj = JsonCodec.object(
                "id", user.id(),
                "name", user.name(),
                "email", user.email(),
                "admin", user.admin(),
                "roles", List.copyOf(Bridge.userRoles(user)),
                "totpEnabled", totpEnabled);
        if (totpSetupRequired) obj.put("totpSetupRequired", true);
        return obj;
    }

    public static String print(User user) {
        return JsonCodec.print(JsonCodec.object(
                "id", user.id(),
                "name", user.name(),
                "email", user.email(),
                "admin", user.admin(),
                "guest", Bridge.isGuest(user),
                "roles", List.copyOf(Bridge.userRoles(user))));
    }

    @SuppressWarnings("unchecked")
    public static User parse(String json) {
        Map<String, Object> user = JsonCodec.parseObject(json);
        Set<String> roles = user.get("roles") instanceof List<?> list
                ? list.stream().map(Object::toString).collect(java.util.stream.Collectors.toSet())
                : Set.of();
        return Bridge.newUser(((Number) user.get("id")).longValue(), (String) user.get("name"), (String) user.get("email"), (Boolean) user.get("admin"),
                Boolean.TRUE.equals(user.get("guest")), roles);
    }
}
