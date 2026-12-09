package dev.bladejava.internal.run;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.oauth2.sdk.AuthorizationCode;
import com.nimbusds.oauth2.sdk.AuthorizationCodeGrant;
import com.nimbusds.oauth2.sdk.GeneralException;
import com.nimbusds.oauth2.sdk.ResponseType;
import com.nimbusds.oauth2.sdk.Scope;
import com.nimbusds.oauth2.sdk.TokenRequest;
import com.nimbusds.oauth2.sdk.auth.ClientSecretBasic;
import com.nimbusds.oauth2.sdk.auth.Secret;
import com.nimbusds.oauth2.sdk.id.ClientID;
import com.nimbusds.oauth2.sdk.id.Issuer;
import com.nimbusds.oauth2.sdk.id.State;
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod;
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier;
import com.nimbusds.openid.connect.sdk.AuthenticationRequest;
import com.nimbusds.openid.connect.sdk.Nonce;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponse;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponseParser;
import com.nimbusds.openid.connect.sdk.claims.IDTokenClaimsSet;
import com.nimbusds.openid.connect.sdk.op.OIDCProviderMetadata;
import com.nimbusds.openid.connect.sdk.validators.IDTokenValidator;
import dev.bladejava.Login;
import dev.bladejava.Problem;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Built-in Google and generic OpenID Connect (OIDC) login backed by Nimbus {@code oauth2-oidc-sdk}.
 * All Nimbus types are isolated inside {@link Nimbus} so apps that do not configure Google/OIDC
 * never load Nimbus classes at startup.
 */
public final class OidcLogin {
    public static final String GOOGLE = "google";
    public static final String OIDC = "oidc";
    private static final String DEFAULT_GOOGLE_ISSUER = "https://accounts.google.com";

    public record Start(String authorizationUrl, String codeVerifier, String nonce) {}

    private record ProviderConfig(String name, String issuer, String clientId, String clientSecret) {}

    private final SettingsStore settings;
    private final boolean online;

    public OidcLogin(SettingsStore settings, boolean online) {
        this.settings = settings;
        this.online = online;
    }

    public List<String> enabledProviders() {
        var out = new ArrayList<String>(2);
        if (resolveConfig(GOOGLE).isPresent()) out.add(GOOGLE);
        if (resolveConfig(OIDC).isPresent()) out.add(OIDC);
        return out;
    }

    public boolean isConfigured(String provider) {
        return resolveConfig(provider).isPresent();
    }

    public Start startAuthorization(String provider, String callbackUri, String state) {
        var config = resolveConfig(provider)
                .orElseThrow(() -> new Problem("Login provider '" + provider + "' is not configured"));
        return Nimbus.startAuthorization(config, online, callbackUri, state);
    }

    public Login.Person completeCallback(String provider, String callbackUri, String code, String error,
                                         String errorDescription, String codeVerifier, String nonce) {
        var config = resolveConfig(provider)
                .orElseThrow(() -> new Problem("Login provider '" + provider + "' is not configured"));
        return Nimbus.completeCallback(config, online, callbackUri, code, error, errorDescription, codeVerifier, nonce);
    }

    private Optional<ProviderConfig> resolveConfig(String provider) {
        if (GOOGLE.equals(provider)) {
            String clientId = settings.bladeString("googleClientId", "").strip();
            String clientSecret = settings.bladeString("googleClientSecret", "").strip();
            if (clientId.isEmpty() || clientSecret.isEmpty()) return Optional.empty();
            String issuer = settings.envOptional("GOOGLE_OIDC_URL").orElse(DEFAULT_GOOGLE_ISSUER).strip();
            if (issuer.isEmpty()) issuer = DEFAULT_GOOGLE_ISSUER;
            return Optional.of(new ProviderConfig(GOOGLE, issuer, clientId, clientSecret));
        }
        if (OIDC.equals(provider)) {
            String issuer = settings.bladeString("oidcUrl", "").strip();
            if (issuer.isEmpty()) issuer = settings.envOptional("OIDC_ISSUER").orElse("").strip();
            String clientId = settings.bladeString("oidcClientId", "").strip();
            String clientSecret = settings.bladeString("oidcClientSecret", "").strip();
            if (issuer.isEmpty() || clientId.isEmpty() || clientSecret.isEmpty()) return Optional.empty();
            return Optional.of(new ProviderConfig(OIDC, issuer, clientId, clientSecret));
        }
        return Optional.empty();
    }

