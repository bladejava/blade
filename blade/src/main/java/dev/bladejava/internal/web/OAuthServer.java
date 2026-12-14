package dev.bladejava.internal.web;

import com.nimbusds.oauth2.sdk.AuthorizationCode;
import com.nimbusds.oauth2.sdk.AuthorizationErrorResponse;
import com.nimbusds.oauth2.sdk.AuthorizationRequest;
import com.nimbusds.oauth2.sdk.AuthorizationSuccessResponse;
import com.nimbusds.oauth2.sdk.ErrorObject;
import com.nimbusds.oauth2.sdk.GrantType;
import com.nimbusds.oauth2.sdk.ParseException;
import com.nimbusds.oauth2.sdk.ResponseMode;
import com.nimbusds.oauth2.sdk.ResponseType;
import com.nimbusds.oauth2.sdk.Scope;
import com.nimbusds.oauth2.sdk.as.AuthorizationServerMetadata;
import com.nimbusds.oauth2.sdk.auth.ClientAuthenticationMethod;
import com.nimbusds.oauth2.sdk.client.ClientMetadata;
import com.nimbusds.oauth2.sdk.id.Issuer;
import com.nimbusds.oauth2.sdk.id.State;
import com.nimbusds.oauth2.sdk.pkce.CodeChallenge;
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod;
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier;
import com.nimbusds.oauth2.sdk.util.JSONObjectUtils;
import com.sun.net.httpserver.HttpExchange;
import dev.bladejava.Problem;
import dev.bladejava.User;
import dev.bladejava.internal.data.RateLimiter;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.Bridge;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Limit;
import dev.bladejava.internal.run.BladeApp;
import dev.bladejava.internal.run.Users;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP OAuth 2.1 authorization server (Contract §13):
 * discovery metadata, dynamic client registration, SSRF-safe Client ID Metadata Documents (CIMD),
 * browser consent with callback domain display, mandatory PKCE S256 token exchange, revocation,
 * and authorized app management.
 * All Nimbus SDK usage is isolated in {@link Nimbus} so startup does not load Nimbus classes eagerly.
 */
public final class OAuthServer {
    public static final int MAX_METADATA_BYTES = 64 * 1024;
    private static final int MAX_FORM_BODY = 16 * 1024;
    private static final int MAX_REDIRECT_URIS = 10;
    private static final int TOKEN_LIFETIME_SECONDS = 30 * 24 * 3600;
    private static final String CONSENT_STATE_KIND = "mcp_oauth_consent";
    private static final Limit REGISTER_LIMIT = Limit.parse("30/hour");
    private static final Limit TOKEN_LIMIT = Limit.parse("60/minute");
    private static final Limit CIMD_LIMIT = Limit.parse("20/minute");
    private static final Duration CIMD_TTL = Duration.ofMinutes(5);
    private static final Set<String> FORBIDDEN_SCHEMES = Set.of("javascript", "data", "file", "vbscript", "blob", "about");
    private static final String CONSENT_CSP = "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'";

    public record ResolvedClient(String clientId, String name, List<String> redirectUris) {}

    private record ClientRow(String clientId, String name, List<String> redirectUris) {}

    private record CodeRow(String hash, String clientId, String clientName, String redirectUri, long person,
                           String codeChallenge, String scope) {}

    private record AppRow(long id, String clientId, String clientName, String scope,
                          Instant createdAt, Optional<Instant> lastUsedAt, Instant expiresAt) {}

    private record CachedClient(ResolvedClient client, Instant expiresAt) {}

    private final BladeApp blade;
    private final Http http;
    private final ConcurrentHashMap<String, CachedClient> cimdCache = new ConcurrentHashMap<>();
    private volatile HttpClient cimdHttp;

    public OAuthServer(BladeApp blade, Http http) {
        this.blade = blade;
        this.http = http;
    }

    public void close() {
        var client = cimdHttp;
        if (client != null) client.close();
    }

    private HttpClient cimdClient() {
        var client = cimdHttp;
        if (client != null) return client;
        synchronized (this) {
            if (cimdHttp == null) {
                cimdHttp = HttpClient.newBuilder()
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();
            }
            return cimdHttp;
        }
    }

    /** Returns a Reply if the path belongs to MCP OAuth 2.1, or null if Http should route normally. */
    public Http.Reply tryRoute(HttpExchange exchange, String path) throws Exception {
        if (path.equals("/.well-known/oauth-protected-resource") || path.equals("/.well-known/oauth-protected-resource/mcp")) {
            return protectedResourceMetadata(exchange);
        }
        if (path.equals("/.well-known/oauth-authorization-server")) {
            return authorizationServerMetadata(exchange);
        }
        if (path.equals("/oauth/register")) {
            return registerClient(exchange);
        }
        if (path.equals("/oauth/authorize")) {
            return authorize(exchange);
        }
        if (path.equals("/oauth/token")) {
            return token(exchange);
        }
        if (path.equals("/oauth/revoke")) {
            return revoke(exchange);
        }
        return null;
    }

