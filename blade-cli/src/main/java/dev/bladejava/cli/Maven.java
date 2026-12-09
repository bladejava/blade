package dev.bladejava.cli;

import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Blade's own Maven, run with Blade's own Java. The Maven, the Maven wrapper and the Java of the computer play no
 * part, and neither do MAVEN_OPTS and JAVA_HOME, which the mvn script would read. The settings of the user in
 * ~/.m2/settings.xml still count.
 */
final class Maven {
    static final String VERSION = "3.9.16";

    /** Of apache-maven-3.9.16-bin.zip on Maven Central, whose SHA-512 there it matches. */
    private static final String SHA256 = "5af3b743dd8b876b5c45da33b676251e5f1687712644abb4ee519ca56e1d89ce";

    private static final String LAUNCHER = "org.codehaus.plexus.classworlds.launcher.Launcher";

    private Maven() {}

    /** Runs Maven in the current directory and returns its exit code. */
    static int run(String... arguments) throws IOException, InterruptedException {
        return run(Map.of(), arguments);
    }

    /** Runs Maven in the current directory with additional environment variables and returns its exit code. */
    static int run(Map<String, String> environment, String... arguments) throws IOException, InterruptedException {
        var home = home();
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var command = new ArrayList<>(List.of(java, "--enable-native-access=ALL-UNNAMED",
                "-Duser.home=" + System.getProperty("user.home"),
                "-classpath", classworlds(home).toString(),
                "-Dclassworlds.conf=" + home.resolve("bin").resolve("m2.conf"),
                "-Dmaven.home=" + home,
                "-Dlibrary.jansi.path=" + home.resolve("lib").resolve("jansi-native"),
                "-Dmaven.multiModuleProjectDirectory=" + Path.of("").toAbsolutePath(),
                LAUNCHER, "-B", "-ntp",
                // Maven waits half an hour for a connection that has gone quiet.
                "-Daether.connector.requestTimeout=30000", "-Daether.connector.connectTimeout=20000"));
        var repo = System.getProperty("maven.repo.local");
        if (repo != null && !repo.isBlank()) command.add("-Dmaven.repo.local=" + repo);
        var settings = settings();
        if (settings.isPresent()) command.addAll(List.of("--global-settings", settings.get().toString()));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).redirectOutput(Redirect.INHERIT).redirectError(Redirect.INHERIT);
        builder.environment().putAll(environment);
        builder.environment().put("JAVA_HOME", System.getProperty("java.home")); // for plugins that start a Java
        try {
            return builder.start().waitFor();
        } finally {
            if (settings.isPresent()) Files.deleteIfExists(settings.get());
        }
    }

    /** ~/.blade/maven/3.9.16, fetched from Maven Central the first time. */
    private static Path home() throws IOException, InterruptedException {
        var home = Path.of(System.getProperty("user.home"), ".blade", "maven", VERSION);
        if (Files.isDirectory(home)) return home;
        var zip = URI.create(Download.central() + "/org/apache/maven/apache-maven/" + VERSION + "/apache-maven-" + VERSION
                + "-bin.zip");
        IO.println("Downloading Maven " + VERSION + ", once, into " + home + " from " + zip);
        Download.install(zip, SHA256, home, Download::zipWithTop, "");
        return home;
    }

    private static Path classworlds(Path home) throws IOException {
        try (var files = Files.list(home.resolve("boot"))) {
            return files.filter(file -> file.getFileName().toString().matches("plexus-classworlds-.*\\.jar")).findFirst()
                    .orElseThrow(() -> new Main.Failure(home + " is not a whole Maven. Delete it, and blade fetches it again."));
        }
    }

    /**
     * Maven reads no proxy and no mirror from the environment, so they are told to it here: BLADE_MIRROR in place of
     * Maven Central, and HTTPS_PROXY, HTTP_PROXY and NO_PROXY. Global settings, so that the user's own come on top.
     */
    private static Optional<Path> settings() throws IOException {
        var proxies = Proxies.ofEnvironment();
        var mirror = System.getenv("BLADE_MIRROR");
        if (proxies.https().isEmpty() && proxies.http().isEmpty() && (mirror == null || mirror.isBlank())) {
            return Optional.empty();
        }
        var xml = new StringBuilder("<settings>\n");
        if (mirror != null && !mirror.isBlank()) {
            xml.append("  <mirrors><mirror><id>blade-mirror</id><mirrorOf>central</mirrorOf><url>")
                    .append(escape(Download.central())).append("</url></mirror></mirrors>\n");
        }
        if (proxies.https().isPresent() || proxies.http().isPresent()) {
            xml.append("  <proxies>\n");
            proxies.https().ifPresent(uri -> proxy(xml, "https", uri, proxies));
            proxies.http().ifPresent(uri -> proxy(xml, "http", uri, proxies));
            xml.append("  </proxies>\n");
        }
        xml.append("</settings>\n");
        var file = Files.createTempFile("blade-maven-", ".xml");
        return Optional.of(Files.writeString(file, xml));
    }

    /** protocol is the one of the repository; Maven falls back from https to http. */
    private static void proxy(StringBuilder xml, String protocol, URI uri, Proxies proxies) {
        xml.append("    <proxy><id>").append(protocol).append("</id><active>true</active><protocol>").append(protocol)
                .append("</protocol><host>").append(escape(uri.getHost())).append("</host><port>").append(Proxies.port(uri))
                .append("</port>");
        if (uri.getUserInfo() != null) {
            var user = uri.getUserInfo().split(":", 2);
            xml.append("<username>").append(escape(user[0])).append("</username>");
            if (user.length == 2) xml.append("<password>").append(escape(user[1])).append("</password>");
        }
        xml.append("<nonProxyHosts>").append(escape(proxies.mavenNonProxyHosts())).append("</nonProxyHosts></proxy>\n");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
