package dev.bladejava.cli;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The proxies of the environment, read as curl reads them: HTTPS_PROXY for https, HTTP_PROXY for http, and NO_PROXY
 * for the hosts reached directly: a name also covers its subdomains, a leading dot is the same, * means every host, and
 * an address with /bits covers that network. The JDK reads none of these by itself.
 */
record Proxies(Optional<URI> https, Optional<URI> http, List<String> direct) {
    static Proxies of(Map<String, String> environment) {
        var direct = first(environment, "NO_PROXY", "no_proxy").map(list -> Arrays.stream(list.split(","))
                .map(entry -> entry.strip().toLowerCase(Locale.ROOT)).filter(entry -> !entry.isEmpty()).toList());
        return new Proxies(first(environment, "HTTPS_PROXY", "https_proxy").map(Proxies::uri),
                first(environment, "HTTP_PROXY", "http_proxy").map(Proxies::uri), direct.orElse(List.of()));
    }

    static Proxies ofEnvironment() {
        return of(System.getenv());
    }

    private static Optional<String> first(Map<String, String> environment, String... names) {
        return Arrays.stream(names).map(environment::get).filter(value -> value != null && !value.isBlank()).findFirst();
    }

    private static URI uri(String proxy) {
        var uri = URI.create(proxy.contains("://") ? proxy.strip() : "http://" + proxy.strip());
        if (uri.getHost() == null) throw new Main.Failure("The proxy '" + proxy + "' has no host. Write it like http://proxy:3128.");
        return uri;
    }

    /** The proxy for this address, or empty to go directly. */
    Optional<URI> forUri(URI uri) {
        if (isDirect(uri.getHost())) return Optional.empty();
        var scheme = uri.getScheme();
        return "https".equalsIgnoreCase(scheme) ? https : "http".equalsIgnoreCase(scheme) ? http : Optional.empty();
    }

    /** The variable that named the proxy for this address, for messages. */
    static String variable(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) ? "HTTPS_PROXY" : "HTTP_PROXY";
    }

    boolean isDirect(String host) {
        if (host == null) return false;
        var name = host.toLowerCase(Locale.ROOT).replaceAll("^\\[|]$", "");
        for (var entry : direct) {
            if (entry.equals("*")) return true;
            if (entry.contains("/")) {
                if (inNetwork(name, entry)) return true;
                continue;
            }
            var domain = hostOf(entry);
            if (name.equals(domain) || name.endsWith("." + domain)) return true;
        }
        return false;
    }

    /** Strips a leading wildcard dot and an optional :port without mangling an IPv6 literal such as ::1. */
    private static String hostOf(String entry) {
        if (entry.startsWith("[")) {
            int close = entry.indexOf(']');
            return close > 0 ? entry.substring(1, close) : entry;
        }
        var stripped = entry.replaceFirst("^\\*?\\.", "");
        int colon = stripped.indexOf(':');
        if (colon > 0 && stripped.indexOf(':', colon + 1) < 0 && stripped.substring(colon + 1).matches("\\d+")) {
            return stripped.substring(0, colon);
        }
        return stripped;
    }

    /** Only for an address written as numbers: a name is not looked up to decide. */
    private static boolean inNetwork(String host, String network) {
        var parts = network.split("/", 2);
        try {
            var address = InetAddress.ofLiteral(host).getAddress();
            var base = InetAddress.ofLiteral(parts[0].replaceAll("^\\[|]$", "")).getAddress();
            int bits = Integer.parseInt(parts[1]);
            if (address.length != base.length || bits < 0 || bits > address.length * 8) return false;
            int shift = address.length * 8 - bits;
            return new BigInteger(1, address).shiftRight(shift).equals(new BigInteger(1, base).shiftRight(shift));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    ProxySelector selector() {
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return forUri(uri).map(proxy -> List.of(new Proxy(Proxy.Type.HTTP,
                        InetSocketAddress.createUnresolved(proxy.getHost(), port(proxy))))).orElse(List.of(Proxy.NO_PROXY));
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException e) {
                // The download reports it.
            }
        };
    }

    static int port(URI proxy) {
        return proxy.getPort() > 0 ? proxy.getPort() : proxy.getScheme().equals("https") ? 443 : 80;
    }

    /** NO_PROXY as Maven writes it: patterns with * between |. Maven knows no networks, so those are left out. */
    String mavenNonProxyHosts() {
        var patterns = new java.util.ArrayList<String>();
        for (var entry : direct) {
            if (entry.contains("/")) continue;
            if (entry.equals("*")) {
                patterns.add("*");
                continue;
            }
            var domain = hostOf(entry);
            patterns.add(domain);
            if (!domain.contains(":")) patterns.add("*." + domain);
        }
        return String.join("|", patterns);
    }
}