    public Http.Reply routeAuthorizedApps(HttpExchange exchange, String sub) throws Exception {
        if (sub.equals("oauth/apps")) {
            Http.requireMethod(exchange, "GET");
            var principal = requireInPerson(exchange, false);
            var rows = blade.statement(() -> Sql.list(AppRow.class, """
                    select id, client_id, client_name, scope, created_at, last_used_at, expires_at
                    from blade_oauth_token
                    where person = ? and revoked_at is null and expires_at > now()
                    order by id desc""", principal.user().id()));
            var apps = rows.stream().map(r -> {
                var obj = JsonCodec.object(
                        "id", r.id,
                        "clientId", r.clientId,
                        "name", r.clientName,
                        "scope", r.scope,
                        "createdAt", r.createdAt.toString(),
                        "expiresAt", r.expiresAt.toString());
                r.lastUsedAt.ifPresent(at -> obj.put("lastUsedAt", at.toString()));
                return obj;
            }).toList();
            return Http.Reply.json(200, JsonCodec.object("apps", apps));
        }
        if (sub.startsWith("oauth/apps/")) {
            var rest = sub.substring("oauth/apps/".length());
            String idPart;
            if (exchange.getRequestMethod().equals("POST") && rest.endsWith("/revoke")) {
                idPart = rest.substring(0, rest.length() - "/revoke".length());
            } else if (exchange.getRequestMethod().equals("DELETE") && !rest.contains("/")) {
                idPart = rest;
            } else {
                throw new Http.Refused(405, "Use POST /api/blade/oauth/apps/{id}/revoke or DELETE /api/blade/oauth/apps/{id}");
            }
            long id;
            try {
                id = Long.parseLong(idPart);
            } catch (NumberFormatException e) {
                throw new Http.Refused(404, "There is no authorized app '" + idPart + "'");
            }
            var principal = requireInPerson(exchange, true);
            int revoked = blade.writeTx("blade/oauth/revoke-app", Optional.of(principal.user()), () ->
                    Sql.run("update blade_oauth_token set revoked_at = now() where id = ? and person = ? and revoked_at is null",
                            id, principal.user().id()));
            if (revoked == 0) throw new Http.Refused(404, "There is no active authorized app " + id);
            return Http.Reply.empty(204);
        }
        return null;
    }

    public String wwwAuthenticate(HttpExchange exchange) {
        return "Bearer resource_metadata=\"" + http.ownOrigin(exchange) + "/.well-known/oauth-protected-resource\"";
    }

    // ---- Discovery Endpoints

    private Http.Reply protectedResourceMetadata(HttpExchange exchange) throws Exception {
        Http.requireMethod(exchange, "GET");
        var origin = http.ownOrigin(exchange);
        return Http.Reply.json(200, JsonCodec.object(
                "resource", origin + "/mcp",
                "authorization_servers", List.of(origin),
                "bearer_methods_supported", List.of("header"),
                "scopes_supported", List.of("mcp")));
    }

    private Http.Reply authorizationServerMetadata(HttpExchange exchange) throws Exception {
        Http.requireMethod(exchange, "GET");
        var origin = http.ownOrigin(exchange);
        return Http.Reply.text(200, "application/json", Nimbus.authorizationServerMetadataJson(origin));
    }

    // ---- Dynamic Client Registration (RFC 7591)

    private Http.Reply registerClient(HttpExchange exchange) throws Exception {
        Http.requireMethod(exchange, "POST");
        var clientIp = http.ip(exchange);
        try {
            blade.statement(() -> {
                RateLimiter.take(REGISTER_LIMIT, "blade/oauth/register", Optional.empty(), clientIp);
                return null;
            });
        } catch (Limit.Reached e) {
            return oauthError(429, "invalid_client_metadata", e.getMessage());
        }
        String raw = Http.jsonBody(exchange, MAX_METADATA_BYTES);
        ResolvedClient parsed;
        try {
            parsed = Nimbus.parseDynamicRegistration(raw, blade.online);
        } catch (Problem e) {
            return oauthError(400, "invalid_client_metadata", e.getMessage());
        }
        String clientId = "blade_cid_" + Crypto.randomToken(24);
        Instant now = Instant.now();
        blade.writeTx("blade/oauth/register", Optional.empty(), () -> {
            Sql.run("insert into blade_oauth_client(client_id, name, redirect_uris) values(?, ?, ?)",
                    clientId, parsed.name, parsed.redirectUris);
            return null;
        });
        return new Http.Reply(201, "application/json",
                JsonCodec.print(JsonCodec.object(
                        "client_id", clientId,
                        "client_id_issued_at", now.getEpochSecond(),
                        "client_name", parsed.name,
                        "redirect_uris", parsed.redirectUris,
                        "grant_types", List.of("authorization_code"),
                        "response_types", List.of("code"),
                        "token_endpoint_auth_method", "none")).getBytes(StandardCharsets.UTF_8),
                Map.of("Cache-Control", "no-store"), null);
    }

