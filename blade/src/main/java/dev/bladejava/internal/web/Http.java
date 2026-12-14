package dev.bladejava.internal.web;

import dev.bladejava.internal.model.Problems;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.internal.data.RateLimiter;

import dev.bladejava.internal.run.BladeApp;

import dev.bladejava.Login;
import dev.bladejava.Problem;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.User;
import dev.bladejava.Who;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Answer;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Limit;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Route;
import dev.bladejava.internal.model.Sessions;
import dev.bladejava.internal.model.Telemetry;
import dev.bladejava.internal.model.Types;
import dev.bladejava.internal.run.FilesStore;
import dev.bladejava.internal.run.JobEvents;
import dev.bladejava.internal.run.Mailer;
import dev.bladejava.internal.run.SettingsStore;
import dev.bladejava.internal.run.Users;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/** Routes, CSRF/Origin/Host checks, authentication, /blade console, and status codes. */
public final class Http {
    private static final int MAX_BODY = 1024 * 1024;
    private static final int MAX_ERROR_BODY = 16 * 1024;
    private static final int DRAIN_LIMIT = 8 * MAX_BODY;
    static final String COOKIE = "blade";
    static final String BROWSER_COOKIE = "blade_browser"; // ties a login at another service to the browser that began it
    private static final int SESSION_MAX_AGE = 30 * 24 * 3600;
    private static final int GUEST_MAX_AGE = 400 * 24 * 3600; // a guest cannot sign in again, and may have a job that takes long
    private static final Limit ERROR_LIMIT = Limit.parse("60/minute");
    private static final String ADMIN_CSP = "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'";
    private static final String CORS_METHODS = "GET, POST, PUT, PATCH, DELETE, OPTIONS";
    private static final String CORS_HEADERS = "Authorization, Content-Type, Idempotency-Key, X-Filename";
    private static final String CORS_EXPOSE = "X-Blade-Version, Request-Id";

    static {
        // The JDK server reads these once, when its classes load. A value given with -D wins.
        defaultProperty("sun.net.httpserver.maxReqTime", 30);   // seconds to send a request
        defaultProperty("sun.net.httpserver.maxRspTime", 600);  // seconds to run the action and take the response
        defaultProperty("jdk.httpserver.maxConnections", 2048);
        System.setProperty("sun.net.httpserver.nodelay", "true"); // or small responses wait 40 ms
    }

    public record Reply(int status, String contentType, byte[] body, Map<String, String> headers, String csp) {
        public static Reply json(int status, Object tree) {
            return new Reply(status, "application/json", JsonCodec.print(tree).getBytes(StandardCharsets.UTF_8), Map.of(), null);
        }

        public static Reply text(int status, String contentType, String body) {
            return new Reply(status, contentType, body.getBytes(StandardCharsets.UTF_8), Map.of(), null);
        }

        public static Reply html(int status, String body) {
            return new Reply(status, "text/html; charset=utf-8", body.getBytes(StandardCharsets.UTF_8), Map.of(), ADMIN_CSP);
        }

        public static Reply redirect(String location) {
            return new Reply(302, "", new byte[0], Map.of("Location", location), null);
        }

        public static Reply empty(int status) {
            return new Reply(status, "", new byte[0], Map.of(), null);
        }

        public static Reply error(int status, String message) {
            return json(status, JsonCodec.object("error", message, "code", switch (status) {
                case 400 -> "invalid";
                case 401 -> "unauthorized";
                case 403 -> "forbidden";
                case 404 -> "not_found";
                case 405 -> "wrong_method";
                case 409 -> "conflict";
                case 413 -> "too_large";
                case 415 -> "wrong_type";
                case 429 -> "rate_limited";
                case 503 -> "unavailable";
                default -> "failed";
            }));
        }

        public static Reply of(Response response) {
            boolean page = Bridge.responseContentType(response).toLowerCase(Locale.ROOT).startsWith("text/html");
            return new Reply(Bridge.responseStatus(response), Bridge.responseContentType(response), Bridge.responseBody(response), Bridge.responseHeaders(response),
                    page ? "frame-ancestors 'none'" : null);
        }

        public static Reply file(String contentType, String filename, byte[] bytes) {
            return new Reply(200, contentType, bytes,
                    Map.of("Content-Disposition", FilesStore.contentDisposition(contentType, filename)),
                    "sandbox");
        }
    }

    /** A request refused before any action sees it. */
    static final class Refused extends Exception {
        public final Reply reply;

        public Refused(int status, String message) {
            reply = Reply.error(status, message);
        }
    }

    private record Matched(Action action, Map<String, String> pathParams) {}

    private record CorsMatch(String allowOrigin, boolean credentials) {}

    private final BladeApp blade;
    private final Mcp mcp;
    private final OAuthServer oauth;
    private final HttpServer server;
    private final List<String> hosts;
    private final List<Action> routes;
    private final Optional<StaticFiles> staticFiles;
    private final boolean allowsGuestUpload;
    private final String openApiJson;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final Semaphore uploads = new Semaphore(FilesStore.UPLOADS_AT_ONCE);