    /** Lazy holder for Nimbus OIDC discovery, PKCE authorization, token exchange, and ID Token verification. */
    private static final class Nimbus {
        private static final int CONNECT_TIMEOUT_MS = 10_000;
        private static final int READ_TIMEOUT_MS = 15_000;
        private static final int MAX_JWKS_BYTES = 512 * 1024;
        private static final Duration METADATA_TTL = Duration.ofMinutes(5);
        private static final ConcurrentHashMap<String, CachedMeta> METADATA_CACHE = new ConcurrentHashMap<>();

        private record CachedMeta(OIDCProviderMetadata metadata, Instant expiresAt) {}

        static Start startAuthorization(ProviderConfig cfg, boolean online, String callbackUri, String state) {
            var meta = discover(cfg.issuer, online);
            var verifier = new CodeVerifier();
            var nonce = new Nonce();
            var authRequest = new AuthenticationRequest.Builder(
                    new ResponseType("code"),
                    new Scope("openid", "profile", "email"),
                    new ClientID(cfg.clientId),
                    URI.create(callbackUri))
                    .endpointURI(meta.getAuthorizationEndpointURI())
                    .state(new State(state))
                    .nonce(nonce)
                    .codeChallenge(verifier, CodeChallengeMethod.S256)
                    .build();
            return new Start(authRequest.toURI().toString(), verifier.getValue(), nonce.getValue());
        }

        static Login.Person completeCallback(ProviderConfig cfg, boolean online, String callbackUri,
                                             String code, String error, String errorDescription,
                                             String codeVerifier, String nonce) {
            if (error != null && !error.isBlank()) {
                var detail = errorDescription != null && !errorDescription.isBlank() ? error + ": " + errorDescription : error;
                throw new Problem("Sign-in with " + cfg.name + " failed: " + detail);
            }
            if (code == null || code.isBlank()) {
                throw new Problem("Missing authorization code from " + cfg.name);
            }
            if (codeVerifier == null || codeVerifier.isBlank() || nonce == null || nonce.isBlank()) {
                throw new Problem("Missing OIDC verification state. Begin sign-in again.");
            }
            var meta = discover(cfg.issuer, online);
            try {
                var grant = new AuthorizationCodeGrant(
                        new AuthorizationCode(code),
                        URI.create(callbackUri),
                        new CodeVerifier(codeVerifier));
                var clientAuth = new ClientSecretBasic(new ClientID(cfg.clientId), new Secret(cfg.clientSecret));
                var tokenReq = new TokenRequest.Builder(meta.getTokenEndpointURI(), clientAuth, grant).build();
                var httpReq = tokenReq.toHTTPRequest();
                httpReq.setConnectTimeout(CONNECT_TIMEOUT_MS);
                httpReq.setReadTimeout(READ_TIMEOUT_MS);
                var httpResp = httpReq.send();
                var parsed = OIDCTokenResponseParser.parse(httpResp);
                if (!parsed.indicatesSuccess()) {
                    var errObj = parsed.toErrorResponse().getErrorObject();
                    String reason = errObj != null && errObj.getCode() != null ? " (" + errObj.getCode() + ")" : "";
                    throw new Problem("Could not complete sign-in with " + cfg.name + reason);
                }
                var oidcResp = (OIDCTokenResponse) parsed.toSuccessResponse();
                JWT idToken = oidcResp.getOIDCTokens().getIDToken();
                if (idToken == null) {
                    throw new Problem("Identity provider did not return an ID token");
                }
                var claims = validateIdToken(idToken, meta, cfg.clientId, nonce);
                var subject = claims.getSubject() == null ? "" : claims.getSubject().getValue();
                if (subject == null || subject.isBlank()) {
                    throw new Problem("ID token is missing a subject");
                }
                return new Login.Person(subject, displayName(claims, subject));
            } catch (Problem e) {
                throw e;
            } catch (BadJOSEException e) {
                throw new Problem("ID token verification failed: " + e.getMessage());
            } catch (GeneralException | JOSEException | IOException e) {
                throw new Problem("Could not verify sign-in with " + cfg.name + ": " + e.getMessage());
            }
        }