    // ---- Authorization Endpoint (GET consent + POST decision)

    private Http.Reply authorize(HttpExchange exchange) throws Exception {
        if (exchange.getRequestMethod().equals("GET")) return authorizeGet(exchange);
        if (exchange.getRequestMethod().equals("POST")) return authorizePost(exchange);
        exchange.getResponseHeaders().set("Allow", "GET, POST");
        throw new Http.Refused(405, "Use GET or POST here");
    }

    private Http.Reply authorizeGet(HttpExchange exchange) throws Exception {
        if (exchange.getRequestHeaders().getFirst("Authorization") != null) {
            throw new Http.Refused(403, "Only a user signed in through a browser can authorize an application");
        }
        var queryMap = Http.query(exchange.getRequestURI().getRawQuery());
        var origin = http.ownOrigin(exchange);

        // Parse & validate client + redirect_uri FIRST — never redirect to an unverified redirect_uri!
        Nimbus.ParsedAuthRequest req;
        try {
            req = Nimbus.parseAuthorizationRequest(origin, queryMap);
        } catch (Problem e) {
            return oauthError(400, "invalid_request", e.getMessage());
        }

        ResolvedClient client;
        try {
            client = resolveClient(req.clientId, http.ip(exchange));
        } catch (Limit.Reached e) {
            return oauthError(429, "temporarily_unavailable", e.getMessage());
        } catch (Problem e) {
            return oauthError(400, "invalid_client", e.getMessage());
        }

        if (req.redirectUri == null || !client.redirectUris.contains(req.redirectUri)) {
            return oauthError(400, "invalid_request", "redirect_uri is missing or does not match a registered URI for this client");
        }
        if (!"code".equals(req.responseType)) {
            return oauthRedirectError(req.redirectUri, "unsupported_response_type", "Only response_type=code is supported", req.state, origin);
        }
        if (req.codeChallenge == null || req.codeChallenge.isBlank() || !"S256".equals(req.codeChallengeMethod)) {
            return oauthError(400, "invalid_request", "PKCE with code_challenge_method=S256 is required");
        }

        // Must be signed in via browser session cookie.
        var sessionCookie = Http.cookie(exchange);
        var principal = sessionCookie.flatMap(c -> blade.statement(() -> Users.findSession(c, Users.AuthKind.COOKIE)));
        if (principal.isEmpty() || Bridge.isGuest(principal.get().user())) {
            String fullTarget = exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() != null ? "?" + exchange.getRequestURI().getRawQuery() : "");
            return Http.Reply.redirect("/blade/login?next=" + URLEncoder.encode(fullTarget, StandardCharsets.UTF_8));
        }
        if (principal.get().pending2fa()) {
            return Http.Reply.redirect("/blade/login?step=2fa");
        }
        http.checkTwoFactorSetUp(principal.get());

        // Store the verified authorization request server-side behind a browser-bound one-time CSRF token.
        var browser = Http.cookie(exchange, Http.BROWSER_COOKIE).orElseGet(() -> Crypto.randomToken(32));
        http.setCookie(exchange, Http.BROWSER_COOKIE, browser, Users.LOGIN_MINUTES * 60);
        String frozen = JsonCodec.print(JsonCodec.object(
                "clientId", client.clientId,
                "clientName", client.name,
                "redirectUri", req.redirectUri,
                "codeChallenge", req.codeChallenge,
                "state", req.state == null ? "" : req.state,
                "scope", req.scope == null || req.scope.isBlank() ? "mcp" : req.scope));
        String csrf = blade.statement(() -> Users.createOAuthState(
                CONSENT_STATE_KIND, browser, Optional.of(principal.get().user().id()), frozen));