    public Http(BladeApp blade, int port) {
        this.blade = blade;
        mcp = new Mcp(blade);
        oauth = new OAuthServer(blade, this);
        routes = blade.actions.values().stream()
                .sorted(java.util.Comparator.comparing(Action::route))
                .toList();
        staticFiles = StaticFiles.find(blade.places);
        allowsGuestUpload = blade.actions.values().stream()
                .anyMatch(action -> action.who() == Who.GUEST && hasUpload(action.fields()));
        openApiJson = OpenApi.generate(blade.name, blade.version, blade.actions.values());
        try {
            var bind = blade.online && blade.bladeUrl.isPresent()
                    ? new InetSocketAddress(port)
                    : new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port);
            server = HttpServer.create(bind, 0);
        } catch (BindException e) {
            throw new IllegalStateException("Port " + port + " is not available: " + e.getMessage()
                    + ". Stop the program that uses it, or choose another port, for example PORT=" + (port + 1) + ".", e);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot start the server: " + e, e);
        }
        var suffix = port() == 80 ? "" : ":" + port(); // browsers leave out port 80
        var allowedHosts = new ArrayList<>(List.of("127.0.0.1" + suffix, "localhost" + suffix));
        blade.bladeUrl.ifPresent(url -> {
            var uri = URI.create(url);
            if (uri.getHost() != null) {
                allowedHosts.add(uri.getPort() > 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost());
            }
        });
        hosts = List.copyOf(allowedHosts);
        server.createContext("/", this::handle);
        server.setExecutor(Thread::startVirtualThread);
    }

    public void start() {
        server.start();
    }

    private static void defaultProperty(String property, int value) {
        if (System.getProperty(property) == null) System.setProperty(property, String.valueOf(value));
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** Lets responses that are being sent finish until the deadline. */
    public void stop(Instant deadline) throws InterruptedException {
        while (inFlight.get() > 0 && Instant.now().isBefore(deadline)) Thread.sleep(10);
        server.stop(0);
        oauth.close();
    }

    private void handle(HttpExchange exchange) throws IOException {
        inFlight.incrementAndGet();
        long startNanos = System.nanoTime();
        String requestId = UUID.randomUUID().toString();
        String method = exchange.getRequestMethod();
        String rawPath = String.valueOf(exchange.getRequestURI().getRawPath());
        int status = 500;
        Telemetry.ActiveSpan span = null;
        if (blade.telemetry != null) {
            var parent = Telemetry.parseTraceparent(exchange.getRequestHeaders().getFirst("traceparent"));
            var attrs = new ArrayList<Map<String, Object>>(4);
            attrs.add(Telemetry.strAttr("http.request.method", method));
            attrs.add(Telemetry.strAttr("url.path", rawPath));
            attrs.add(Telemetry.strAttr("blade.request.id", requestId));
            span = blade.telemetry.startSpan(method + " " + rawPath, Telemetry.KIND_SERVER, parent, attrs);
        }
        var logCtx = Logs.requestContext(requestId);
        final Telemetry.ActiveSpan activeSpan = span;
        try (exchange) {
            var carrier = ScopedValue.where(Logs.CONFIG, blade.logsConfig).where(Logs.CONTEXT, logCtx);
            if (activeSpan != null) carrier = carrier.where(Telemetry.SPAN, activeSpan.context);
            status = carrier.call(() -> {
                Reply reply;
                if (blade.isStopping()) {
                    reply = Reply.error(503, "The server is stopping");
                } else {
                    try {
                        if (method.equals("GET") && rawPath.equals("/health")) {
                            reply = blade.isHealthy() ? Reply.empty(200) : Reply.error(503, "The database does not answer");
                        } else {
                            checkHost(exchange);
                            reply = route(exchange);
                        }
                    } catch (Refused e) {
                        reply = e.reply;
                    } catch (IOException e) {
                        throw e; // the caller went away
                    } catch (Throwable e) {
                        blade.recordServerError(Logs.userIdOrNull(), rawPath, e);
                        reply = Reply.json(500, JsonCodec.object("error", Logs.failed(rawPath, e), "code", "failed", "requestId", requestId));
                    }
                }
                if (reply == null) return 200;
                send(exchange, reply, requestId);
                return reply.status();
            });
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        } finally {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            long userId = logCtx.user.get();
            long jobId = logCtx.job.getAsLong();
            if (activeSpan != null) {
                activeSpan.attr("http.response.status_code", status);
                if (userId > 0) activeSpan.attr("enduser.id", userId);
                if (jobId > 0) activeSpan.attr("blade.job.id", jobId);
                if (status >= 500) activeSpan.error();
                activeSpan.end();
            }
            final int finalStatus = status;
            ScopedValue.where(Logs.CONFIG, blade.logsConfig).where(Logs.CONTEXT, logCtx)
                    .run(() -> Logs.httpRequest(method, rawPath, finalStatus, elapsedMs));
            inFlight.decrementAndGet();
        }
    }

    /** A web site can point its own name to 127.0.0.1. */
    private void checkHost(HttpExchange exchange) throws Refused {
        var host = exchange.getRequestHeaders().getOrDefault("Host", List.of());
        if (host.size() != 1 || !hosts.contains(host.getFirst())) {
            throw new Refused(403, "The Host header must be " + String.join(" or ", hosts));
        }
    }

    String ownOrigin(HttpExchange exchange) {
        var scheme = blade.online && blade.bladeUrl.map(u -> u.startsWith("https://")).orElse(true) ? "https://" : "http://";
        return scheme + exchange.getRequestHeaders().getFirst("Host");
    }

    private boolean isSameOrigin(HttpExchange exchange, List<String> origin) {
        var host = exchange.getRequestHeaders().getFirst("Host");
        return origin.equals(List.of("http://" + host))
                || (blade.online && origin.equals(List.of("https://" + host)));
    }

    private Optional<CorsMatch> matchCorsOrigin(HttpExchange exchange) {
        var origin = exchange.getRequestHeaders().get("Origin");
        if (origin == null || origin.size() != 1 || isSameOrigin(exchange, origin)) return Optional.empty();
        var allowed = blade.settings.corsOrigins();
        if (allowed.isEmpty()) return Optional.empty();
        var value = origin.getFirst();
        if (allowed.contains(value)) return Optional.of(new CorsMatch(value, true));
        if (allowed.contains("*")) return Optional.of(new CorsMatch("*", false));
        return Optional.empty();
    }

    private static void applyCorsHeaders(HttpExchange exchange, CorsMatch cors, boolean preflight) {
        var headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", cors.allowOrigin());
        if (cors.credentials()) headers.set("Access-Control-Allow-Credentials", "true");
        if (!cors.allowOrigin().equals("*")) headers.set("Vary", "Origin");
        headers.set("Access-Control-Expose-Headers", CORS_EXPOSE);
        if (preflight) {
            headers.set("Access-Control-Allow-Methods", CORS_METHODS);
            headers.set("Access-Control-Allow-Headers", CORS_HEADERS);
            headers.set("Access-Control-Max-Age", "86400");
        }
    }

    /** Keeps other web sites away: a browser lets any page send requests to 127.0.0.1. */
    private void checkOrigin(HttpExchange exchange) throws Refused {
        var headers = exchange.getRequestHeaders();
        var origin = headers.get("Origin");
        if (origin != null) {
            if (isSameOrigin(exchange, origin)) return;
            var cors = matchCorsOrigin(exchange);
            if (cors.isPresent()) {
                applyCorsHeaders(exchange, cors.get(), false);
                return;
            }
            throw new Refused(403, "Requests from other web sites are refused");
        }
        for (var site : headers.getOrDefault("Sec-Fetch-Site", List.of())) {
            if (!site.equals("same-origin") && !site.equals("none")) {
                throw new Refused(403, "Requests from other web sites are refused. Type the address into the browser instead.");
            }
        }
    }

    private Reply route(HttpExchange exchange) throws Throwable {
        var path = String.valueOf(exchange.getRequestURI().getRawPath());
        var method = exchange.getRequestMethod();
        var matched = matchActions(path);
        if (method.equals("POST")) {
            var hook = matched.stream().filter(m -> m.action.route().method().equals("POST") && m.action.isWebhook()).findFirst();
            if (hook.isPresent()) return webhook(exchange, hook.get().action);
        }
        if (method.equals("OPTIONS") && exchange.getRequestHeaders().get("Origin") != null) {
            var origin = exchange.getRequestHeaders().get("Origin");
            if (isSameOrigin(exchange, origin)) return Reply.empty(204);
            var cors = matchCorsOrigin(exchange);
            if (cors.isEmpty()) throw new Refused(403, "Requests from other web sites are refused");
            applyCorsHeaders(exchange, cors.get(), true);
            return Reply.empty(204);
        }
        var name = path.startsWith("/api/") ? decode(path.substring(5).replace("+", "%2B")) : "";
        if (name.startsWith("blade/") && matched.isEmpty()) checkToken(exchange, name.substring("blade/".length()));
        // OAuth login callback is a cross-site top-level GET protected by one-time state in blade_oauth_state.
        if (method.equals("GET") && path.startsWith("/api/blade/login/") && path.endsWith("/callback")) {
            var provider = decode(path.substring("/api/blade/login/".length(), path.length() - "/callback".length()));
            return customLoginCallback(exchange, provider);
        }
        // MCP OAuth 2.1 endpoints (discovery, DCR, /oauth/authorize, /oauth/token, /oauth/revoke).
        var oauthReply = oauth.tryRoute(exchange, path);
        if (oauthReply != null) return oauthReply;
        checkOrigin(exchange);
        if (path.equals("/health")) return blade.isHealthy() ? Reply.empty(200) : Reply.error(503, "The database does not answer");
        if (path.equals("/mcp")) {
            requireMethod(exchange, "POST");
            Optional<User> user;
            try {
                user = mcpUser(exchange);
            } catch (Refused e) {
                if (e.reply.status() == 401) {
                    exchange.getResponseHeaders().set("WWW-Authenticate", oauth.wwwAuthenticate(exchange));
                }
                throw e;
            }
            return mcp.reply(exchange.getRequestHeaders(), jsonBody(exchange, MAX_BODY), user, ip(exchange));
        }
        if (path.equals("/openapi.json")) {
            requireMethod(exchange, "GET");
            return openApi(exchange);
        }
        // ---- /blade HTML pages
        if (path.equals("/blade") || path.equals("/blade/")) return bladeAdminPage(exchange);
        if (path.equals("/blade/login")) {
            requireMethod(exchange, "GET");
            return Reply.html(200, AdminPages.login(blade.name));
        }
        if (path.equals("/blade/account")) return bladeAccountPage(exchange);
        if (path.startsWith("/blade/setup/")) {
            requireMethod(exchange, "GET");
            return Reply.html(200, AdminPages.setup(blade.name, decode(path.substring("/blade/setup/".length()))));
        }
        if (path.startsWith("/blade/reset/")) {
            requireMethod(exchange, "GET");
            return Reply.html(200, AdminPages.reset(blade.name, decode(path.substring("/blade/reset/".length()))));
        }

        // ---- /api/blade/* built-in APIs that are no actions yet
        if (name.startsWith("blade/") && matched.isEmpty()) {
            var sub = name.substring("blade/".length());
            return routeBladeApi(exchange, sub);
        }

        // ---- Actions
        if (!matched.isEmpty()) {
            var hit = matched.stream().filter(m -> m.action.route().method().equals(method)).findFirst();
            if (hit.isEmpty()) {
                var allowed = matched.stream().map(m -> m.action.route().method()).distinct().collect(Collectors.joining(", "));
                exchange.getResponseHeaders().set("Allow", allowed);
                throw new Refused(405, "Use " + allowed + " here");
            }
            return action(exchange, hit.get().action, hit.get().pathParams);
        }
        if (staticFiles.isPresent() && (method.equals("GET") || method.equals("HEAD")) && !isInternalPath(path)) {
            var served = staticFiles.get().serve(path);
            if (served.isPresent()) return served.get();
        }
        throw new Refused(404, name.isEmpty() ? "Nothing here. Actions are at /api/{class}/{method}, MCP is at /mcp." : "There is no action at " + path);
    }

    /** A token calls actions, and nothing else. A call has files that go with it, and a job that goes on after it. */
    private static void checkToken(HttpExchange exchange, String sub) throws Refused {
        var header = exchange.getRequestHeaders().getFirst("Authorization");
        if (header == null || !Users.isApiToken(header.replaceFirst("^Bearer ", ""))) return;
        boolean belongsToACall = exchange.getRequestMethod().equals("GET")
                ? sub.startsWith("jobs/") || sub.startsWith("files/")
                : sub.equals("files") || sub.equals("files/presign");
        if (!belongsToACall) throw new Refused(403, "A token calls actions, and nothing else. A person does this, signed in through a browser.");
    }

    /** The agent on this computer proves with the secret in data/ that it can read the files of the project. No web page can. */
    private Optional<User> mcpUser(HttpExchange exchange) throws Exception {
        var secret = exchange.getRequestHeaders().getFirst("X-Blade-Mcp-Secret");
        if (secret != null) {
            if (blade.mcpSecret.isEmpty() || !Crypto.same(secret, blade.mcpSecret.get())) throw new Refused(401, "This is not the secret in data/mcp-secret");
            var admin = blade.statement(Users::firstAdmin);
            Logs.setUser(admin);
            return admin;
        }
        var principal = authenticate(exchange, true).filter(p -> !p.pending2fa());
        if (principal.isPresent()) checkTwoFactorSetUp(principal.get());
        return principal.map(Users.Principal::user);
    }

    void checkTwoFactorSetUp(Users.Principal principal) throws Refused {
        if (Users.requires2faSetup(principal.user(), principal.totpEnabled(), blade.settings.twoFactorPolicy())) {
            throw new Refused(403, "Two-factor authentication is required. Set it up first.");
        }
    }

    private Reply routeBladeApi(HttpExchange exchange, String sub) throws Exception {
        if (sub.equals("me")) return me(exchange);
        if (sub.equals("logins")) return listLogins(exchange);
        if (sub.equals("signup")) return signup(exchange);
        if (sub.equals("login")) return loginPassword(exchange);
        if (sub.equals("login/2fa")) return login2fa(exchange);
        if (sub.equals("login/email")) return requestEmailLogin(exchange);
        if (sub.equals("login/email/verify")) return verifyEmailLogin(exchange);
        if (sub.startsWith("login/")) return customLogin(exchange, sub.substring("login/".length()));
        if (sub.equals("logout")) return logout(exchange);
        if (sub.equals("reset")) return resetPassword(exchange);
        if (sub.equals("setup")) return setupFirstAdmin(exchange);
        if (sub.equals("errors")) return clientError(exchange);
        if (sub.equals("files")) return uploadFile(exchange);
        if (sub.equals("files/presign")) return presignFile(exchange);
        if (sub.startsWith("files/")) return downloadFile(exchange, sub.substring("files/".length()));
        if (sub.equals("oauth/apps") || sub.startsWith("oauth/apps/")) return oauth.routeAuthorizedApps(exchange, sub);
        if (sub.startsWith("jobs/")) return job(exchange, sub.substring("jobs/".length()));
        throw new Refused(404, "There is no built-in endpoint '/api/blade/" + sub + "'");
    }

    // ---- /blade Pages

    private Reply bladeAdminPage(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "GET");
        if (exchange.getRequestHeaders().getFirst("Authorization") != null) {
            throw new Refused(403, "Only an admin signed in through a browser can access /blade");
        }
        var principal = authenticate(exchange, false);
        if (principal.isEmpty() || Bridge.isGuest(principal.get().user())) {
            return Reply.redirect("/blade/login");
        }
        if (principal.get().pending2fa()) {
            return Reply.redirect("/blade/login?step=2fa");
        }
        if (!principal.get().isBrowserSession() || !principal.get().user().admin()) {
            throw new Refused(403, "Only an admin signed in through a browser can access /blade");
        }
        if (Users.requires2faSetup(principal.get().user(), principal.get().totpEnabled(), blade.settings.twoFactorPolicy())) {
            return Reply.redirect("/blade/account");
        }
        return Reply.html(200, AdminPages.admin(blade.name));
    }

    private Reply bladeAccountPage(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "GET");
        if (exchange.getRequestHeaders().getFirst("Authorization") != null) {
            throw new Refused(403, "Only a user signed in through a browser can access /blade/account");
        }
        var principal = authenticate(exchange, false);
        if (principal.isEmpty() || Bridge.isGuest(principal.get().user())) {
            return Reply.redirect("/blade/login");
        }
        if (principal.get().pending2fa()) {
            return Reply.redirect("/blade/login?step=2fa");
        }
        return Reply.html(200, AdminPages.account(blade.name));
    }

    // ---- Auth Endpoints

    private Reply me(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "GET");
        return answer(() -> {
            var principal = authenticate(exchange, false).filter(p -> !Bridge.isGuest(p.user()));
            if (principal.isEmpty()) return Reply.json(200, JsonCodec.object("user", null));
            if (principal.get().pending2fa()) {
                return Reply.json(200, JsonCodec.object("user", null, "requires2fa", true));
            }
            var user = principal.get().user();
            var policy = blade.settings.twoFactorPolicy();
            boolean setupReq = Users.requires2faSetup(user, principal.get().totpEnabled(), policy);
            return Reply.json(200, JsonCodec.object("user", Users.toJson(user, principal.get().totpEnabled(), setupReq)));
        });
    }

    private Reply listLogins(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "GET");
        var list = new ArrayList<Map<String, Object>>();
        for (var provider : blade.oidc.enabledProviders()) {
            var label = provider.equals("google") ? "Google" : provider.equals("oidc") ? "SSO"
                    : Character.toUpperCase(provider.charAt(0)) + provider.substring(1);
            list.add(JsonCodec.object("name", provider, "label", label, "hasPage", true));
        }
        for (var e : blade.logins.entrySet()) {
            list.add(JsonCodec.object(
                    "name", e.getKey(),
                    "label", loginLabel(e.getKey(), e.getValue()),
                    "hasPage", e.getValue().page("", "").isPresent()));
        }
        return Reply.json(200, JsonCodec.object("logins", list));
    }

    private static String loginLabel(String name, Login login) {
        var simple = login.getClass().getSimpleName();
        if (!simple.isEmpty()) return simple;
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private Reply signup(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var current = authenticate(exchange, true);
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var name = requireString(payload, "name");
            var email = requireString(payload, "email");
            var password = requireString(payload, "password");
            var invite = optionalString(payload, "invite");
            var signupMode = blade.settings.signupMode();
            var twoFactorPolicy = blade.settings.twoFactorPolicy();
            var blockedDomains = blade.settings.blockedEmailDomains();
            var clientIp = ip(exchange);
            blade.statement(() -> { // by itself, so that a sign-up that fails is counted too
                RateLimiter.take(Users.SIGNUP_LIMIT, "blade/signup", Optional.empty(), clientIp);
                return null;
            });
            Users.validateSignupInput(name, email, password, blockedDomains);
            var passwordHash = Users.hashNewPassword(password); // PBKDF2 600k outside any DB transaction
            var signedIn = blade.writeTx("blade/signup", Optional.empty(), () ->
                    Users.signup(name, email, passwordHash, invite, current, blade.online, signupMode, twoFactorPolicy, blockedDomains, blade::runOnSignUp));
            setSessionCookie(exchange, signedIn.token());
            var json = Users.toJson(signedIn.user(), signedIn.totpEnabled(), signedIn.totpSetupRequired());
            json.put("token", signedIn.token());
            return Reply.json(200, json);
        });
    }

    private Reply loginPassword(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            if (cookie(exchange).isPresent()) checkCookieOrigin(exchange, true);
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var email = requireString(payload, "email");
            var password = requireString(payload, "password");
            var code = optionalString(payload, "code");
            var twoFactorPolicy = blade.settings.twoFactorPolicy();
            var clientIp = ip(exchange);
            Thread.sleep(blade.statement(() -> Users.loginPause(email, clientIp))); // holds no connection to the database
            var candidate = blade.statement(() -> Users.findLoginCandidate(email, password));
            boolean valid = Users.verifyLoginPassword(password, candidate); // PBKDF2 600k outside any DB connection
            var signedIn = blade.statement(() -> Users.finishPasswordLogin(candidate, valid, code, blade.crypto, twoFactorPolicy));
            setSessionCookie(exchange, signedIn.token());
            var json = Users.toJson(signedIn.user(), signedIn.totpEnabled(), signedIn.totpSetupRequired());
            json.put("token", signedIn.token());
            if (signedIn.requires2fa()) json.put("requires2fa", true);
            return Reply.json(200, json);
        });
    }

    private Reply login2fa(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var principal = authenticate(exchange, true).orElseThrow(() -> new Refused(401, "Sign in first"));
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var code = requireString(payload, "code");
            var user = blade.statement(() -> Users.verifyPending2fa(principal, code, blade.crypto));
            return Reply.json(200, Users.toJson(user, true, false));
        });
    }

    private Reply requestEmailLogin(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            if (cookie(exchange).isPresent()) checkCookieOrigin(exchange, true);
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var email = requireString(payload, "email");
            var name = optionalString(payload, "name");
            var invite = optionalString(payload, "invite");
            var signupMode = blade.settings.signupMode();
            var blockedDomains = blade.settings.blockedEmailDomains();
            var clientIp = ip(exchange);
            var origin = ownOrigin(exchange);
            var magicPath = staticFiles.isPresent() ? "/login?magic=" : "/blade/login?magic=";
            blade.statement(() -> {
                Users.takeEmailCodeLimit(email, clientIp);
                return null;
            });
            blade.writeTx("blade/login/email", Optional.empty(), () -> {
                var issued = Users.issueEmailCode(email, name, invite, blade.online, signupMode, blockedDomains);
                var magicUrl = origin + magicPath + issued.linkToken();
                Mailer.enqueue(issued.email(), "Your sign-in code: " + issued.code(),
                        "Your sign-in code is **%s**. It expires in 10 minutes.\n\nOr sign in with one click: [Sign in to %s](%s)",
                        issued.code(), blade.name, magicUrl);
                return null;
            });
            return Reply.json(200, JsonCodec.object("sent", true));
        });
    }

    private Reply verifyEmailLogin(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var current = authenticate(exchange, true);
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var email = optionalString(payload, "email");
            var code = optionalString(payload, "code");
            var token = optionalString(payload, "token");
            var signupMode = blade.settings.signupMode();
            var twoFactorPolicy = blade.settings.twoFactorPolicy();
            var blockedDomains = blade.settings.blockedEmailDomains();
            var clientIp = ip(exchange);
            blade.statement(() -> {
                RateLimiter.take(Users.LOGIN_LIMIT, "blade/login/email/verify", Optional.empty(), clientIp);
                return null;
            });
            var outcome = blade.writeTx("blade/login/email/verify", Optional.empty(), () ->
                    Users.verifyEmailCode(email, code, token, current, blade.online, signupMode, twoFactorPolicy,
                            blockedDomains, blade.crypto, blade::runOnSignUp));
            var signedIn = switch (outcome) {
                case Users.EmailVerifyOutcome.Accepted a -> a.signedIn();
                case Users.EmailVerifyOutcome.Rejected r -> throw new Users.Unauthorized(r.message());
            };
            setSessionCookie(exchange, signedIn.token());
            var json = Users.toJson(signedIn.user(), signedIn.totpEnabled(), signedIn.totpSetupRequired());
            json.put("token", signedIn.token());
            if (signedIn.requires2fa()) json.put("requires2fa", true);
            return Reply.json(200, json);
        });
    }

    private Reply customLogin(HttpExchange exchange, String provider) throws Exception {
        if (blade.oidc.isConfigured(provider)) {
            if (!exchange.getRequestMethod().equals("GET")) {
                throw new Refused(405, "Open /api/blade/login/" + provider + " in the browser for this login provider");
            }
            return answer(() -> {
                var current = authenticate(exchange, false).filter(p -> !Bridge.isGuest(p.user()) && !p.pending2fa());
                var back = ownOrigin(exchange) + "/api/blade/login/" + provider + "/callback";
                var browser = cookie(exchange, BROWSER_COOKIE).orElseGet(() -> Crypto.randomToken(32));
                var queryMap = query(exchange.getRequestURI().getRawQuery());
                var invite = Optional.ofNullable(queryMap.get("invite")).filter(l -> !l.isEmpty())
                        .map(List::getFirst).map(String::strip).filter(s -> !s.isEmpty());
                var clientIp = ip(exchange);
                var state = Crypto.randomToken(32);
                var start = blade.oidc.startAuthorization(provider, back, state);
                blade.statement(() -> {
                    RateLimiter.take(Users.LOGIN_LIMIT, "blade/login", Optional.empty(), clientIp);
                    Users.storeOAuthState(state, provider, browser, current.map(p -> p.user().id()), back,
                            invite, Optional.of(start.codeVerifier()), Optional.of(start.nonce()));
                    return null;
                });
                setCookie(exchange, BROWSER_COOKIE, browser, Users.LOGIN_MINUTES * 60);
                return Reply.redirect(start.authorizationUrl());
            });
        }
        var login = blade.logins.get(provider);
        if (login == null) throw new Refused(404, "Unknown login provider '" + provider + "'");
        if (exchange.getRequestMethod().equals("GET")) {
            return answer(() -> {
                if (login.page("", "").isEmpty()) {
                    throw new Refused(405, "Use POST /api/blade/login/" + provider + " for this login provider");
                }
                var current = authenticate(exchange, false).filter(p -> !Bridge.isGuest(p.user()) && !p.pending2fa());
                var back = ownOrigin(exchange) + "/api/blade/login/" + provider + "/callback";
                var browser = cookie(exchange, BROWSER_COOKIE).orElseGet(() -> Crypto.randomToken(32));
                var queryMap = query(exchange.getRequestURI().getRawQuery());
                var invite = Optional.ofNullable(queryMap.get("invite")).filter(l -> !l.isEmpty())
                        .map(List::getFirst).map(String::strip).filter(s -> !s.isEmpty());
                var clientIp = ip(exchange);
                var state = blade.statement(() -> {
                    RateLimiter.take(Users.LOGIN_LIMIT, "blade/login", Optional.empty(), clientIp);
                    return Users.createOAuthState(provider, browser, current.map(p -> p.user().id()), back, invite);
                });
                var url = login.page(back, state);
                setCookie(exchange, BROWSER_COOKIE, browser, Users.LOGIN_MINUTES * 60);
                if (url.isEmpty()) throw new Refused(405, "Use POST /api/blade/login/" + provider + " for this login provider");
                return Reply.redirect(url.get());
            });
        }
        requireMethod(exchange, "POST");
        return answer(() -> {
            if (login.page("", "").isPresent()) { // a POST has no state
                throw new Refused(405, "Open /api/blade/login/" + provider + " in the browser for this login provider");
            }
            var clientIp = ip(exchange);
            blade.statement(() -> {
                RateLimiter.take(Users.LOGIN_LIMIT, "blade/login", Optional.empty(), clientIp);
                return null;
            });
            var current = authenticate(exchange, true);
            var rawBody = body(exchange, MAX_BODY);
            var queryMap = query(exchange.getRequestURI().getRawQuery());
            var req = Bridge.newRequest(rawBody, exchange.getRequestHeaders()::getFirst,
                    k -> queryMap.containsKey(k) ? queryMap.get(k).getFirst() : null, clientIp);
            var person = blade.invokeLogin(login, req);
            var invite = Optional.ofNullable(queryMap.get("invite")).filter(l -> !l.isEmpty()).map(List::getFirst);
            var linking = current.filter(p -> !Bridge.isGuest(p.user()) && !p.pending2fa()).map(p -> p.user().id());
            var signedIn = blade.writeTx("blade/login/" + provider, Optional.empty(), () ->
                    Users.completeCustomLogin(provider, person, linking, current, invite, blade.online,
                            blade.settings.signupMode(), blade.settings.twoFactorPolicy(), blade.crypto, blade::runOnSignUp));
            setSessionCookie(exchange, signedIn.token());
            var json = Users.toJson(signedIn.user(), signedIn.totpEnabled(), signedIn.totpSetupRequired());
            json.put("token", signedIn.token());
            if (signedIn.requires2fa()) json.put("requires2fa", true);
            return Reply.json(200, json);
        });
    }

    private Reply customLoginCallback(HttpExchange exchange, String provider) throws Exception {
        boolean isOidc = blade.oidc.isConfigured(provider);
        var login = isOidc ? null : blade.logins.get(provider);
        if (!isOidc && login == null) throw new Refused(404, "Unknown login provider '" + provider + "'");
        return answer(() -> {
            var queryMap = query(exchange.getRequestURI().getRawQuery());
            var stateParam = queryMap.containsKey("state") ? queryMap.get("state").getFirst() : "";
            var state = blade.statement(() -> Users.consumeOAuthState(stateParam, cookie(exchange, BROWSER_COOKIE).orElse(""), provider))
                    .orElseThrow(() -> new Problem("This login is over, or was begun in another browser. Begin again."));
            var current = cookie(exchange).flatMap(c -> blade.statement(() -> Users.findSession(c, Users.AuthKind.COOKIE)));
            if (state.person().isPresent() && !state.person().equals(current.filter(p -> !p.pending2fa()).map(p -> p.user().id()))) {
                throw new Problem("You are no longer signed in as the user who began this. Begin again.");
            }
            dev.bladejava.Login.Person person;
            if (isOidc) {
                String code = queryMap.containsKey("code") ? queryMap.get("code").getFirst() : "";
                String error = queryMap.containsKey("error") ? queryMap.get("error").getFirst() : "";
                String errorDesc = queryMap.containsKey("error_description") ? queryMap.get("error_description").getFirst() : "";
                person = blade.oidc.completeCallback(provider, state.back(), code, error, errorDesc,
                        state.codeVerifier().orElse(""), state.nonce().orElse(""));
            } else {
                var req = Bridge.newRequest("", exchange.getRequestHeaders()::getFirst,
                        k -> queryMap.containsKey(k) ? queryMap.get(k).getFirst() : null, ip(exchange));
                person = blade.invokeLogin(login, req);
            }
            var invite = state.invite()
                    .or(() -> Optional.ofNullable(queryMap.get("invite")).filter(l -> !l.isEmpty()).map(List::getFirst));
            var signedIn = blade.writeTx("blade/login/" + provider, Optional.empty(), () ->
                    Users.completeCustomLogin(provider, person, state.person(), current, invite, blade.online,
                            blade.settings.signupMode(), blade.settings.twoFactorPolicy(), blade.crypto, blade::runOnSignUp));
            setSessionCookie(exchange, signedIn.token());
            var accept = String.valueOf(exchange.getRequestHeaders().getFirst("Accept"));
            if (accept.contains("application/json")) {
                var json = Users.toJson(signedIn.user(), signedIn.totpEnabled(), signedIn.totpSetupRequired());
                json.put("token", signedIn.token());
                if (signedIn.requires2fa()) json.put("requires2fa", true);
                return Reply.json(200, json);
            }
            return Reply.redirect(signedIn.requires2fa()
                    ? (staticFiles.isPresent() ? "/login?requires2fa=1" : "/blade/login?step=2fa")
                    : "/");
        });
    }

    private Reply logout(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var principal = authenticate(exchange, true);
            jsonBody(exchange, MAX_BODY);
            if (principal.isPresent()) {
                var sessionHash = principal.get().sessionHash();
                blade.statement(() -> {
                    Users.logout(sessionHash);
                    return null;
                });
            }
            clearSessionCookie(exchange);
            return Reply.empty(204);
        });
    }

    private Reply resetPassword(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            if (cookie(exchange).isPresent()) checkCookieOrigin(exchange, true);
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var token = requireString(payload, "token");
            var newPassword = requireString(payload, "newPassword");
            if (token.isBlank()) throw Problems.of("Reset token is required", Optional.of("token"));
            var passwordHash = Users.hashNewPassword(newPassword);
            blade.writeTx("blade/reset", Optional.empty(), () -> {
                Users.resetPasswordWithLink(token, passwordHash);
                return null;
            });
            return Reply.empty(204);
        });
    }

    private Reply setupFirstAdmin(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            if (cookie(exchange).isPresent()) checkCookieOrigin(exchange, true);
            var payload = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            var token = requireString(payload, "token");
            var name = requireString(payload, "name");
            var email = requireString(payload, "email");
            var password = requireString(payload, "password");
            if (token.isBlank()) throw Problems.of("Setup token is required", Optional.of("token"));
            Users.validateSignupInput(name, email, password);
            var passwordHash = Users.hashNewPassword(password);
            var signedIn = blade.writeTx("blade/setup", Optional.empty(), () ->
                    Users.claimFirstAdmin(token, name, email, passwordHash, blade.settings.twoFactorPolicy(), blade::runOnSignUp));
            setSessionCookie(exchange, signedIn.token());
            var json = Users.toJson(signedIn.user(), signedIn.totpEnabled(), signedIn.totpSetupRequired());
            json.put("token", signedIn.token());
            return Reply.json(200, json);
        });
    }

    private static String requireString(Map<String, Object> map, String key) {
        if (!(map.get(key) instanceof String s)) throw Problems.of("'" + key + "' must be text", Optional.of(key));
        return s;
    }

    private static Optional<String> optionalString(Map<String, Object> map, String key) {
        if (!map.containsKey(key) || map.get(key) == null) return Optional.empty();
        if (!(map.get(key) instanceof String s)) throw Problems.of("'" + key + "' must be text", Optional.of(key));
        return Optional.of(s);
    }

    // ---- Existing Built-in Routes

    private static boolean isInternalPath(String path) {
        return path.equals("/api") || path.startsWith("/api/") || Route.isReserved(path);
    }

    private List<Matched> matchActions(String rawPath) throws Refused {
        if (!rawPath.startsWith("/")) return List.of();
        List<String> rawSegments = rawPath.equals("/") ? List.of() : List.of(rawPath.substring(1).split("/", -1));
        for (var segment : rawSegments) decode(segment); // fail early on broken % escapes
        var found = new ArrayList<Matched>();
        for (var action : routes) {
            action.route().match(rawSegments).ifPresent(params -> found.add(new Matched(action, params)));
        }
        return found;
    }

    private Reply openApi(HttpExchange exchange) throws Exception {
        var header = exchange.getRequestHeaders().getFirst("Authorization");
        if (header != null && Users.isApiToken(header.replaceFirst("^Bearer ", ""))) {
            throw new Refused(403, "A token calls actions, and nothing else. A person does this, signed in.");
        }
        var principal = authenticate(exchange, false);
        if (blade.online) {
            if (principal.isEmpty() || Bridge.isGuest(principal.get().user()) || principal.get().pending2fa()) throw new Refused(401, "Sign in first");
            if (!principal.get().user().admin()) throw new Refused(403, "Only an admin can do this");
            checkTwoFactorSetUp(principal.get());
        }
        return Reply.text(200, "application/json", openApiJson);
    }

    private Reply clientError(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var principal = authenticate(exchange, true);
            var ip = ip(exchange);
            var body = jsonBody(exchange, MAX_ERROR_BODY);
            var payload = JsonCodec.parseObject(body);
            for (var key : payload.keySet()) {
                if (!List.of("message", "stack", "info", "url").contains(key)) {
                    throw Problems.of("'" + key + "' is unknown", Optional.of(key));
                }
            }
            var message = optionalText(payload, "message", 1000).filter(s -> !s.isEmpty()).orElse("Unknown error");
            var stack = optionalText(payload, "stack", 4000);
            var info = optionalText(payload, "info", 1000);
            var url = optionalText(payload, "url", 500);
            blade.statement(() -> {
                RateLimiter.take(ERROR_LIMIT, "blade/errors", Optional.empty(), ip);
                return null;
            });
            blade.recordError(principal.map(Users.Principal::user), message, stack, info, url);
            return Reply.empty(204);
        });
    }

    private static Optional<String> optionalText(Map<String, Object> map, String key, int maxLen) {
        if (!map.containsKey(key) || map.get(key) == null) return Optional.empty();
        if (!(map.get(key) instanceof String text)) throw Problems.of("'" + key + "' must be text", Optional.of(key));
        return Optional.of(text.length() > maxLen ? text.substring(0, maxLen) : text);
    }

    /** Resolves caller by Bearer token or session cookie, enforcing CSRF whenever a cookie is present. */
    Optional<Users.Principal> authenticate(HttpExchange exchange, boolean isWrite) throws Exception {
        var sessionCookie = cookie(exchange);
        if (sessionCookie.isPresent()) {
            checkCookieOrigin(exchange, isWrite);
        }
        var header = exchange.getRequestHeaders().getFirst("Authorization");
        if (header == null) {
            if (sessionCookie.isEmpty()) return Optional.empty();
            var found = blade.sessionByCookie(sessionCookie.get()); // an old cookie is as good as none
            if (found.isPresent() && found.get().renewed()) {
                setCookie(exchange, COOKIE, sessionCookie.get(), Bridge.isGuest(found.get().user()) ? GUEST_MAX_AGE : SESSION_MAX_AGE);
            }
            Logs.setUser(found.map(Users.Principal::user));
            return found;
        }
        var principal = header.startsWith("Bearer ") ? blade.principalByBearer(header.substring(7)) : Optional.<Users.Principal>empty();
        if (principal.isEmpty()) throw new Refused(401, "This token is not valid. Sign in again.");
        Logs.setUser(principal.map(Users.Principal::user));
        return principal;
    }

    static Optional<String> cookie(HttpExchange exchange) {
        return cookie(exchange, COOKIE);
    }

    static Optional<String> cookie(HttpExchange exchange, String name) {
        for (var header : exchange.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (var pair : header.split(";")) {
                var parts = pair.strip().split("=", 2);
                if (parts.length == 2 && parts[0].equals(name) && !parts[1].isEmpty()) return Optional.of(parts[1]);
            }
        }
        return Optional.empty();
    }

    private void setSessionCookie(HttpExchange exchange, String token) {
        setCookie(exchange, COOKIE, token, SESSION_MAX_AGE);
    }

    private void clearSessionCookie(HttpExchange exchange) {
        setCookie(exchange, COOKIE, "", 0);
    }

    void setCookie(HttpExchange exchange, String name, String value, int maxAge) {
        exchange.getResponseHeaders().add("Set-Cookie",
                name + "=" + value + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" + maxAge + (blade.online ? "; Secure" : ""));
    }

    /** A browser sends the cookie with whatever a page asks for, so a write must show that it comes from our own page. */
    void checkCookieOrigin(HttpExchange exchange, boolean isWrite) throws Refused {
        if (!isWrite) return;
        var headers = exchange.getRequestHeaders();
        if (exchange.getRequestMethod().equals("GET")) {
            if (!"navigate".equals(headers.getFirst("Sec-Fetch-Mode"))) {
                throw new Refused(403, "A GET write with a cookie must use top-level navigation (Sec-Fetch-Mode: navigate)");
            }
            return;
        }
        if (matchCorsOrigin(exchange).filter(CorsMatch::credentials).isPresent()) return;
        var secFetchSite = headers.getFirst("Sec-Fetch-Site");
        if (secFetchSite != null) {
            if (!secFetchSite.equals("same-origin")) {
                throw new Refused(403, "A write with a cookie must have Sec-Fetch-Site: same-origin");
            }
            return;
        }
        var origin = headers.getFirst("Origin");
        var host = headers.getFirst("Host");
        boolean matchingOrigin = origin != null && (origin.equals("http://" + host) || (blade.online && origin.equals("https://" + host)));
        if (!matchingOrigin) {
            throw new Refused(403, "A write with a cookie must come from this site's own page, with Sec-Fetch-Site: same-origin or matching Origin");
        }
    }

    String ip(HttpExchange exchange) {
        if (blade.proxies > 0) {
            if (blade.ipHeader.isPresent()) {
                var candidate = firstIp(exchange.getRequestHeaders().getFirst(blade.ipHeader.get()));
                if (!candidate.isEmpty()) return candidate;
            }
            var xffHeaders = exchange.getRequestHeaders().get("X-Forwarded-For");
            if (xffHeaders != null && !xffHeaders.isEmpty()) {
                var parts = new ArrayList<String>();
                for (var header : xffHeaders) {
                    if (header == null || header.isBlank()) continue;
                    for (var part : header.split(",")) {
                        var cleaned = cleanIp(part);
                        if (!cleaned.isEmpty()) parts.add(cleaned);
                    }
                }
                if (!parts.isEmpty()) {
                    int idx = Math.max(0, parts.size() - blade.proxies);
                    return parts.get(idx);
                }
            }
        }
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    private static String firstIp(String raw) {
        if (raw == null || raw.isBlank()) return "";
        int comma = raw.indexOf(',');
        return cleanIp(comma >= 0 ? raw.substring(0, comma) : raw);
    }

    private static String cleanIp(String raw) {
        if (raw == null) return "";
        var s = raw.strip();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1).strip();
        }
        if (s.startsWith("[")) {
            int close = s.indexOf(']');
            if (close > 1) s = s.substring(1, close);
        } else {
            int firstColon = s.indexOf(':');
            if (firstColon > 0 && firstColon == s.lastIndexOf(':')) {
                s = s.substring(0, firstColon);
            }
        }
        if (s.isEmpty() || s.length() > 64) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == '.' || c == ':')) {
                return "";
            }
        }
        return s;
    }

    /** A visitor of a GUEST action who is not signed in becomes a guest, kept by a cookie. */
    private Optional<Users.Principal> guest(HttpExchange exchange) throws Exception {
        var token = blade.guest(ip(exchange));
        setCookie(exchange, COOKIE, token, GUEST_MAX_AGE);
        var found = blade.sessionByCookie(token);
        Logs.setUser(found.map(Users.Principal::user));
        return found;
    }

    private Users.Principal signedIn(HttpExchange exchange, boolean isWrite) throws Exception {
        var p = authenticate(exchange, isWrite).orElseThrow(() -> new Refused(401, "Sign in first"));
        if (p.pending2fa()) throw new Refused(401, "Complete two-factor verification first");
        checkTwoFactorSetUp(p);
        return p;
    }

    /** Takes any request as it is. The action checks the signature. */
    private Reply webhook(HttpExchange exchange, Action action) throws Exception {
        requireMethod(exchange, "POST");
        var queryMap = query(exchange.getRequestURI().getRawQuery());
        var request = Bridge.newRequest(body(exchange, MAX_BODY), exchange.getRequestHeaders()::getFirst,
                k -> queryMap.containsKey(k) ? queryMap.get(k).getFirst() : null, ip(exchange));
        return answer(() -> call(action, new Call(Map.of(), Optional.empty(), Optional.empty(), ip(exchange)), request));
    }

    private Reply action(HttpExchange exchange, Action action, Map<String, String> pathParams) throws Exception {
        return answer(() -> {
            var principal = authenticate(exchange, action.write());
            if (principal.isPresent() && principal.get().pending2fa()) {
                if (action.who() != Who.EVERYONE) throw new Refused(401, "Complete two-factor verification first");
                principal = Optional.empty();
            }
            // In person is how one sets up two-factor login; admin console actions still require 2FA when enforced.
            if (principal.isPresent() && action.who() != Who.EVERYONE && (!action.inPerson() || action.who() == Who.ADMIN)) {
                checkTwoFactorSetUp(principal.get());
            }
            if (principal.isEmpty() && action.who() == Who.GUEST) principal = guest(exchange);
            var user = principal.map(Users.Principal::user);
            // Not kept for a repeat when in person: the call has passwords, and the answer new tokens and recovery codes.
            var key = action.inPerson() ? Optional.<String>empty() : Optional.ofNullable(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            ScopedValue.CallableOp<Reply, Exception> run = () -> {
                if (!action.allows(user)) throw refusal(user, action);
                var clientIp = ip(exchange);
                var req = action.takes(Request.class) ? Bridge.newRequest("", exchange.getRequestHeaders(), query(exchange.getRequestURI().getRawQuery()), clientIp) : null;
                return req == null
                        ? call(action, new Call(extractArguments(exchange, action, pathParams), key, user, clientIp))
                        : call(action, new Call(extractArguments(exchange, action, pathParams), key, user, clientIp), req);
            };
            var person = principal.filter(one -> action.inPerson()
                    && one.kind() != Users.AuthKind.API_TOKEN
                    && (action.who() != Who.ADMIN || one.isBrowserSession()));
            return person.isPresent() ? ScopedValue.where(Sessions.CURRENT, person.get()).call(run) : run.call();
        });
    }

    private static Map<String, Object> extractArguments(HttpExchange exchange, Action action, Map<String, String> pathParams)
            throws IOException, Refused {
        var arguments = new LinkedHashMap<String, Object>();
        if (exchange.getRequestMethod().equals("GET")) {
            var queryParams = query(exchange.getRequestURI().getRawQuery());
            for (var name : action.route().paramNames()) {
                if (queryParams.containsKey(name)) throw Problems.of("'" + name + "' is already in the path", Optional.of(name));
            }
            arguments.putAll(action.nonPathFields().fromQuery(queryParams));
        } else {
            Map<String, Object> bodyMap;
            boolean allowEmptyDelete = exchange.getRequestMethod().equals("DELETE")
                    && !exchange.getRequestHeaders().containsKey("Content-Type")
                    && action.nonPathFields().list().stream().allMatch(field -> field.kind() instanceof Types.OptionalOf);
            if (allowEmptyDelete) {
                var raw = body(exchange, MAX_BODY);
                if (!raw.isEmpty()) throw new Refused(415, "Send JSON with the header Content-Type: application/json");
                bodyMap = Map.of();
            } else {
                bodyMap = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            }
            for (var name : action.route().paramNames()) {
                if (bodyMap.containsKey(name)) throw Problems.of("'" + name + "' is already in the path", Optional.of(name));
            }
            arguments.putAll(bodyMap);
        }
        for (var entry : pathParams.entrySet()) {
            var field = action.fields().list().stream().filter(f -> f.name().equals(entry.getKey())).findFirst().orElseThrow();
            arguments.put(entry.getKey(), Types.fromQuery(field.kind(), List.of(entry.getValue()), entry.getKey()));
        }
        return arguments;
    }

    private static Refused refusal(Optional<User> user, Action action) {
        if (user.isEmpty()) return new Refused(401, "Sign in first");
        if (Bridge.isGuest(user.get())) return new Refused(401, "Sign up first");
        if (action.inPerson()) return new Refused(403, "A token calls actions, and nothing else. A person does this, signed in.");
        if (!action.role().isEmpty()) return new Refused(403, "Only users with role '" + action.role() + "' or admins can do this");
        return new Refused(403, "Only an admin can do this");
    }

    /** An IOException of the program is a failure like any other; a plain one here means that the caller went away. */
    private Reply call(Action action, Call call, Object... given) throws Exception {
        try {
            return switch (blade.call(action, call, given)) {
                case Answer.Done _ when action.result() == Types.NOTHING -> Reply.empty(204);
                case Answer.Done(var json) -> Reply.text(200, "application/json", json);
                case Answer.Responded(var response) -> Reply.of(response);
                case Answer.FileReply(var upload) -> Reply.file(upload.type(), upload.name(), upload.bytes());
                case Answer.NotOver job -> {
                    Logs.setJob(job.job());
                    yield Reply.json(202, job.toJson());
                }
            };
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Reply job(HttpExchange exchange, String rest) throws Exception {
        if (rest.endsWith("/events")) {
            var idText = rest.substring(0, rest.length() - "/events".length());
            if (!idText.matches("[0-9]{1,18}")) throw new Refused(404, "There is no job " + idText);
            requireMethod(exchange, "GET");
            long jobId = Long.parseLong(idText);
            Logs.setJob(jobId);
            return answer(() -> {
                var p = signedIn(exchange, false);
                streamJobEvents(exchange, jobId, p.user());
                return null;
            });
        }
        if (!rest.matches("[0-9]{1,18}")) throw new Refused(404, "There is no job " + rest);
        long jobId = Long.parseLong(rest);
        Logs.setJob(jobId);
        return answer(() -> {
            if (exchange.getRequestMethod().equals("POST")) {
                var p = signedIn(exchange, true);
                var key = Optional.ofNullable(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
                blade.jobs.settle(jobId, p.user(), JsonCodec.parseObject(jsonBody(exchange, MAX_BODY)), key);
                return Reply.empty(204);
            }
            requireMethod(exchange, "GET");
            var p = signedIn(exchange, false);
            return Reply.json(200, blade.jobs.show(jobId, p.user()));
        });
    }

    private void streamJobEvents(HttpExchange exchange, long jobId, User user) throws Exception {
        try (var sub = blade.events.subscribe(jobId)) {
            var snapshot = blade.jobs.snapshotForUser(jobId, user); // permission + initial steps & state in one DB statement

            var headers = exchange.getResponseHeaders();
            headers.set("Content-Type", "text/event-stream; charset=utf-8");
            headers.set("Cache-Control", "no-cache, no-store");
            headers.set("X-Accel-Buffering", "no");
            headers.set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
            headers.set("X-Frame-Options", "DENY");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("X-Blade-Version", blade.version);
            headers.set("Request-Id", Logs.requestId().orElseGet(() -> UUID.randomUUID().toString()));
            exchange.sendResponseHeaders(200, 0);

            var out = exchange.getResponseBody();
            var lastStepData = new java.util.HashMap<Integer, String>();
            for (var step : snapshot.steps()) {
                var ev = JobEvents.stepEvent(step);
                lastStepData.put(step.position(), ev.data());
                writeSse(out, ev.formatSse());
            }
            var initialState = JobEvents.stateEvent(snapshot.entry());
            String lastStateData = initialState.data();
            writeSse(out, initialState.formatSse());
            out.flush();
            if (initialState.terminal()) return;

            final long keepaliveNanos = 15_000_000_000L;
            long lastWrite = System.nanoTime();
            while (!blade.events.isClosed()) {
                long remainingMs = Math.max(1L, (keepaliveNanos - (System.nanoTime() - lastWrite)) / 1_000_000L);
                var ev = sub.poll(remainingMs, java.util.concurrent.TimeUnit.MILLISECONDS);
                boolean wrote = false;
                if (ev != null) {
                    if (sub.isCloseSignal(ev)) break;
                    boolean done = false;
                    while (ev != null) {
                        if (sub.isCloseSignal(ev)) { done = true; break; }
                        if (ev.type().equals("step")) {
                            var obj = JsonCodec.parseObject(ev.data());
                            int idx = ((Number) obj.get("index")).intValue();
                            if (!ev.data().equals(lastStepData.get(idx))) {
                                lastStepData.put(idx, ev.data());
                                writeSse(out, ev.formatSse());
                                wrote = true;
                            }
                        } else if (ev.type().equals("state")) {
                            if (!ev.data().equals(lastStateData)) {
                                lastStateData = ev.data();
                                writeSse(out, ev.formatSse());
                                wrote = true;
                            }
                            if (ev.terminal()) { done = true; break; }
                        } else {
                            writeSse(out, ev.formatSse());
                            wrote = true;
                        }
                        ev = sub.poll(0, java.util.concurrent.TimeUnit.MILLISECONDS);
                    }
                    if (wrote) {
                        out.flush();
                        lastWrite = System.nanoTime();
                    }
                    if (done) break;
                }

                long now = System.nanoTime();
                if (now - lastWrite >= keepaliveNanos) {
                    writeSse(out, ": keepalive\n\n");
                    out.flush();
                    lastWrite = now;
                }
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    private static void writeSse(java.io.OutputStream out, String frame) throws IOException {
        out.write(frame.getBytes(StandardCharsets.UTF_8));
    }

    private static Reply answer(Callable<Reply> work) throws Exception {
        try {
            return work.call();
        } catch (Problem e) {
            return Reply.json(Problems.status(e), Problems.body(e));
        } catch (Users.Unauthorized e) {
            return Reply.error(401, e.getMessage());
        } catch (Database.Busy | SettingsStore.Unset | Crypto.Unreadable e) {
            return Reply.error(503, e.getMessage());
        } catch (Limit.Reached e) {
            return Reply.error(429, e.getMessage());
        } catch (FilesStore.QuotaExceeded e) {
            return Reply.error(413, e.getMessage());
        }
    }

    private static boolean hasUpload(Types.Fields fields) {
        var seen = new java.util.HashSet<Class<?>>();
        for (var field : fields.list()) {
            if (hasUpload(field.kind(), seen)) return true;
        }
        return false;
    }

    private static boolean hasUpload(Types.Kind kind, java.util.Set<Class<?>> seen) {
        return switch (kind) {
            case Types.UploadOf _ -> true;
            case Types.OptionalOf(var item) -> hasUpload(item, seen);
            case Types.ListOf(var item) -> hasUpload(item, seen);
            case Types.MapOf(var item) -> hasUpload(item, seen);
            case Types.RecordOf record -> seen.add(record.type()) && record.fields().list().stream().anyMatch(f -> hasUpload(f.kind(), seen));
            case Types.Scalar<?, ?> _, Types.AnyJson _, Types.ResponseOf _ -> false;
        };
    }

    private Reply uploadFile(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var principal = authenticate(exchange, true);
            if (principal.isEmpty() && allowsGuestUpload) principal = guest(exchange);
            if (principal.isEmpty()) throw new Refused(401, "Sign in first");
            if (principal.get().pending2fa()) throw new Refused(401, "Complete two-factor verification first");
            if (!Bridge.isGuest(principal.get().user())) checkTwoFactorSetUp(principal.get());
            var rawFilename = exchange.getRequestHeaders().getFirst("X-Filename");
            var filename = rawFilename == null ? "file" : decode(rawFilename);
            var contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            var length = exchange.getRequestHeaders().getFirst("Content-Length");
            if (length != null && length.matches("[0-9]{1,18}")) { // refused before 25 MB are read for nothing
                long declared = Long.parseLong(length);
                try {
                    if (declared > FilesStore.MAX_FILE_BYTES) throw new Refused(413, "File is larger than 25 MB");
                    blade.files.checkRoom(principal.get().user(), declared);
                } catch (Refused | FilesStore.QuotaExceeded e) {
                    drain(exchange.getRequestBody());
                    throw e;
                }
            }
            if (!uploads.tryAcquire(2, TimeUnit.SECONDS)) {
                drain(exchange.getRequestBody());
                throw new Refused(503, "Too many files are being uploaded right now. Try again in a moment.");
            }
            try {
                var bytes = rawBytes(exchange, FilesStore.MAX_FILE_BYTES);
                var id = blade.files.upload(principal.get().user(), filename, contentType, bytes);
                return Reply.json(200, JsonCodec.object("id", id.toString()));
            } finally {
                uploads.release();
            }
        });
    }

    private Reply presignFile(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        return answer(() -> {
            var principal = authenticate(exchange, true);
            if (principal.isEmpty() && allowsGuestUpload) principal = guest(exchange);
            if (principal.isEmpty()) throw new Refused(401, "Sign in first");
            if (principal.get().pending2fa()) throw new Refused(401, "Complete two-factor verification first");
            if (!Bridge.isGuest(principal.get().user())) checkTwoFactorSetUp(principal.get());
            var body = JsonCodec.parseObject(jsonBody(exchange, MAX_BODY));
            return Reply.json(200, blade.files.presign(principal.get().user(), body));
        });
    }

    private Reply downloadFile(HttpExchange exchange, String idText) throws Exception {
        requireMethod(exchange, "GET");
        UUID id;
        try {
            id = UUID.fromString(idText);
            if (!id.toString().equalsIgnoreCase(idText)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw new Refused(404, "There is no file '" + idText + "'");
        }
        return answer(() -> {
            var qs = query(exchange.getRequestURI().getRawQuery());
            var exp = qs.containsKey("exp") && !qs.get("exp").isEmpty() ? qs.get("exp").getFirst() : null;
            var sig = qs.containsKey("sig") && !qs.get("sig").isEmpty() ? qs.get("sig").getFirst() : null;
            var file = blade.files.verifyAndDownload(id, exp, sig);
            return Reply.file(file.contentType(), file.name(), file.data());
        });
    }

    private static byte[] rawBytes(HttpExchange exchange, int maxBytes) throws IOException, Refused {
        var in = exchange.getRequestBody();
        var bytes = in.readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes) {
            drain(in);
            throw new Refused(413, "File is larger than 25 MB");
        }
        return bytes;
    }

    static void requireMethod(HttpExchange exchange, String method) throws Refused {
        if (exchange.getRequestMethod().equals(method)) return;
        exchange.getResponseHeaders().set("Allow", method);
        throw new Refused(405, "Use " + method + " here");
    }

    static String jsonBody(HttpExchange exchange, int maxBytes) throws IOException, Refused {
        var type = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")).split(";")[0].strip();
        if (!type.equalsIgnoreCase("application/json")) {
            throw new Refused(415, "Send JSON with the header Content-Type: application/json");
        }
        return body(exchange, maxBytes);
    }

    static String body(HttpExchange exchange, int maxBytes) throws IOException, Refused {
        var in = exchange.getRequestBody();
        var bytes = in.readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes) {
            drain(in);
            throw new Refused(413, "The request is larger than " + (maxBytes == MAX_BODY ? "1 MB" : maxBytes + " bytes"));
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new Refused(400, "The request is not valid UTF-8");
        }
    }

    /** Closing on a caller that is still sending can lose the answer, so some of the rest is thrown away first. */
    private static void drain(InputStream in) throws IOException {
        var ignored = new byte[8192];
        int drained = 0;
        int read = 0;
        while (read >= 0 && drained < DRAIN_LIMIT) {
            read = in.read(ignored);
            drained += read;
        }
    }

    static Map<String, List<String>> query(String query) throws Refused {
        var texts = new LinkedHashMap<String, List<String>>();
        for (var pair : query == null || query.isEmpty() ? new String[0] : query.split("&")) {
            var parts = pair.split("=", 2);
            texts.computeIfAbsent(decode(parts[0]), k -> new ArrayList<>()).add(parts.length == 2 ? decode(parts[1]) : "");
        }
        return texts;
    }

    private static String decode(String text) throws Refused {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new Refused(400, "The URL has a broken % escape");
        }
    }

    private void send(HttpExchange exchange, Reply reply, String requestId) throws IOException {
        var headers = exchange.getResponseHeaders();
        for (var entry : reply.headers().entrySet()) headers.set(entry.getKey(), entry.getValue());
        headers.set("Content-Security-Policy", reply.csp() != null ? reply.csp() : "default-src 'none'; frame-ancestors 'none'");
        headers.set("X-Frame-Options", "DENY");
        headers.set("X-Content-Type-Options", "nosniff");
        if (!headers.containsKey("Cache-Control")) headers.set("Cache-Control", "no-store");
        headers.set("X-Blade-Version", blade.version);
        headers.set("Request-Id", requestId);
        var bytes = reply.body();
        if (bytes.length > 0 && !reply.contentType().isEmpty()) headers.set("Content-Type", reply.contentType());
        boolean empty = bytes.length == 0 || exchange.getRequestMethod().equals("HEAD");
        exchange.sendResponseHeaders(reply.status(), empty ? -1 : bytes.length);
        if (!empty) exchange.getResponseBody().write(bytes);
    }
}
