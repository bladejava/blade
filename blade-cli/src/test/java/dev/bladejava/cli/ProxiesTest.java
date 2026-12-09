package dev.bladejava.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProxiesTest {
    @Test
    void noProxyMatchesDomainsWildcardsIpv6AndNetworks() {
        var proxies = Proxies.of(Map.of(
                "HTTPS_PROXY", "http://proxy.internal:3128",
                "HTTP_PROXY", "http://http-proxy.internal:8080",
                "NO_PROXY", "localhost:8080, .corp.example, *.svc.local, ::1, [fe80::1]:8443, 10.0.0.0/8, fd00::/8"));

        assertTrue(proxies.isDirect("localhost"));
        assertTrue(proxies.isDirect("corp.example"));
        assertTrue(proxies.isDirect("api.corp.example"));
        assertFalse(proxies.isDirect("notcorp.example"));
        assertTrue(proxies.isDirect("db.svc.local"));
        assertTrue(proxies.isDirect("::1"));
        assertTrue(proxies.isDirect("[::1]"));
        assertTrue(proxies.isDirect("fe80::1"));
        assertTrue(proxies.isDirect("10.42.0.9"));
        assertFalse(proxies.isDirect("11.0.0.1"));
        assertTrue(proxies.isDirect("fd12:3456::1"));
        assertFalse(proxies.isDirect("2001:db8::1"));

        assertEquals(Optional.empty(), proxies.forUri(URI.create("https://api.corp.example/file")));
        assertEquals(Optional.empty(), proxies.forUri(URI.create("http://[::1]:9000/file")));
        assertEquals(Optional.of(URI.create("http://proxy.internal:3128")),
                proxies.forUri(URI.create("https://repo1.maven.org/maven2/")));
        assertEquals(Optional.of(URI.create("http://http-proxy.internal:8080")),
                proxies.forUri(URI.create("http://example.org/file")));

        var nonProxy = proxies.mavenNonProxyHosts();
        assertTrue(nonProxy.contains("localhost|*.localhost"), nonProxy);
        assertTrue(nonProxy.contains("corp.example|*.corp.example"), nonProxy);
        assertTrue(nonProxy.contains("::1"), nonProxy);
        assertFalse(nonProxy.contains("*.::1"), nonProxy);
        assertFalse(nonProxy.contains("10.0.0.0/8"), nonProxy);
    }

    @Test
    void starMatchesEveryHostAndLowercaseFallbacksWork() {
        var proxies = Proxies.of(Map.of(
                "https_proxy", "proxy.local:3128",
                "no_proxy", "*"));
        assertEquals(Optional.of(URI.create("http://proxy.local:3128")), proxies.https());
        assertTrue(proxies.isDirect("github.com"));
        assertEquals(Optional.empty(), proxies.forUri(URI.create("https://github.com/adoptium")));
        assertEquals("*", proxies.mavenNonProxyHosts());
    }
}