        String html = renderConsentHtml(blade.name, principal.get().user(), client.name, req.redirectUri, csrf);
        return new Http.Reply(200, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8),
                Map.of("Cache-Control", "no-store"), CONSENT_CSP);
    }

    private Http.Reply authorizePost(HttpExchange exchange) throws Exception {
        if (exchange.getRequestHeaders().getFirst("Authorization") != null) {
            throw new Http.Refused(403, "Only a user signed in through a browser can authorize an application");
        }
        http.checkCookieOrigin(exchange, true);
        var sessionCookie = Http.cookie(exchange);
        var principal = sessionCookie.flatMap(c -> blade.statement(() -> Users.findSession(c, Users.AuthKind.COOKIE)))
                .filter(p -> !Bridge.isGuest(p.user()) && !p.pending2fa())
                .orElseThrow(() -> new Http.Refused(401, "Sign in first"));
        http.checkTwoFactorSetUp(principal);

        String contentType = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")).split(";")[0].strip();
        if (!contentType.equalsIgnoreCase("application/x-www-form-urlencoded")) {
            throw new Http.Refused(415, "Submit the consent form with application/x-www-form-urlencoded");
        }
        var form = Http.query(Http.body(exchange, MAX_FORM_BODY));
        String csrf = firstParam(form, "csrf");
        String decision = firstParam(form, "decision");
        String browser = Http.cookie(exchange, Http.BROWSER_COOKIE).orElse("");

        var consumed = blade.statement(() -> Users.consumeOAuthState(csrf, browser, CONSENT_STATE_KIND))
                .orElseThrow(() -> new Http.Refused(403, "This authorization request expired or was started in another browser. Try again."));
        if (consumed.person().isEmpty() || consumed.person().get() != principal.user().id()) {
            throw new Http.Refused(403, "You are no longer signed in as the user who started this authorization.");
        }

        var frozen = JsonCodec.parseObject(consumed.back());
        String clientId = String.valueOf(frozen.get("clientId"));
        String clientName = String.valueOf(frozen.get("clientName"));
        String redirectUri = String.valueOf(frozen.get("redirectUri"));
        String codeChallenge = String.valueOf(frozen.get("codeChallenge"));
        String state = String.valueOf(frozen.getOrDefault("state", ""));
        String scope = String.valueOf(frozen.getOrDefault("scope", "mcp"));
        var origin = http.ownOrigin(exchange);

        if (!"allow".equalsIgnoreCase(decision)) {
            return oauthRedirectError(redirectUri, "access_denied", "The user denied the authorization request", state.isEmpty() ? null : state, origin);
        }

        String rawCode = Crypto.randomToken(32);
        blade.writeTx("blade/oauth/code", Optional.of(principal.user()), () -> {
            Sql.run("""
                    insert into blade_oauth_code(hash, client_id, client_name, redirect_uri, person, code_challenge, scope, expires_at)
                    values(?, ?, ?, ?, ?, ?, ?, now() + interval '5 minutes')""",
                    Users.hash(rawCode), clientId, clientName, redirectUri, principal.user().id(), codeChallenge, scope);
            return null;
        });

        String location = Nimbus.buildSuccessRedirect(redirectUri, rawCode, state.isEmpty() ? null : state, origin);
        return Http.Reply.redirect(location);
    }

    // ---- Token Endpoint (POST /oauth/token)

    private Http.Reply token(HttpExchange exchange) throws Exception {
        Http.requireMethod(exchange, "POST");
        var clientIp = http.ip(exchange);
        try {
            blade.statement(() -> {
                RateLimiter.take(TOKEN_LIMIT, "blade/oauth/token", Optional.empty(), clientIp);
                return null;
            });
        } catch (Limit.Reached e) {
            return oauthError(429, "invalid_request", e.getMessage());
        }
        String contentType = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")).split(";")[0].strip();
        if (!contentType.equalsIgnoreCase("application/x-www-form-urlencoded")) {
            return oauthError(400, "invalid_request", "Token requests must use application/x-www-form-urlencoded");
        }
        var form = Http.query(Http.body(exchange, MAX_FORM_BODY));
        String grantType = firstParam(form, "grant_type");
        if (!"authorization_code".equals(grantType)) {
            return oauthError(400, "unsupported_grant_type", "Only grant_type=authorization_code is supported");
        }
        String code = firstParam(form, "code");
        String clientId = firstParam(form, "client_id");
        String redirectUri = firstParam(form, "redirect_uri");
        String codeVerifier = firstParam(form, "code_verifier");
        if (code.isBlank() || clientId.isBlank() || redirectUri.isBlank() || codeVerifier.isBlank()) {
            return oauthError(400, "invalid_request", "code, client_id, redirect_uri, and code_verifier are required");
        }

        // Atomically consume the authorization code so it can never be replayed.
        Optional<CodeRow> consumed = blade.writeTx("blade/oauth/consume-code", Optional.empty(), () ->
                Sql.list(CodeRow.class, """
                        delete from blade_oauth_code
                        where hash = ? and expires_at > now()
                        returning hash, client_id, client_name, redirect_uri, person, code_challenge, scope""",
                        Users.hash(code)).stream().findFirst());

        if (consumed.isEmpty()) {
            return oauthError(400, "invalid_grant", "Authorization code is invalid, expired, or already used");
        }
        var row = consumed.get();
        if (!Crypto.same(row.clientId, clientId) || !Crypto.same(row.redirectUri, redirectUri)) {
            return oauthError(400, "invalid_grant", "client_id or redirect_uri does not match the authorization request");
        }
        if (!Nimbus.verifyPkceS256(codeVerifier, row.codeChallenge)) {
            return oauthError(400, "invalid_grant", "PKCE code_verifier does not match code_challenge");
        }

        // Verify user is still active and not blocked before issuing token.
        boolean active = blade.statement(() -> !Sql.list(Long.class,
                "select id from blade_user where id = ? and not blocked and not guest", row.person).isEmpty());
        if (!active) {
            return oauthError(400, "invalid_grant", "Account is no longer active");
        }

        String accessToken = Users.OAUTH_TOKEN_PREFIX + Crypto.randomToken(32);
        String scope = row.scope == null || row.scope.isBlank() ? "mcp" : row.scope;
        blade.writeTx("blade/oauth/token", Optional.empty(), () -> {
            Sql.run("""
                    insert into blade_oauth_token(person, client_id, client_name, hash, scope, expires_at)
                    values(?, ?, ?, ?, ?, now() + make_interval(secs => ?))""",
                    row.person, row.clientId, row.clientName, Users.hash(accessToken), scope, TOKEN_LIFETIME_SECONDS);
            return null;
        });

        return new Http.Reply(200, "application/json",
                JsonCodec.print(JsonCodec.object(
                        "access_token", accessToken,
                        "token_type", "Bearer",
                        "expires_in", TOKEN_LIFETIME_SECONDS,
                        "scope", scope)).getBytes(StandardCharsets.UTF_8),
                Map.of("Cache-Control", "no-store", "Pragma", "no-cache"), null);
    }

    // ---- Revocation Endpoint (RFC 7009)

    private Http.Reply revoke(HttpExchange exchange) throws Exception {
        Http.requireMethod(exchange, "POST");
        String contentType = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")).split(";")[0].strip();
        if (!contentType.equalsIgnoreCase("application/x-www-form-urlencoded")) {
            return oauthError(400, "invalid_request", "Revocation requests must use application/x-www-form-urlencoded");
        }
        var form = Http.query(Http.body(exchange, MAX_FORM_BODY));
        String token = firstParam(form, "token");
        if (!token.isBlank() && token.startsWith(Users.OAUTH_TOKEN_PREFIX)) {
            blade.writeTx("blade/oauth/revoke", Optional.empty(), () -> {
                Sql.run("update blade_oauth_token set revoked_at = now() where hash = ? and revoked_at is null", Users.hash(token));
                return null;
            });
        }
        return Http.Reply.empty(200);
    }

    // ---- Client Resolution (Registered DB client or SSRF-protected CIMD)

    private ResolvedClient resolveClient(String clientId, String clientIp) {
        if (clientId == null || clientId.isBlank()) {
            throw new Problem("client_id is required");
        }
        if (looksLikeUrl(clientId)) {
            return resolveMetadataDocument(clientId, clientIp);
        }
        var row = blade.statement(() -> Sql.list(ClientRow.class,
                "select client_id, name, redirect_uris from blade_oauth_client where client_id = ?", clientId).stream().findFirst());
        if (row.isEmpty()) {
            throw new Problem("Unknown client_id");
        }
        return new ResolvedClient(row.get().clientId, row.get().name, row.get().redirectUris);
    }

    private ResolvedClient resolveMetadataDocument(String clientIdUrl, String clientIp) {
        var now = Instant.now();
        var cached = cimdCache.get(clientIdUrl);
        if (cached != null && now.isBefore(cached.expiresAt)) {
            return cached.client;
        }
        blade.statement(() -> {
            RateLimiter.take(CIMD_LIMIT, "blade/oauth/cimd", Optional.empty(), clientIp);
            return null;
        });
        URI uri = validateMetadataUrl(clientIdUrl);
        byte[] bytes = fetchMetadataDocument(uri);
        var resolved = parseMetadataDocument(clientIdUrl, bytes, blade.online);
        if (cimdCache.size() >= 64) cimdCache.clear();
        cimdCache.put(clientIdUrl, new CachedClient(resolved, now.plus(CIMD_TTL)));
        return resolved;
    }

    /**
     * Validates a Client ID Metadata Document URL strictly against SSRF:
     * HTTPS only, non-empty path, no userinfo/fragment, and every resolved DNS address must be publicly routable.
     */
    public static URI validateMetadataUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > 2048) {
            throw new Problem("Invalid client_id URL");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl);
        } catch (IllegalArgumentException e) {
            throw new Problem("Invalid client_id URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new Problem("Client ID Metadata Document URL must use https://");
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new Problem("Client ID Metadata Document URL must not contain userinfo or a fragment");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new Problem("Client ID Metadata Document URL is missing a host");
        }
        String path = uri.getPath();
        if (path == null || path.isEmpty() || path.equals("/")) {
            throw new Problem("Client ID Metadata Document URL must include a path");
        }
        if (host.equalsIgnoreCase("localhost") || host.toLowerCase(Locale.ROOT).endsWith(".localhost")
                || host.toLowerCase(Locale.ROOT).endsWith(".local")
                || host.toLowerCase(Locale.ROOT).endsWith(".internal")) {
            throw new Problem("Client ID Metadata Document URL must point to a public address");
        }
        requirePublicHost(host);
        return uri;
    }

    /** Looks up a CIMD host. Tests swap it to play a DNS server that rebinds. */
    public interface Resolver {
        InetAddress[] lookup(String host) throws UnknownHostException;
    }

    public static volatile Resolver resolver = InetAddress::getAllByName;

    private static void requirePublicHost(String host) {
        InetAddress[] addresses;
        try {
            addresses = resolver.lookup(host);
        } catch (UnknownHostException e) {
            throw new Problem("Could not resolve host for client_id URL");
        }
        if (addresses.length == 0) {
            throw new Problem("Could not resolve host for client_id URL");
        }
        for (var addr : addresses) {
            if (!isPublicAddress(addr)) {
                throw new Problem("Client ID Metadata Document URL must resolve only to public IP addresses");
            }
        }
    }

    public static boolean isPublicAddress(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return false;
        }
        byte[] raw = addr.getAddress();
        if (addr instanceof Inet4Address && raw.length == 4) {
            return isPublicIpv4(raw);
        }
        if (addr instanceof Inet6Address && raw.length == 16) {
            // IPv4-mapped (::ffff:0:0/96) or IPv4-compatible (::/96)
            boolean prefixZero = true;
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) { prefixZero = false; break; }
            }
            if (prefixZero && ((raw[10] == (byte) 0xff && raw[11] == (byte) 0xff) || (raw[10] == 0 && raw[11] == 0))) {
                return isPublicIpv4(new byte[] {raw[12], raw[13], raw[14], raw[15]});
            }
            int b0 = raw[0] & 0xff;
            int b1 = raw[1] & 0xff;
            // Unique Local Address fc00::/7
            if ((b0 & 0xfe) == 0xfc) return false;
            // Link-local fe80::/10
            if (b0 == 0xfe && (b1 & 0xc0) == 0x80) return false;
            // Documentation 2001:db8::/32
            if (b0 == 0x20 && b1 == 0x01 && (raw[2] & 0xff) == 0x0d && (raw[3] & 0xff) == 0xb8) return false;
            // NAT64 well-known prefix 64:ff9b::/96
            if (b0 == 0x00 && b1 == 0x64 && (raw[2] & 0xff) == 0xff && (raw[3] & 0xff) == 0x9b) return false;
            return true;
        }
        return false;
    }

    private static boolean isPublicIpv4(byte[] b) {
        int b0 = b[0] & 0xff;
        int b1 = b[1] & 0xff;
        int b2 = b[2] & 0xff;
        if (b0 == 0) return false;                           // 0.0.0.0/8
        if (b0 == 10) return false;                          // 10.0.0.0/8
        if (b0 == 100 && (b1 & 0xc0) == 64) return false;    // 100.64.0.0/10 (CGNAT)
        if (b0 == 127) return false;                         // 127.0.0.0/8
        if (b0 == 169 && b1 == 254) return false;            // 169.254.0.0/16 (link-local / cloud metadata)
        if (b0 == 172 && b1 >= 16 && b1 <= 31) return false; // 172.16.0.0/12
        if (b0 == 192 && b1 == 0 && b2 == 0) return false;   // 192.0.0.0/24
        if (b0 == 192 && b1 == 0 && b2 == 2) return false;   // 192.0.2.0/24
        if (b0 == 192 && b1 == 168) return false;            // 192.168.0.0/16
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return false; // 198.18.0.0/15
        if (b0 == 198 && b1 == 51 && b2 == 100) return false; // 198.51.100.0/24
        if (b0 == 203 && b1 == 0 && b2 == 113) return false; // 203.0.113.0/24
        if (b0 >= 224) return false;                         // multicast & reserved 224.0.0.0/4+
        return true;
    }

    private byte[] fetchMetadataDocument(URI uri) {
        // The host may answer a public address for validation and a private one now (DNS rebinding), so look it up again.
        // HttpClient's own lookup a moment later reads the JVM DNS cache this lookup just filled. Redirects are never followed.
        // shortcut: with networkaddress.cache.ttl=0 HttpClient looks up once more unchecked; pin the socket to the checked address if Blade must support that.
        requirePublicHost(uri.getHost());
        var req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> resp = cimdClient().send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = resp.body()) {
                if (resp.statusCode() != 200) {
                    throw new Problem("Client ID Metadata Document returned HTTP " + resp.statusCode());
                }
                byte[] bytes = in.readNBytes(MAX_METADATA_BYTES + 1);
                if (bytes.length > MAX_METADATA_BYTES) {
                    throw new Problem("Client ID Metadata Document exceeds 64 KB limit");
                }
                return bytes;
            }
        } catch (Problem e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Problem("Interrupted while fetching Client ID Metadata Document");
        } catch (IOException e) {
            throw new Problem("Could not fetch Client ID Metadata Document: " + e.getMessage());
        }
    }

    public static ResolvedClient parseMetadataDocument(String expectedClientId, byte[] body, boolean online) {
        if (body == null || body.length == 0) {
            throw new Problem("Client ID Metadata Document is empty");
        }
        if (body.length > MAX_METADATA_BYTES) {
            throw new Problem("Client ID Metadata Document exceeds 64 KB limit");
        }
        return Nimbus.parseClientMetadataDocument(expectedClientId, new String(body, StandardCharsets.UTF_8), online);
    }

    private static boolean looksLikeUrl(String clientId) {
        var lower = clientId.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") || lower.contains("://");
    }

    private static String validateRedirectUri(URI uri, boolean online) {
        if (uri == null || !uri.isAbsolute()) {
            throw new Problem("redirect_uri must be an absolute URI");
        }
        if (uri.getRawFragment() != null) {
            throw new Problem("redirect_uri must not contain a fragment");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (FORBIDDEN_SCHEMES.contains(scheme)) {
            throw new Problem("Unsupported redirect_uri scheme: " + scheme);
        }
        if (scheme.equals("http")) {
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            boolean loopback = host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1") || host.equals("[::1]");
            if (!loopback && online) {
                throw new Problem("Non-loopback redirect_uri must use https://");
            }
        }
        return uri.toString();
    }

    // ---- Consent HTML (self-contained, clearly shows callback domain)

    private static final String CONSENT_TEMPLATE = loadConsentTemplate();

    private static String loadConsentTemplate() {
        try (var in = OAuthServer.class.getResourceAsStream("admin/oauth-consent.html")) {
            if (in == null) throw new IllegalStateException("Missing resource admin/oauth-consent.html");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load admin/oauth-consent.html", e);
        }
    }

    private static String renderConsentHtml(String appName, User user, String clientName, String redirectUri, String csrf) {
        String callbackDisplay = callbackDomain(redirectUri);
        return CONSENT_TEMPLATE
                .replace("{{CLIENT_NAME}}", escapeHtml(clientName))
                .replace("{{APP_NAME}}", escapeHtml(appName))
                .replace("{{USER_NAME}}", escapeHtml(user.name().isEmpty() ? user.email() : user.name()))
                .replace("{{CALLBACK_DOMAIN}}", escapeHtml(callbackDisplay))
                .replace("{{REDIRECT_URI}}", escapeHtml(redirectUri))
                .replace("{{CSRF}}", escapeHtml(csrf));
    }

    private static String callbackDomain(String redirectUri) {
        try {
            URI u = URI.create(redirectUri);
            if (u.getHost() != null && !u.getHost().isBlank()) {
                return u.getPort() > 0 ? u.getHost() + ":" + u.getPort() : u.getHost();
            }
            return u.getScheme() + "://";
        } catch (IllegalArgumentException e) {
            return redirectUri;
        }
    }

    // ---- Helpers

    private Users.Principal requireInPerson(HttpExchange exchange, boolean isWrite) throws Exception {
        var principal = http.authenticate(exchange, isWrite).orElseThrow(() -> new Http.Refused(401, "Sign in first"));
        if (Bridge.isGuest(principal.user())) throw new Http.Refused(401, "Sign in first");
        if (principal.pending2fa()) throw new Http.Refused(401, "Complete two-factor verification first");
        if (principal.kind() == Users.AuthKind.API_TOKEN) {
            throw new Http.Refused(403, "A token calls actions, and nothing else. A person does this, signed in.");
        }
        return principal;
    }

    private static Http.Reply oauthError(int status, String error, String description) {
        return new Http.Reply(status, "application/json",
                JsonCodec.print(JsonCodec.object("error", error, "error_description", description)).getBytes(StandardCharsets.UTF_8),
                Map.of("Cache-Control", "no-store"), null);
    }

    private static Http.Reply oauthRedirectError(String redirectUri, String errorCode, String description, String state, String origin) {
        return Http.Reply.redirect(Nimbus.buildErrorRedirect(redirectUri, errorCode, description, state, origin));
    }

    private static String firstParam(Map<String, List<String>> params, String key) {
        var list = params.get(key);
        return list == null || list.isEmpty() || list.getFirst() == null ? "" : list.getFirst();
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        var out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** Lazy holder isolating Nimbus OAuth 2.1 SDK types from Blade cold start. */
    private static final class Nimbus {
        record ParsedAuthRequest(String clientId, String redirectUri, String responseType,
                                 String codeChallenge, String codeChallengeMethod, String state, String scope) {}

        static String authorizationServerMetadataJson(String origin) {
            var meta = new AuthorizationServerMetadata(new Issuer(origin));
            meta.setAuthorizationEndpointURI(URI.create(origin + "/oauth/authorize"));
            meta.setTokenEndpointURI(URI.create(origin + "/oauth/token"));
            meta.setRegistrationEndpointURI(URI.create(origin + "/oauth/register"));
            meta.setRevocationEndpointURI(URI.create(origin + "/oauth/revoke"));
            meta.setResponseTypes(List.of(new ResponseType("code")));
            meta.setGrantTypes(List.of(GrantType.AUTHORIZATION_CODE));
            meta.setCodeChallengeMethods(List.of(CodeChallengeMethod.S256));
            meta.setTokenEndpointAuthMethods(List.of(ClientAuthenticationMethod.NONE));
            meta.setScopes(new Scope("mcp"));
            meta.setCustomParameter("client_id_metadata_document_supported", true);
            return meta.toJSONObject().toJSONString();
        }

        static ResolvedClient parseDynamicRegistration(String rawJson, boolean online) {
            try {
                var json = JSONObjectUtils.parse(rawJson);
                var meta = ClientMetadata.parse(json);
                return extractClient("", meta, online);
            } catch (ParseException e) {
                throw new Problem("Invalid client metadata: " + e.getMessage());
            }
        }

        static ResolvedClient parseClientMetadataDocument(String expectedClientId, String rawJson, boolean online) {
            try {
                var json = JSONObjectUtils.parse(rawJson);
                Object declaredId = json.get("client_id");
                if (!(declaredId instanceof String s) || !expectedClientId.equals(s)) {
                    throw new Problem("Client ID Metadata Document client_id must exactly match the requested URL");
                }
                var meta = ClientMetadata.parse(json);
                return extractClient(expectedClientId, meta, online);
            } catch (ParseException e) {
                throw new Problem("Invalid Client ID Metadata Document: " + e.getMessage());
            }
        }

        private static ResolvedClient extractClient(String clientId, ClientMetadata meta, boolean online) {
            var uris = meta.getRedirectionURIs();
            if (uris == null || uris.isEmpty()) {
                throw new Problem("redirect_uris is required");
            }
            if (uris.size() > MAX_REDIRECT_URIS) {
                throw new Problem("At most " + MAX_REDIRECT_URIS + " redirect_uris are allowed");
            }
            var validated = new LinkedHashSet<String>();
            for (var uri : uris) {
                validated.add(validateRedirectUri(uri, online));
            }
            if (meta.getGrantTypes() != null && !meta.getGrantTypes().isEmpty()
                    && !meta.getGrantTypes().contains(GrantType.AUTHORIZATION_CODE)) {
                throw new Problem("grant_types must allow authorization_code");
            }
            if (meta.getResponseTypes() != null && !meta.getResponseTypes().isEmpty()
                    && !meta.getResponseTypes().contains(new ResponseType("code"))) {
                throw new Problem("response_types must allow code");
            }
            String name = meta.getName() == null || meta.getName().isBlank() ? "MCP client" : meta.getName().strip();
            if (name.length() > 120) name = name.substring(0, 120);
            return new ResolvedClient(clientId, name, new ArrayList<>(validated));
        }

        static ParsedAuthRequest parseAuthorizationRequest(String origin, Map<String, List<String>> queryMap) {
            try {
                var req = AuthorizationRequest.parse(URI.create(origin + "/oauth/authorize"), queryMap);
                return new ParsedAuthRequest(
                        req.getClientID() == null ? null : req.getClientID().getValue(),
                        req.getRedirectionURI() == null ? null : req.getRedirectionURI().toString(),
                        req.getResponseType() == null ? null : req.getResponseType().toString(),
                        req.getCodeChallenge() == null ? null : req.getCodeChallenge().getValue(),
                        req.getCodeChallengeMethod() == null ? null : req.getCodeChallengeMethod().getValue(),
                        req.getState() == null ? null : req.getState().getValue(),
                        req.getScope() == null ? null : req.getScope().toString());
            } catch (ParseException e) {
                throw new Problem("Invalid authorization request: " + e.getMessage());
            }
        }

        static String buildSuccessRedirect(String redirectUri, String code, String state, String origin) {
            var response = new AuthorizationSuccessResponse(
                    URI.create(redirectUri),
                    new AuthorizationCode(code),
                    null,
                    state == null ? null : new State(state),
                    new Issuer(origin),
                    ResponseMode.QUERY);
            return response.toURI().toString();
        }

        static String buildErrorRedirect(String redirectUri, String errorCode, String description, String state, String origin) {
            var error = new ErrorObject(errorCode, description);
            var response = new AuthorizationErrorResponse(
                    URI.create(redirectUri),
                    error,
                    state == null ? null : new State(state),
                    new Issuer(origin),
                    ResponseMode.QUERY);
            return response.toURI().toString();
        }

        static boolean verifyPkceS256(String rawVerifier, String expectedChallenge) {
            if (rawVerifier == null || expectedChallenge == null || expectedChallenge.isBlank()) return false;
            try {
                var verifier = new CodeVerifier(rawVerifier);
                var computed = CodeChallenge.compute(CodeChallengeMethod.S256, verifier).getValue();
                return Crypto.same(computed, expectedChallenge);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }
}
