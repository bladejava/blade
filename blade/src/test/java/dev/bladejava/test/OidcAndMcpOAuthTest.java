package dev.bladejava.test;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.oauth2.sdk.pkce.CodeChallenge;
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod;
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier;
import com.sun.net.httpserver.HttpServer;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.model.InPerson;
import dev.bladejava.internal.web.OAuthServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static dev.bladejava.Who.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OidcAndMcpOAuthTest {

    public static class OAuthTestApp {
        @Read(USER)
        public String whoami(User user) {
            return user.id() + ":" + user.name();
        }

        @Write(USER)
        public String echo(User user, String text) {
            return user.name() + " said " + text;
        }

        @InPerson
        @Write(USER)
        public String dangerAction(User user) {
            return "danger:" + user.id();
        }
    }

    /** Minimal local OIDC IdP with real RSA JWKS, PKCE S256 verification, and configurable attack modes. */
    private static final class MockOidcIdp implements AutoCloseable {
        enum Mode { VALID, BAD_SIGNATURE, WRONG_ISSUER, WRONG_AUDIENCE, WRONG_NONCE, ALG_NONE }

        private final HttpServer server;
        private final RSAKey goodKey;
        private final RSAKey rogueKey;
        private final String issuer;
        private final String expectedClientId;
        private final String expectedClientSecret;
        private final ConcurrentHashMap<String, AuthGrant> grants = new ConcurrentHashMap<>();
        private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.VALID);
        private volatile String subject = "oidc-sub-42";
        private volatile String displayName = "Alice OIDC";
        private volatile String email = "alice@example.com";

        private record AuthGrant(String codeChallenge, String nonce, String redirectUri) {}

        MockOidcIdp(String clientId, String clientSecret) throws Exception {
            this.expectedClientId = clientId;
            this.expectedClientSecret = clientSecret;
            this.goodKey = new RSAKeyGenerator(2048).keyID("good-key-1").generate();
            this.rogueKey = new RSAKeyGenerator(2048).keyID("good-key-1").generate();
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.issuer = "http://127.0.0.1:" + server.getAddress().getPort();

            server.createContext("/.well-known/openid-configuration", ex -> {
                String json = """
                        {
                          "issuer": "%s",
                          "authorization_endpoint": "%s/authorize",
                          "token_endpoint": "%s/token",
                          "jwks_uri": "%s/jwks",
                          "response_types_supported": ["code"],
                          "subject_types_supported": ["public"],
                          "id_token_signing_alg_values_supported": ["RS256"]
                        }""".formatted(issuer, issuer, issuer, issuer);
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(200, bytes.length);
                ex.getResponseBody().write(bytes);
                ex.close();
            });

            server.createContext("/jwks", ex -> {
                byte[] bytes = new JWKSet(goodKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(200, bytes.length);
                ex.getResponseBody().write(bytes);
                ex.close();
            });

            server.createContext("/token", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var form = parseQuery(body);
                String authHeader = ex.getRequestHeaders().getFirst("Authorization");
                String expectedAuth = "Basic " + java.util.Base64.getEncoder()
                        .encodeToString((expectedClientId + ":" + expectedClientSecret).getBytes(StandardCharsets.UTF_8));
                if (!expectedAuth.equals(authHeader)) {
                    sendJson(ex, 401, "{\"error\":\"invalid_client\"}");
                    return;
                }
                String code = form.getOrDefault("code", "");
                String verifier = form.getOrDefault("code_verifier", "");
                String redirectUri = form.getOrDefault("redirect_uri", "");
                AuthGrant grant = grants.remove(code);
                if (grant == null || !grant.redirectUri.equals(redirectUri)) {
                    sendJson(ex, 400, "{\"error\":\"invalid_grant\"}");
                    return;
                }
                String computed = CodeChallenge.compute(CodeChallengeMethod.S256, new CodeVerifier(verifier)).getValue();
                if (!computed.equals(grant.codeChallenge)) {
                    sendJson(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"PKCE mismatch\"}");
                    return;
                }
                try {
                    String idToken = mintIdToken(grant.nonce);
                    String resp = "{\"access_token\":\"idp-tok\",\"token_type\":\"Bearer\",\"expires_in\":3600,\"id_token\":\"" + idToken + "\"}";
                    sendJson(ex, 200, resp);
                } catch (Exception e) {
                    sendJson(ex, 500, "{\"error\":\"server_error\"}");
                }
            });
            server.start();
        }

        String issuer() { return issuer; }

        void setMode(Mode m) { mode.set(m); }

        String issueCodeForAuthUrl(String authUrl) {
            var params = parseQuery(URI.create(authUrl).getRawQuery());
            assertEquals("S256", params.get("code_challenge_method"), "OIDC request must use PKCE S256");
            assertNotNull(params.get("code_challenge"));
            assertNotNull(params.get("nonce"));
            String code = "idp-code-" + java.util.UUID.randomUUID();
            grants.put(code, new AuthGrant(params.get("code_challenge"), params.get("nonce"), params.get("redirect_uri")));
            return code;
        }

        private String mintIdToken(String nonce) throws Exception {
            var now = Instant.now();
            Mode currentMode = mode.get();
            var claims = new JWTClaimsSet.Builder()
                    .issuer(currentMode == Mode.WRONG_ISSUER ? "https://evil.example" : issuer)
                    .subject(subject)
                    .audience(currentMode == Mode.WRONG_AUDIENCE ? "other-client-id" : expectedClientId)
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plusSeconds(600)))
                    .claim("nonce", currentMode == Mode.WRONG_NONCE ? "wrong-nonce" : nonce)
                    .claim("name", displayName)
                    .claim("email", email)
                    .build();
            if (currentMode == Mode.ALG_NONE) {
                return new PlainJWT(claims).serialize();
            }
            RSAKey signingKey = currentMode == Mode.BAD_SIGNATURE ? rogueKey : goodKey;
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(signingKey));
            return jwt.serialize();
        }

        private static void sendJson(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws java.io.IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        }

        @Override
        public void close() { server.stop(0); }
    }

    @Test
    void googleAndOidcLoginNeverMergeByEmailAndSupportDynamicSettings() throws Exception {
        try (var googleIdp = new MockOidcIdp("g-client-1", "g-secret-1");
             var genericIdp = new MockOidcIdp("o-client-1", "o-secret-1")) {
            var db = Server.make().withoutAutoAdmin().env(Map.of(
                    "GOOGLE_CLIENT_ID", "g-client-1",
                    "GOOGLE_CLIENT_SECRET", "g-secret-1",
                    "GOOGLE_OIDC_URL", googleIdp.issuer()));
            try (var blade = db.run(new OAuthTestApp())) {
                // 1) Password user with alice@example.com
                var signup = TestSupport.request(blade.port(), "POST", "/api/blade/signup",
                        Map.of("Content-Type", "application/json"),
                        "{\"name\":\"Alice Password\",\"email\":\"alice@example.com\",\"password\":\"super-secret-pw1\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, signup.status, signup.body());
                long passwordUserId = ((Number) signup.jsonObject().get("id")).longValue();
                String adminCookie = firstCookie(signup);

                // /api/blade/logins exposes google, not oidc yet
                var logins1 = TestSupport.request(blade.port(), "GET", "/api/blade/logins", Map.of(), new byte[0]);
                assertEquals(200, logins1.status);
                var names1 = TestSupport.Json.asArray(logins1.jsonObject().get("logins")).stream()
                        .map(o -> TestSupport.Json.asString(TestSupport.Json.asObject(o).get("name"))).toList();
                assertTrue(names1.contains("google"), names1.toString());
                assertFalse(names1.contains("oidc"), names1.toString());

                // 2) Sign in via Google with the SAME email alice@example.com -> MUST create a distinct user, NEVER merge!
                var start = TestSupport.request(blade.port(), "GET", "/api/blade/login/google", Map.of(), new byte[0]);
                assertEquals(302, start.status, start.body());
                String browserCookie = firstCookie(start);
                String authUrl = start.header("location");
                assertTrue(authUrl.startsWith(googleIdp.issuer() + "/authorize?"), authUrl);
                String state = parseQuery(URI.create(authUrl).getRawQuery()).get("state");
                String code = googleIdp.issueCodeForAuthUrl(authUrl);

                var cb = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/google/callback?code=" + enc(code) + "&state=" + enc(state),
                        Map.of("Cookie", browserCookie, "Accept", "application/json", "Sec-Fetch-Site", "cross-site"),
                        new byte[0]);
                assertEquals(200, cb.status, cb.body());
                long googleUserId = ((Number) cb.jsonObject().get("id")).longValue();
                assertNotEquals(passwordUserId, googleUserId, "Google OIDC login MUST NEVER auto-merge by email!");
                assertEquals("Alice OIDC", cb.jsonObject().get("name"));

                // Verify logins view records (googleUserId, "google", "oidc-sub-42")
                try (var conn = DriverManager.getConnection(db.jdbc());
                     var st = conn.createStatement();
                     var rs = st.executeQuery("select user_id, login, login_id from logins where login = 'google'")) {
                    assertTrue(rs.next());
                    assertEquals(googleUserId, rs.getLong(1));
                    assertEquals("google", rs.getString(2));
                    assertEquals("oidc-sub-42", rs.getString(3));
                }

                // 3) Repeat Google login signs back into the SAME googleUserId
                var start2 = TestSupport.request(blade.port(), "GET", "/api/blade/login/google", Map.of(), new byte[0]);
                String browserCookie2 = firstCookie(start2);
                String authUrl2 = start2.header("location");
                String state2 = parseQuery(URI.create(authUrl2).getRawQuery()).get("state");
                String code2 = googleIdp.issueCodeForAuthUrl(authUrl2);
                var cb2 = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/google/callback?code=" + enc(code2) + "&state=" + enc(state2),
                        Map.of("Cookie", browserCookie2, "Accept", "application/json"),
                        new byte[0]);
                assertEquals(200, cb2.status, cb2.body());
                assertEquals(googleUserId, ((Number) cb2.jsonObject().get("id")).longValue());

                // 4) Configure generic OIDC dynamically via /api/blade/settings/blade (no restart)
                var saveSettings = TestSupport.request(blade.port(), "POST", "/api/blade/settings/blade",
                        Map.of("Cookie", adminCookie, "Sec-Fetch-Site", "same-origin", "Content-Type", "application/json"),
                        ("{\"version\":0,\"values\":{\"oidcUrl\":\"" + genericIdp.issuer()
                                + "\",\"oidcClientId\":\"o-client-1\",\"oidcClientSecret\":\"o-secret-1\"}}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, saveSettings.status, saveSettings.body());

                var logins2 = TestSupport.request(blade.port(), "GET", "/api/blade/logins", Map.of(), new byte[0]);
                var names2 = TestSupport.Json.asArray(logins2.jsonObject().get("logins")).stream()
                        .map(o -> TestSupport.Json.asString(TestSupport.Json.asObject(o).get("name"))).toList();
                assertTrue(names2.contains("oidc"), names2.toString());

                // Complete generic OIDC login
                var oStart = TestSupport.request(blade.port(), "GET", "/api/blade/login/oidc", Map.of(), new byte[0]);
                assertEquals(302, oStart.status, oStart.body());
                String oBrowser = firstCookie(oStart);
                String oAuthUrl = oStart.header("location");
                String oState = parseQuery(URI.create(oAuthUrl).getRawQuery()).get("state");
                String oCode = genericIdp.issueCodeForAuthUrl(oAuthUrl);
                var oCb = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/oidc/callback?code=" + enc(oCode) + "&state=" + enc(oState),
                        Map.of("Cookie", oBrowser, "Accept", "application/json"),
                        new byte[0]);
                assertEquals(200, oCb.status, oCb.body());
                long oidcUserId = ((Number) oCb.jsonObject().get("id")).longValue();
                assertNotEquals(googleUserId, oidcUserId);
                assertNotEquals(passwordUserId, oidcUserId);

                // Contract §21: changing oidcUrl clears oidcClientSecret -> oidc becomes unconfigured
                var changeUrl = TestSupport.request(blade.port(), "POST", "/api/blade/settings/blade",
                        Map.of("Cookie", adminCookie, "Sec-Fetch-Site", "same-origin", "Content-Type", "application/json"),
                        "{\"version\":1,\"values\":{\"oidcUrl\":\"https://other.idp.example\"}}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, changeUrl.status, changeUrl.body());
                var logins3 = TestSupport.request(blade.port(), "GET", "/api/blade/logins", Map.of(), new byte[0]);
                var names3 = TestSupport.Json.asArray(logins3.jsonObject().get("logins")).stream()
                        .map(o -> TestSupport.Json.asString(TestSupport.Json.asObject(o).get("name"))).toList();
                assertFalse(names3.contains("oidc"), "Changing OIDC_URL must clear OIDC_CLIENT_SECRET");
            } finally {
                db.drop();
            }
        }
    }

    @Test
    void oidcLoginRejectsBrowserCsrfAndTamperedIdTokens() throws Exception {
        try (var idp = new MockOidcIdp("oidc-c", "oidc-s")) {
            // Also verify OIDC_ISSUER env alias works!
            var db = Server.make().withoutAutoAdmin().env(Map.of(
                    "OIDC_ISSUER", idp.issuer(),
                    "OIDC_CLIENT_ID", "oidc-c",
                    "OIDC_CLIENT_SECRET", "oidc-s"));
            try (var blade = db.run(new OAuthTestApp())) {
                // 1) Login CSRF: callback without matching blade_browser cookie MUST fail
                var s0 = TestSupport.request(blade.port(), "GET", "/api/blade/login/oidc", Map.of(), new byte[0]);
                String browser0 = firstCookie(s0);
                String authUrl0 = s0.header("location");
                String state0 = parseQuery(URI.create(authUrl0).getRawQuery()).get("state");
                String code0 = idp.issueCodeForAuthUrl(authUrl0);

                var csrfNoCookie = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/oidc/callback?code=" + enc(code0) + "&state=" + enc(state0),
                        Map.of("Accept", "application/json"), new byte[0]);
                assertEquals(400, csrfNoCookie.status, csrfNoCookie.body());

                var csrfWrongBrowser = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/oidc/callback?code=" + enc(code0) + "&state=" + enc(state0),
                        Map.of("Cookie", "blade_browser=attacker-browser", "Accept", "application/json"), new byte[0]);
                assertEquals(400, csrfWrongBrowser.status, csrfWrongBrowser.body());

                // Legitimate browser still works and consumes state; replay fails
                var ok = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/oidc/callback?code=" + enc(code0) + "&state=" + enc(state0),
                        Map.of("Cookie", browser0, "Accept", "application/json"), new byte[0]);
                assertEquals(200, ok.status, ok.body());

                var replay = TestSupport.request(blade.port(), "GET",
                        "/api/blade/login/oidc/callback?code=" + enc(code0) + "&state=" + enc(state0),
                        Map.of("Cookie", browser0, "Accept", "application/json"), new byte[0]);
                assertEquals(400, replay.status, replay.body());

                // 2) All ID Token forgery attacks MUST be rejected
                for (var attack : List.of(
                        MockOidcIdp.Mode.BAD_SIGNATURE,
                        MockOidcIdp.Mode.WRONG_ISSUER,
                        MockOidcIdp.Mode.WRONG_AUDIENCE,
                        MockOidcIdp.Mode.WRONG_NONCE,
                        MockOidcIdp.Mode.ALG_NONE)) {
                    idp.setMode(attack);
                    var st = TestSupport.request(blade.port(), "GET", "/api/blade/login/oidc", Map.of(), new byte[0]);
                    String bCookie = firstCookie(st);
                    String aUrl = st.header("location");
                    String stParam = parseQuery(URI.create(aUrl).getRawQuery()).get("state");
                    String cParam = idp.issueCodeForAuthUrl(aUrl);

                    var res = TestSupport.request(blade.port(), "GET",
                            "/api/blade/login/oidc/callback?code=" + enc(cParam) + "&state=" + enc(stParam),
                            Map.of("Cookie", bCookie, "Accept", "application/json"), new byte[0]);
                    assertEquals(400, res.status, "Expected attack " + attack + " to be rejected, got: " + res.body());
                }
            } finally {
                db.drop();
            }
        }
    }

    @Test
    void mcpOAuthFullFlowConsentMcpCallAndRevocation() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new OAuthTestApp())) {
            int port = blade.port();
            String origin = "http://127.0.0.1:" + port;

            // 1) Discovery endpoints (RFC 9728 + RFC 8414)
            var prm = TestSupport.request(port, "GET", "/.well-known/oauth-protected-resource", Map.of(), new byte[0]);
            assertEquals(200, prm.status, prm.body());
            assertEquals(origin + "/mcp", prm.jsonObject().get("resource"));
            assertEquals(List.of(origin), TestSupport.Json.asArray(prm.jsonObject().get("authorization_servers")));

            var prmMcp = TestSupport.request(port, "GET", "/.well-known/oauth-protected-resource/mcp", Map.of(), new byte[0]);
            assertEquals(200, prmMcp.status, prmMcp.body());

            var asm = TestSupport.request(port, "GET", "/.well-known/oauth-authorization-server", Map.of(), new byte[0]);
            assertEquals(200, asm.status, asm.body());
            assertEquals(origin, asm.jsonObject().get("issuer"));
            assertEquals(origin + "/oauth/authorize", asm.jsonObject().get("authorization_endpoint"));
            assertEquals(origin + "/oauth/token", asm.jsonObject().get("token_endpoint"));
            assertEquals(origin + "/oauth/register", asm.jsonObject().get("registration_endpoint"));
            assertEquals(origin + "/oauth/revoke", asm.jsonObject().get("revocation_endpoint"));
            assertEquals(List.of("S256"), TestSupport.Json.asArray(asm.jsonObject().get("code_challenge_methods_supported")));
            assertEquals(true, asm.jsonObject().get("client_id_metadata_document_supported"));

            // Invalid bearer on /mcp returns 401 with WWW-Authenticate resource_metadata
            var badMcp = TestSupport.request(port, "POST", "/mcp",
                    Map.of("Authorization", "Bearer blade_mcp_bogus", "Content-Type", "application/json"),
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(401, badMcp.status, badMcp.body());
            assertTrue(String.valueOf(badMcp.header("www-authenticate"))
                    .contains("resource_metadata=\"" + origin + "/.well-known/oauth-protected-resource\""),
                    "Missing WWW-Authenticate resource_metadata: " + badMcp.header("www-authenticate"));

            // 2) Dynamic client registration
            String redirectUri = "http://127.0.0.1:8765/callback";
            var reg = TestSupport.request(port, "POST", "/oauth/register",
                    Map.of("Content-Type", "application/json"),
                    ("{\"client_name\":\"Claude Desktop\",\"redirect_uris\":[\"" + redirectUri + "\"]}").getBytes(StandardCharsets.UTF_8));
            assertEquals(201, reg.status, reg.body());
            String clientId = TestSupport.Json.asString(reg.jsonObject().get("client_id"));
            assertTrue(clientId.startsWith("blade_cid_"), clientId);

            // 3) Unauthenticated GET /oauth/authorize redirects to /blade/login
            var verifier = new CodeVerifier();
            String challenge = CodeChallenge.compute(CodeChallengeMethod.S256, verifier).getValue();
            String authQuery = "response_type=code&client_id=" + enc(clientId)
                    + "&redirect_uri=" + enc(redirectUri)
                    + "&code_challenge=" + enc(challenge)
                    + "&code_challenge_method=S256&state=xyz123&scope=mcp";
            var unauth = TestSupport.request(port, "GET", "/oauth/authorize?" + authQuery,
                    Map.of("Sec-Fetch-Site", "cross-site"), new byte[0]);
            assertEquals(302, unauth.status, unauth.body());
            assertTrue(unauth.header("location").startsWith("/blade/login?next="), unauth.header("location"));

            // Sign up admin + normal user
            var adminSignup = TestSupport.request(port, "POST", "/api/blade/signup",
                    Map.of("Content-Type", "application/json"),
                    "{\"name\":\"Boss\",\"email\":\"boss@example.com\",\"password\":\"super-secret-pw1\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, adminSignup.status);
            String adminCookie = firstCookie(adminSignup);

            var userSignup = TestSupport.request(port, "POST", "/api/blade/signup",
                    Map.of("Content-Type", "application/json"),
                    "{\"name\":\"Bob\",\"email\":\"bob@example.com\",\"password\":\"super-secret-pw1\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, userSignup.status);
            long bobId = ((Number) userSignup.jsonObject().get("id")).longValue();
            String bobCookie = firstCookie(userSignup);

            // 4) Signed-in GET /oauth/authorize shows consent page with client name & callback domain
            var consent = TestSupport.request(port, "GET", "/oauth/authorize?" + authQuery,
                    Map.of("Cookie", bobCookie, "Sec-Fetch-Site", "cross-site"), new byte[0]);
            assertEquals(200, consent.status, consent.body());
            assertTrue(consent.body().contains("Claude Desktop"), consent.body());
            assertTrue(consent.body().contains("127.0.0.1:8765"), "Consent page must clearly show callback domain");
            String csrf1 = extractCsrf(consent.body());
            String browserCookie1 = extractCookie(consent, "blade_browser");

            // Test Deny first
            var denied = TestSupport.request(port, "POST", "/oauth/authorize",
                    Map.of("Cookie", bobCookie + "; " + browserCookie1,
                            "Sec-Fetch-Site", "same-origin",
                            "Content-Type", "application/x-www-form-urlencoded"),
                    ("csrf=" + enc(csrf1) + "&decision=deny").getBytes(StandardCharsets.UTF_8));
            assertEquals(302, denied.status, denied.body());
            var denyParams = parseQuery(URI.create(denied.header("location")).getRawQuery());
            assertEquals("access_denied", denyParams.get("error"));
            assertEquals("xyz123", denyParams.get("state"));

            // 5) Allow flow -> code -> token -> call /mcp as Bob
            String accessToken = issueMcpToken(port, bobCookie, clientId, redirectUri);
            assertTrue(accessToken.startsWith("blade_mcp_"), accessToken);

            var mcpCall = TestSupport.request(port, "POST", "/mcp",
                    Map.of("Authorization", "Bearer " + accessToken,
                            "Content-Type", "application/json",
                            "MCP-Protocol-Version", "2025-11-25"),
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"oAuthTestApp_whoami\",\"arguments\":{}}}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, mcpCall.status, mcpCall.body());
            assertTrue(mcpCall.body().contains(bobId + ":Bob"), mcpCall.body());

            // 6) List authorized apps & revoke via /api/blade/oauth/apps
            var appsRes = TestSupport.request(port, "GET", "/api/blade/oauth/apps",
                    Map.of("Cookie", bobCookie), new byte[0]);
            assertEquals(200, appsRes.status, appsRes.body());
            var apps = TestSupport.Json.asArray(appsRes.jsonObject().get("apps"));
            assertEquals(1, apps.size(), appsRes.body());
            var appObj = TestSupport.Json.asObject(apps.getFirst());
            assertEquals("Claude Desktop", appObj.get("name"));
            long appId = ((Number) appObj.get("id")).longValue();

            var revokeApp = TestSupport.request(port, "POST", "/api/blade/oauth/apps/" + appId + "/revoke",
                    Map.of("Cookie", bobCookie, "Sec-Fetch-Site", "same-origin"), new byte[0]);
            assertEquals(204, revokeApp.status, revokeApp.body());

            var afterRevoke = TestSupport.request(port, "POST", "/mcp",
                    Map.of("Authorization", "Bearer " + accessToken, "Content-Type", "application/json"),
                    "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"oAuthTestApp_whoami\",\"arguments\":{}}}".getBytes(StandardCharsets.UTF_8));
            assertEquals(401, afterRevoke.status, afterRevoke.body());

            // 7) RFC 7009 /oauth/revoke revokes token
            String token2 = issueMcpToken(port, bobCookie, clientId, redirectUri);
            var rev = TestSupport.request(port, "POST", "/oauth/revoke",
                    Map.of("Content-Type", "application/x-www-form-urlencoded"),
                    ("token=" + enc(token2)).getBytes(StandardCharsets.UTF_8));
            assertEquals(200, rev.status, rev.body());
            var afterRfcRevoke = TestSupport.request(port, "POST", "/mcp",
                    Map.of("Authorization", "Bearer " + token2, "Content-Type", "application/json"),
                    "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"oAuthTestApp_whoami\",\"arguments\":{}}}".getBytes(StandardCharsets.UTF_8));
            assertEquals(401, afterRfcRevoke.status, afterRfcRevoke.body());

            // 8) Blocking user immediately invalidates MCP OAuth token
            String token3 = issueMcpToken(port, bobCookie, clientId, redirectUri);
            var block = TestSupport.request(port, "POST", "/api/blade/admin/users/" + bobId + "/block",
                    Map.of("Cookie", adminCookie, "Sec-Fetch-Site", "same-origin", "Content-Type", "application/json"),
                    "{\"blocked\":true}".getBytes(StandardCharsets.UTF_8));
            assertEquals(204, block.status, block.body());
            var afterBlock = TestSupport.request(port, "POST", "/mcp",
                    Map.of("Authorization", "Bearer " + token3, "Content-Type", "application/json"),
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"oAuthTestApp_whoami\",\"arguments\":{}}}".getBytes(StandardCharsets.UTF_8));
            assertEquals(401, afterBlock.status, afterBlock.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void mcpOAuthSecurityAttacksAreRejected() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new OAuthTestApp())) {
            int port = blade.port();
            var signup = TestSupport.request(port, "POST", "/api/blade/signup",
                    Map.of("Content-Type", "application/json"),
                    "{\"name\":\"Admin\",\"email\":\"admin@example.com\",\"password\":\"super-secret-pw1\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, signup.status);
            String adminCookie = firstCookie(signup);

            String redirectUri = "http://127.0.0.1:9876/cb";
            var reg = TestSupport.request(port, "POST", "/oauth/register",
                    Map.of("Content-Type", "application/json"),
                    ("{\"client_name\":\"Test MCP\",\"redirect_uris\":[\"" + redirectUri + "\"]}").getBytes(StandardCharsets.UTF_8));
            assertEquals(201, reg.status);
            String clientId = TestSupport.Json.asString(reg.jsonObject().get("client_id"));

            // 1) Wrong redirect_uri on /oauth/authorize -> 400 (NO redirect!)
            var verifier = new CodeVerifier();
            String challenge = CodeChallenge.compute(CodeChallengeMethod.S256, verifier).getValue();
            var badRedirect = TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc(clientId)
                            + "&redirect_uri=" + enc("https://evil.example/steal")
                            + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256",
                    Map.of("Cookie", adminCookie), new byte[0]);
            assertEquals(400, badRedirect.status, badRedirect.body());
            assertEquals(null, badRedirect.header("location"), "Must never redirect to an unverified redirect_uri");

            // 2) Missing PKCE or plain PKCE -> 400
            var noPkce = TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri),
                    Map.of("Cookie", adminCookie), new byte[0]);
            assertEquals(400, noPkce.status, noPkce.body());

            var plainPkce = TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri)
                            + "&code_challenge=" + enc(verifier.getValue()) + "&code_challenge_method=plain",
                    Map.of("Cookie", adminCookie), new byte[0]);
            assertEquals(400, plainPkce.status, plainPkce.body());

            // 3) Cross-site CSRF on POST /oauth/authorize -> 403
            var consent = TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri)
                            + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256&state=s1",
                    Map.of("Cookie", adminCookie), new byte[0]);
            assertEquals(200, consent.status);
            String csrf = extractCsrf(consent.body());
            String browserCookie = extractCookie(consent, "blade_browser");

            var crossSitePost = TestSupport.request(port, "POST", "/oauth/authorize",
                    Map.of("Cookie", adminCookie + "; " + browserCookie,
                            "Sec-Fetch-Site", "cross-site",
                            "Content-Type", "application/x-www-form-urlencoded"),
                    ("csrf=" + enc(csrf) + "&decision=allow").getBytes(StandardCharsets.UTF_8));
            assertEquals(403, crossSitePost.status, crossSitePost.body());

            // 4) PKCE tampering & single-use code replay -> 400
            var allow = TestSupport.request(port, "POST", "/oauth/authorize",
                    Map.of("Cookie", adminCookie + "; " + browserCookie,
                            "Sec-Fetch-Site", "same-origin",
                            "Content-Type", "application/x-www-form-urlencoded"),
                    ("csrf=" + enc(csrf) + "&decision=allow").getBytes(StandardCharsets.UTF_8));
            assertEquals(302, allow.status);
            String code = parseQuery(URI.create(allow.header("location")).getRawQuery()).get("code");

            var tamperedPkce = TestSupport.request(port, "POST", "/oauth/token",
                    Map.of("Content-Type", "application/x-www-form-urlencoded"),
                    ("grant_type=authorization_code&code=" + enc(code)
                            + "&client_id=" + enc(clientId)
                            + "&redirect_uri=" + enc(redirectUri)
                            + "&code_verifier=" + enc(new CodeVerifier().getValue())).getBytes(StandardCharsets.UTF_8));
            assertEquals(400, tamperedPkce.status, tamperedPkce.body());
            assertEquals("invalid_grant", tamperedPkce.jsonObject().get("error"));

            // Replaying the same code even with the real verifier MUST fail (single-use consumed!)
            var replayAfterTamper = TestSupport.request(port, "POST", "/oauth/token",
                    Map.of("Content-Type", "application/x-www-form-urlencoded"),
                    ("grant_type=authorization_code&code=" + enc(code)
                            + "&client_id=" + enc(clientId)
                            + "&redirect_uri=" + enc(redirectUri)
                            + "&code_verifier=" + enc(verifier.getValue())).getBytes(StandardCharsets.UTF_8));
            assertEquals(400, replayAfterTamper.status, replayAfterTamper.body());

            // 5) Wrong redirect_uri at /oauth/token -> 400
            var v2 = new CodeVerifier();
            String c2 = CodeChallenge.compute(CodeChallengeMethod.S256, v2).getValue();
            var consent2 = TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri)
                            + "&code_challenge=" + enc(c2) + "&code_challenge_method=S256",
                    Map.of("Cookie", adminCookie), new byte[0]);
            var allow2 = TestSupport.request(port, "POST", "/oauth/authorize",
                    Map.of("Cookie", adminCookie + "; " + extractCookie(consent2, "blade_browser"),
                            "Sec-Fetch-Site", "same-origin",
                            "Content-Type", "application/x-www-form-urlencoded"),
                    ("csrf=" + enc(extractCsrf(consent2.body())) + "&decision=allow").getBytes(StandardCharsets.UTF_8));
            String code2 = parseQuery(URI.create(allow2.header("location")).getRawQuery()).get("code");
            var wrongRedirectToken = TestSupport.request(port, "POST", "/oauth/token",
                    Map.of("Content-Type", "application/x-www-form-urlencoded"),
                    ("grant_type=authorization_code&code=" + enc(code2)
                            + "&client_id=" + enc(clientId)
                            + "&redirect_uri=" + enc("http://127.0.0.1:9876/other")
                            + "&code_verifier=" + enc(v2.getValue())).getBytes(StandardCharsets.UTF_8));
            assertEquals(400, wrongRedirectToken.status, wrongRedirectToken.body());

            // 6) Client ID Metadata Document SSRF attacks -> ALL rejected with 400 before connecting!
            for (String ssrfClientId : List.of(
                    "http://example.com/client.json",
                    "https://127.0.0.1/client.json",
                    "https://localhost/client.json",
                    "https://169.254.169.254/latest/meta-data",
                    "https://10.0.0.1/client.json",
                    "https://172.16.0.1/client.json",
                    "https://192.168.1.1/client.json",
                    "https://100.64.0.1/client.json",
                    "https://[::1]/client.json",
                    "https://[::ffff:127.0.0.1]/client.json",
                    "https://example.com/",
                    "https://user:pass@example.com/client.json")) {
                var ssrfRes = TestSupport.request(port, "GET",
                        "/oauth/authorize?response_type=code&client_id=" + enc(ssrfClientId)
                                + "&redirect_uri=" + enc(redirectUri)
                                + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256",
                        Map.of("Cookie", adminCookie), new byte[0]);
                assertEquals(400, ssrfRes.status, "SSRF client_id must be rejected: " + ssrfClientId + " -> " + ssrfRes.body());
                assertEquals("invalid_client", ssrfRes.jsonObject().get("error"), ssrfClientId);
            }

            // CIMD size limit (> 64 KB), client_id mismatch, and valid document parsing
            byte[] oversized = new byte[OAuthServer.MAX_METADATA_BYTES + 1];
            assertThrows(Problem.class, () -> OAuthServer.parseMetadataDocument("https://app.example/client.json", oversized, true));
            byte[] mismatchedId = "{\"client_id\":\"https://other.example/client.json\",\"client_name\":\"X\",\"redirect_uris\":[\"https://app.example/cb\"]}"
                    .getBytes(StandardCharsets.UTF_8);
            assertThrows(Problem.class, () -> OAuthServer.parseMetadataDocument("https://app.example/client.json", mismatchedId, true));
            byte[] validDoc = "{\"client_id\":\"https://app.example/client.json\",\"client_name\":\"Claude\",\"redirect_uris\":[\"https://app.example/cb\"]}"
                    .getBytes(StandardCharsets.UTF_8);
            var parsedDoc = OAuthServer.parseMetadataDocument("https://app.example/client.json", validDoc, true);
            assertEquals("Claude", parsedDoc.name());
            assertEquals(List.of("https://app.example/cb"), parsedDoc.redirectUris());

            // 7) Privilege escalation: admin's MCP OAuth token MUST NOT call @InPerson or /blade admin endpoints!
            String adminMcpToken = issueMcpToken(port, adminCookie, clientId, redirectUri);
            var authHeader = Map.of("Authorization", "Bearer " + adminMcpToken, "Content-Type", "application/json");

            assertEquals(403, TestSupport.request(port, "POST", "/api/oAuthTestApp/dangerAction", authHeader, "{}".getBytes(StandardCharsets.UTF_8)).status);
            assertEquals(403, TestSupport.request(port, "POST", "/api/blade/changeName", authHeader, "{\"name\":\"Hacked\"}".getBytes(StandardCharsets.UTF_8)).status);
            assertEquals(403, TestSupport.request(port, "POST", "/api/blade/createToken", authHeader, "{\"name\":\"Steal\"}".getBytes(StandardCharsets.UTF_8)).status);
            assertEquals(403, TestSupport.request(port, "GET", "/blade", Map.of("Authorization", "Bearer " + adminMcpToken), new byte[0]).status);
            assertEquals(403, TestSupport.request(port, "GET", "/blade/account", Map.of("Authorization", "Bearer " + adminMcpToken), new byte[0]).status);
            assertEquals(403, TestSupport.request(port, "GET", "/api/blade/settings", Map.of("Authorization", "Bearer " + adminMcpToken), new byte[0]).status);
            assertEquals(403, TestSupport.request(port, "GET", "/api/blade/admin/users", Map.of("Authorization", "Bearer " + adminMcpToken), new byte[0]).status);
            assertEquals(403, TestSupport.request(port, "GET", "/api/blade/oauth/apps", Map.of("Authorization", "Bearer " + adminMcpToken), new byte[0]).status);
            assertEquals(403, TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri)
                            + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256",
                    Map.of("Authorization", "Bearer " + adminMcpToken), new byte[0]).status);

            // Business action with the SAME MCP OAuth token succeeds!
            var biz = TestSupport.request(port, "POST", "/api/oAuthTestApp/echo", authHeader, "{\"text\":\"hello\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, biz.status, biz.body());
            assertTrue(biz.body().contains("Admin said hello"), biz.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void cimdHostThatRebindsToAPrivateAddressBeforeTheFetchIsRejected() throws Exception {
        var lookups = new java.util.concurrent.atomic.AtomicInteger();
        var before = OAuthServer.resolver;
        OAuthServer.resolver = host -> lookups.incrementAndGet() == 1
                ? new java.net.InetAddress[] {java.net.InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 215, 14})}
                : new java.net.InetAddress[] {java.net.InetAddress.getByAddress(host, new byte[] {(byte) 169, (byte) 254, (byte) 169, (byte) 254})};
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new OAuthTestApp())) {
            int port = blade.port();
            var signup = TestSupport.request(port, "POST", "/api/blade/signup",
                    Map.of("Content-Type", "application/json"),
                    "{\"name\":\"Admin\",\"email\":\"admin@example.com\",\"password\":\"super-secret-pw1\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, signup.status);
            String challenge = CodeChallenge.compute(CodeChallengeMethod.S256, new CodeVerifier()).getValue();
            var res = TestSupport.request(port, "GET",
                    "/oauth/authorize?response_type=code&client_id=" + enc("https://rebind.example/client.json")
                            + "&redirect_uri=" + enc("https://rebind.example/cb")
                            + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256",
                    Map.of("Cookie", firstCookie(signup)), new byte[0]);
            assertEquals(400, res.status, res.body());
            assertEquals("invalid_client", res.jsonObject().get("error"));
            assertTrue(res.body().contains("public IP"), res.body());
            assertEquals(2, lookups.get(), "the host is looked up again right before the fetch");
        } finally {
            OAuthServer.resolver = before;
            db.drop();
        }
    }

    @Test
    void oldMcpClientsWithoutALiveCodeOrTokenAreForgotten() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new OAuthTestApp())) {
            db.sql("""
                    insert into blade_oauth_client(client_id, name, redirect_uris, created_at) values
                        ('old_idle', 'a', '{}', now() - interval '31 days'),
                        ('old_dead_token', 'b', '{}', now() - interval '31 days'),
                        ('old_code', 'c', '{}', now() - interval '31 days'),
                        ('old_token', 'd', '{}', now() - interval '31 days'),
                        ('new_idle', 'e', '{}', now() - interval '29 days');
                    insert into blade_user(name) values ('Owner');
                    insert into blade_oauth_code(hash, client_id, client_name, redirect_uri, person, code_challenge, expires_at)
                        select 'h1', 'old_code', 'c', 'https://x.example/cb', id, 'ch', now() + interval '1 hour' from blade_user;
                    insert into blade_oauth_token(person, client_id, client_name, hash, expires_at)
                        select id, 'old_token', 'd', 'h2', now() + interval '1 day' from blade_user;
                    insert into blade_oauth_token(person, client_id, client_name, hash, expires_at)
                        select id, 'old_dead_token', 'b', 'h3', now() - interval '1 day' from blade_user""");
            var deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
            var left = "";
            while (!left.equals("new_idle,old_code,old_token") && System.nanoTime() < deadline) {
                try (var conn = DriverManager.getConnection(db.jdbc()); var st = conn.createStatement(); var rs = st.executeQuery(
                        "select string_agg(client_id, ',' order by client_id) from blade_oauth_client")) {
                    rs.next();
                    left = rs.getString(1);
                }
                Thread.sleep(200);
            }
            assertEquals("new_idle,old_code,old_token", left);
        } finally {
            db.drop();
        }
    }

    @Test
    void authorizeCimdMetadataFetchesAreRateLimitedPerIp() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new OAuthTestApp())) {
            int port = blade.port();
            var verifier = new CodeVerifier();
            String challenge = CodeChallenge.compute(CodeChallengeMethod.S256, verifier).getValue();
            String redirectUri = "http://127.0.0.1:9876/cb";
            int got429 = 0;
            for (int i = 0; i < 25; i++) {
                String cimdUrl = "https://192.0.2.1/client-" + i + ".json";
                var res = TestSupport.request(port, "GET",
                        "/oauth/authorize?response_type=code&client_id=" + enc(cimdUrl)
                                + "&redirect_uri=" + enc(redirectUri)
                                + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256",
                        Map.of(), new byte[0]);
                if (res.status == 429) {
                    got429++;
                } else {
                    assertEquals(400, res.status, "Unexpected status on attempt " + i + ": " + res.body());
                }
            }
            assertTrue(got429 >= 1, "Expected high-frequency distinct CIMD client_id URLs to trigger HTTP 429");
        } finally {
            db.drop();
        }
    }

    // ---- Test Helpers

    private static String issueMcpToken(int port, String sessionCookie, String clientId, String redirectUri) throws Exception {
        var verifier = new CodeVerifier();
        String challenge = CodeChallenge.compute(CodeChallengeMethod.S256, verifier).getValue();
        var consent = TestSupport.request(port, "GET",
                "/oauth/authorize?response_type=code&client_id=" + enc(clientId)
                        + "&redirect_uri=" + enc(redirectUri)
                        + "&code_challenge=" + enc(challenge)
                        + "&code_challenge_method=S256&state=st",
                Map.of("Cookie", sessionCookie), new byte[0]);
        assertEquals(200, consent.status, consent.body());
        String csrf = extractCsrf(consent.body());
        String browser = extractCookie(consent, "blade_browser");

        var allow = TestSupport.request(port, "POST", "/oauth/authorize",
                Map.of("Cookie", sessionCookie + "; " + browser,
                        "Sec-Fetch-Site", "same-origin",
                        "Content-Type", "application/x-www-form-urlencoded"),
                ("csrf=" + enc(csrf) + "&decision=allow").getBytes(StandardCharsets.UTF_8));
        assertEquals(302, allow.status, allow.body());
        String code = parseQuery(URI.create(allow.header("location")).getRawQuery()).get("code");
        assertNotNull(code);

        var tok = TestSupport.request(port, "POST", "/oauth/token",
                Map.of("Content-Type", "application/x-www-form-urlencoded"),
                ("grant_type=authorization_code&code=" + enc(code)
                        + "&client_id=" + enc(clientId)
                        + "&redirect_uri=" + enc(redirectUri)
                        + "&code_verifier=" + enc(verifier.getValue())).getBytes(StandardCharsets.UTF_8));
        assertEquals(200, tok.status, tok.body());
        assertEquals("Bearer", tok.jsonObject().get("token_type"));
        return TestSupport.Json.asString(tok.jsonObject().get("access_token"));
    }

    private static String extractCsrf(String html) {
        var m = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(html);
        assertTrue(m.find(), "Missing csrf hidden field in consent HTML: " + html);
        return m.group(1);
    }

    private static String firstCookie(TestSupport.RawResponse reply) {
        String raw = reply.header("set-cookie");
        assertNotNull(raw, "Missing Set-Cookie header");
        return raw.split(";", 2)[0];
    }

    private static String extractCookie(TestSupport.RawResponse reply, String name) {
        for (String raw : reply.headers("set-cookie")) {
            String trimmed = raw.strip();
            if (trimmed.startsWith(name + "=")) {
                return trimmed.split(";", 2)[0];
            }
        }
        return firstCookie(reply);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String query) {
        var map = new LinkedHashMap<String, String>();
        if (query == null || query.isEmpty()) return map;
        for (var pair : query.split("&")) {
            var kv = pair.split("=", 2);
            map.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return map;
    }
}