        private static IDTokenClaimsSet validateIdToken(JWT idToken, OIDCProviderMetadata meta, String clientId, String expectedNonce)
                throws BadJOSEException, JOSEException, IOException {
            if (!(idToken instanceof SignedJWT signed)) {
                throw new Problem("ID token must be signed");
            }
            JWSAlgorithm alg = signed.getHeader().getAlgorithm();
            if (alg == null || !JWSAlgorithm.Family.SIGNATURE.contains(alg)) {
                throw new Problem("Unsupported ID token signing algorithm: " + alg);
            }
            var supportedAlgs = meta.getIDTokenJWSAlgs();
            if (supportedAlgs != null && !supportedAlgs.isEmpty() && !supportedAlgs.contains(alg)) {
                throw new Problem("ID token algorithm " + alg + " is not declared by provider metadata");
            }
            var retriever = new DefaultResourceRetriever(CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_JWKS_BYTES);
            var validator = new IDTokenValidator(
                    meta.getIssuer(),
                    new ClientID(clientId),
                    alg,
                    meta.getJWKSetURI().toURL(),
                    retriever);
            return validator.validate(signed, new Nonce(expectedNonce));
        }

        private static OIDCProviderMetadata discover(String rawIssuer, boolean online) {
            String normalized = normalizeIssuer(rawIssuer, online);
            var now = Instant.now();
            var cached = METADATA_CACHE.get(normalized);
            if (cached != null && now.isBefore(cached.expiresAt)) {
                return cached.metadata;
            }
            try {
                var meta = OIDCProviderMetadata.resolve(new Issuer(normalized), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
                if (meta.getAuthorizationEndpointURI() == null || meta.getTokenEndpointURI() == null || meta.getJWKSetURI() == null) {
                    throw new Problem("OIDC provider metadata is missing required endpoints");
                }
                if (online) {
                    requireHttps(meta.getAuthorizationEndpointURI(), "authorization_endpoint");
                    requireHttps(meta.getTokenEndpointURI(), "token_endpoint");
                    requireHttps(meta.getJWKSetURI(), "jwks_uri");
                }
                if (METADATA_CACHE.size() >= 32) METADATA_CACHE.clear();
                METADATA_CACHE.put(normalized, new CachedMeta(meta, now.plus(METADATA_TTL)));
                return meta;
            } catch (Problem e) {
                throw e;
            } catch (GeneralException | IOException e) {
                throw new Problem("Could not read OIDC configuration from " + normalized + ": " + e.getMessage());
            }
        }

        private static String normalizeIssuer(String rawIssuer, boolean online) {
            String trimmed = rawIssuer.strip();
            String suffix = "/.well-known/openid-configuration";
            if (trimmed.endsWith(suffix)) {
                trimmed = trimmed.substring(0, trimmed.length() - suffix.length());
            }
            while (trimmed.endsWith("/") && trimmed.length() > 8) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            URI uri;
            try {
                uri = URI.create(trimmed);
            } catch (IllegalArgumentException e) {
                throw new Problem("Invalid OIDC issuer URL");
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (online) {
                if (!scheme.equals("https")) throw new Problem("OIDC issuer URL must use https://");
            } else if (!scheme.equals("https") && !scheme.equals("http")) {
                throw new Problem("OIDC issuer URL must start with https:// or http://");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new Problem("OIDC issuer URL is missing a host");
            }
            return trimmed;
        }

        private static void requireHttps(URI uri, String label) {
            if (uri == null || uri.getScheme() == null || !uri.getScheme().equalsIgnoreCase("https")) {
                throw new Problem("OIDC " + label + " must use https://");
            }
        }

        private static String displayName(IDTokenClaimsSet claims, String fallback) {
            String name = nonBlank(claims.getStringClaim("name"));
            if (name != null) return name;
            String given = nonBlank(claims.getStringClaim("given_name"));
            String family = nonBlank(claims.getStringClaim("family_name"));
            if (given != null && family != null) return given + " " + family;
            if (given != null) return given;
            String preferred = nonBlank(claims.getStringClaim("preferred_username"));
            if (preferred != null) return preferred;
            String email = nonBlank(claims.getStringClaim("email"));
            if (email != null) return email;
            return fallback;
        }

        private static String nonBlank(String s) {
            return s == null || s.isBlank() ? null : s.strip();
        }
    }
}
