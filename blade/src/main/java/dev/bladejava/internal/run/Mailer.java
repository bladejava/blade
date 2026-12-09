package dev.bladejava.internal.run;

import dev.bladejava.Job;
import dev.bladejava.Mail;
import dev.bladejava.Problem;
import dev.bladejava.Write;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Pattern;
import javax.net.ssl.SSLSocketFactory;

/**
 * Renders safe Markdown + argument templates into plain text and HTML, writes transactional outbox rows
 * into {@code blade_mail}, delivers them via Resend HTTP API, generic HTTP Mail API, or Angus Mail SMTP
 * (in that priority order), and lists them for {@code /blade}.
 */
public final class Mailer {
    private static final int[] BACKOFF_SECONDS = {5, 25, 125, 600, 3600};
    private static final String DEFAULT_RESEND_URL = "https://api.resend.com";
    private static final char SENTINEL_START = '\uE000';
    private static final char SENTINEL_END = '\uE001';
    private static final Pattern FORMAT_SPEC = Pattern.compile("%(?:(\\d+)\\$)?([-+# 0,(<]*)(\\d+)?(?:\\.(\\d+))?([a-zA-Z%])");

    public record Rendered(String plain, String html) {}

    public record OutboxRow(long id, String recipient, String subject, String plainBody, String htmlBody,
                     String state, int tries, Optional<String> lastError, Instant createdAt, Optional<Instant> sentAt) {}

    private record DueMail(long id, String recipient, String subject, String plainBody, String htmlBody, int tries) {}

    private sealed interface Channel {
        record Resend(String apiKey, String baseUrl) implements Channel {}
        record HttpApi(String url, String apiKey) implements Channel {}
        record Smtp(String smtpUrl) implements Channel {}
    }

    private static final class PermanentMailException extends RuntimeException {
        PermanentMailException(String message) {
            super(message);
        }
    }

    private final Database database;
    private final SettingsStore settings;
    private final boolean online;
    private final Optional<String> bladeUrl;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public Mailer(Database database, SettingsStore settings) {
        this(database, settings, false, Optional.empty());
    }

    public Mailer(Database database, SettingsStore settings, boolean online) {
        this(database, settings, online, Optional.empty());
    }

    public Mailer(Database database, SettingsStore settings, boolean online, Optional<String> bladeUrl) {
        this.database = database;
        this.settings = settings;
        this.online = online;
        this.bladeUrl = bladeUrl == null ? Optional.empty() : bladeUrl;
    }

    /** Called by {@link Mail#send}. Writes to {@code blade_mail} inside the active write transaction. */
    public static void enqueue(String to, String subject, String text, Object... args) {
        if (!Database.CURRENT.isBound() || Database.CURRENT.get().readOnly) {
            throw new IllegalStateException("Mail.send works in a @Write without Job, and in a method called through job.save");
        }
        var cleanTo = validateHeader("recipient", to);
        if (!cleanTo.contains("@")) {
            throw new Problem("Invalid email address: " + cleanTo);
        }
        var cleanSubject = validateHeader("subject", subject);
        if (text == null) throw new IllegalArgumentException("Mail text must not be null");
        var rendered = render(text, args == null ? new Object[0] : args);
        Sql.run("insert into blade_mail(recipient, subject, plain_body, html_body, state) values(?, ?, ?, ?, 'PENDING')",
                cleanTo, cleanSubject, rendered.plain, rendered.html);
        Database.CURRENT.get().wakeAfterCommit = true;
    }

    private static String validateHeader(String field, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Mail " + field + " must not be blank");
        }
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Mail " + field + " must not contain line breaks");
        }
        return value.strip();
    }

    // ---- Safe Markdown + Format Rendering

    /**
     * Parses Markdown structure on the constant template FIRST, substituting arguments only as inert text/URLs
     * so user-supplied arguments can never inject HTML tags, bold formatting, or clickable links.
     */
    public static Rendered render(String template, Object... args) {
        var formattedArgs = new ArrayList<String>();
        var tokenized = tokenizeFormatSpecifiers(template, args, formattedArgs);

        var normalized = tokenized.replace("\r\n", "\n").replace('\r', '\n');
        var rawBlocks = normalized.split("\n[ \t]*\n+");
        var plainBlocks = new ArrayList<String>();
        var htmlBlocks = new ArrayList<String>();

        for (var rawBlock : rawBlocks) {
            var block = rawBlock.strip();
            if (block.isEmpty()) continue;
            var lines = block.split("\n", -1);
            boolean isList = true;
            for (var line : lines) {
                var trimmed = line.stripLeading();
                if (!trimmed.startsWith("- ") && !trimmed.startsWith("* ")) {
                    isList = false;
                    break;
                }
            }
            if (isList) {
                var plainList = new StringBuilder();
                var htmlList = new StringBuilder("<ul>");
                for (int i = 0; i < lines.length; i++) {
                    var item = lines[i].stripLeading().substring(2);
                    if (i > 0) plainList.append('\n');
                    plainList.append("- ").append(renderInlinePlain(item, formattedArgs));
                    htmlList.append("<li>").append(renderInlineHtml(item, formattedArgs)).append("</li>");
                }
                htmlList.append("</ul>");
                plainBlocks.add(plainList.toString());
                htmlBlocks.add(htmlList.toString());
            } else {
                var plainPara = new StringBuilder();
                var htmlPara = new StringBuilder("<p>");
                for (int i = 0; i < lines.length; i++) {
                    if (i > 0) {
                        plainPara.append('\n');
                        htmlPara.append("<br>");
                    }
                    plainPara.append(renderInlinePlain(lines[i], formattedArgs));
                    htmlPara.append(renderInlineHtml(lines[i], formattedArgs));
                }
                htmlPara.append("</p>");
                plainBlocks.add(plainPara.toString());
                htmlBlocks.add(htmlPara.toString());
            }
        }
        return new Rendered(String.join("\n\n", plainBlocks), String.join("\n", htmlBlocks));
    }

    private static String tokenizeFormatSpecifiers(String template, Object[] args, List<String> formattedArgs) {
        var out = new StringBuilder();
        var m = FORMAT_SPEC.matcher(template);
        int last = 0;
        int autoIndex = 0;
        while (m.find()) {
            out.append(template, last, m.start());
            last = m.end();
            var conversion = m.group(5);
            if (conversion.equals("%")) {
                out.append('%');
                continue;
            }
            if (conversion.equals("n")) {
                out.append('\n');
                continue;
            }
            int argIdx;
            if (m.group(1) != null) {
                argIdx = Integer.parseInt(m.group(1)) - 1;
            } else {
                argIdx = autoIndex++;
            }
            if (argIdx < 0 || argIdx >= args.length) {
                throw new IllegalArgumentException("Missing mail argument at index " + argIdx + " for format '" + m.group(0) + "'");
            }
            // Strip positional index so String.format applies to the single argument
            String singleSpec = "%" + (m.group(2) == null ? "" : m.group(2))
                    + (m.group(3) == null ? "" : m.group(3))
                    + (m.group(4) == null ? "" : "." + m.group(4))
                    + conversion;
            String value = String.format(Locale.ROOT, singleSpec, args[argIdx]);
            int tokenIdx = formattedArgs.size();
            formattedArgs.add(value);
            out.append(SENTINEL_START).append(tokenIdx).append(SENTINEL_END);
        }
        out.append(template, last, template.length());
        return out.toString();
    }

    private static String renderInlineHtml(String line, List<String> args) {
        var out = new StringBuilder();
        int i = 0;
        while (i < line.length()) {
            if (line.charAt(i) == '[') {
                int closeBracket = findClosing(line, i + 1, ']');
                if (closeBracket > i && closeBracket + 1 < line.length() && line.charAt(closeBracket + 1) == '(') {
                    int closeParen = findClosing(line, closeBracket + 2, ')');
                    if (closeParen > closeBracket + 1) {
                        var labelTokenized = line.substring(i + 1, closeBracket);
                        var hrefTokenized = line.substring(closeBracket + 2, closeParen);
                        var resolvedHref = expandPlain(hrefTokenized, args).strip();
                        if (isSafeHref(resolvedHref)) {
                            out.append("<a href=\"").append(escapeHtml(resolvedHref)).append("\">")
                                    .append(renderBoldHtml(labelTokenized, args))
                                    .append("</a>");
                        } else {
                            // Neutralize unsafe link schemes (javascript:, data:, etc.) as plain escaped text.
                            out.append(renderBoldHtml(labelTokenized, args));
                        }
                        i = closeParen + 1;
                        continue;
                    }
                }
            }
            if (line.startsWith("**", i)) {
                int close = line.indexOf("**", i + 2);
                if (close > i + 2) {
                    out.append("<strong>").append(expandHtml(line.substring(i + 2, close), args)).append("</strong>");
                    i = close + 2;
                    continue;
                }
            }
            if (line.charAt(i) == SENTINEL_START) {
                int end = line.indexOf(SENTINEL_END, i + 1);
                if (end > i + 1) {
                    int idx = Integer.parseInt(line.substring(i + 1, end));
                    out.append(escapeHtml(args.get(idx)));
                    i = end + 1;
                    continue;
                }
            }
            out.append(escapeHtmlChar(line.charAt(i)));
            i++;
        }
        return out.toString();
    }

    private static String renderBoldHtml(String text, List<String> args) {
        var out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("**", i)) {
                int close = text.indexOf("**", i + 2);
                if (close > i + 2) {
                    out.append("<strong>").append(expandHtml(text.substring(i + 2, close), args)).append("</strong>");
                    i = close + 2;
                    continue;
                }
            }
            if (text.charAt(i) == SENTINEL_START) {
                int end = text.indexOf(SENTINEL_END, i + 1);
                if (end > i + 1) {
                    int idx = Integer.parseInt(text.substring(i + 1, end));
                    out.append(escapeHtml(args.get(idx)));
                    i = end + 1;
                    continue;
                }
            }
            out.append(escapeHtmlChar(text.charAt(i)));
            i++;
        }
        return out.toString();
    }

    private static String renderInlinePlain(String line, List<String> args) {
        var out = new StringBuilder();
        int i = 0;
        while (i < line.length()) {
            if (line.charAt(i) == '[') {
                int closeBracket = findClosing(line, i + 1, ']');
                if (closeBracket > i && closeBracket + 1 < line.length() && line.charAt(closeBracket + 1) == '(') {
                    int closeParen = findClosing(line, closeBracket + 2, ')');
                    if (closeParen > closeBracket + 1) {
                        var label = renderBoldPlain(line.substring(i + 1, closeBracket), args);
                        var href = expandPlain(line.substring(closeBracket + 2, closeParen), args).strip();
                        if (isSafeHref(href) && !label.equals(href)) {
                            out.append(label).append(" (").append(href).append(')');
                        } else {
                            out.append(label);
                        }
                        i = closeParen + 1;
                        continue;
                    }
                }
            }
            if (line.startsWith("**", i)) {
                int close = line.indexOf("**", i + 2);
                if (close > i + 2) {
                    out.append(expandPlain(line.substring(i + 2, close), args));
                    i = close + 2;
                    continue;
                }
            }
            if (line.charAt(i) == SENTINEL_START) {
                int end = line.indexOf(SENTINEL_END, i + 1);
                if (end > i + 1) {
                    int idx = Integer.parseInt(line.substring(i + 1, end));
                    out.append(args.get(idx));
                    i = end + 1;
                    continue;
                }
            }
            out.append(line.charAt(i));
            i++;
        }
        return out.toString();
    }

    private static String renderBoldPlain(String text, List<String> args) {
        var out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("**", i)) {
                int close = text.indexOf("**", i + 2);
                if (close > i + 2) {
                    out.append(expandPlain(text.substring(i + 2, close), args));
                    i = close + 2;
                    continue;
                }
            }
            if (text.charAt(i) == SENTINEL_START) {
                int end = text.indexOf(SENTINEL_END, i + 1);
                if (end > i + 1) {
                    int idx = Integer.parseInt(text.substring(i + 1, end));
                    out.append(args.get(idx));
                    i = end + 1;
                    continue;
                }
            }
            out.append(text.charAt(i));
            i++;
        }
        return out.toString();
    }

    private static String expandPlain(String text, List<String> args) {
        var out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) == SENTINEL_START) {
                int end = text.indexOf(SENTINEL_END, i + 1);
                if (end > i + 1) {
                    out.append(args.get(Integer.parseInt(text.substring(i + 1, end))));
                    i = end + 1;
                    continue;
                }
            }
            out.append(text.charAt(i++));
        }
        return out.toString();
    }

    private static String expandHtml(String text, List<String> args) {
        var out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) == SENTINEL_START) {
                int end = text.indexOf(SENTINEL_END, i + 1);
                if (end > i + 1) {
                    out.append(escapeHtml(args.get(Integer.parseInt(text.substring(i + 1, end)))));
                    i = end + 1;
                    continue;
                }
            }
            out.append(escapeHtmlChar(text.charAt(i++)));
        }
        return out.toString();
    }

    private static int findClosing(String s, int from, char target) {
        for (int i = from; i < s.length(); i++) {
            if (s.charAt(i) == SENTINEL_START) {
                int end = s.indexOf(SENTINEL_END, i + 1);
                if (end > i) { i = end; continue; }
            }
            if (s.charAt(i) == target) return i;
        }
        return -1;
    }

    private static boolean isSafeHref(String url) {
        if (url.isEmpty() || url.indexOf('\r') >= 0 || url.indexOf('\n') >= 0 || url.indexOf('\0') >= 0) return false;
        var lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:");
    }

    private static String escapeHtml(String s) {
        var out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) out.append(escapeHtmlChar(s.charAt(i)));
        return out.toString();
    }

    private static String escapeHtmlChar(char c) {
        return switch (c) {
            case '&' -> "&amp;";
            case '<' -> "&lt;";
            case '>' -> "&gt;";
            case '"' -> "&quot;";
            case '\'' -> "&#39;";
            default -> String.valueOf(c);
        };
    }

    // ---- Background HTTP-first & SMTP Delivery

    public boolean isConfigured() {
        return settings.hasMailConfigured();
    }

    private Optional<Channel> activeChannel() {
        try {
            var resendKey = settings.bladeString("resendApiKey", "").strip();
            if (!resendKey.isEmpty()) {
                var baseUrl = settings.envOptional("RESEND_API_URL")
                        .map(String::strip)
                        .filter(s -> !s.isEmpty())
                        .orElse(DEFAULT_RESEND_URL);
                return Optional.of(new Channel.Resend(resendKey, baseUrl));
            }
            var mailApiUrl = settings.bladeString("mailApiUrl", "").strip();
            if (!mailApiUrl.isEmpty()) {
                var mailApiKey = settings.bladeString("mailApiKey", "").strip();
                return Optional.of(new Channel.HttpApi(mailApiUrl, mailApiKey));
            }
            var smtpUrl = settings.bladeString("smtpUrl", "").strip();
            if (!smtpUrl.isEmpty()) {
                return Optional.of(new Channel.Smtp(smtpUrl));
            }
            return Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private Optional<String> configuredFromAddress() {
        var explicit = settings.envOptional("MAIL_FROM").map(String::strip).filter(s -> !s.isEmpty());
        if (explicit.isPresent()) return explicit;
        if (bladeUrl.isPresent()) {
            try {
                var host = URI.create(bladeUrl.get().strip()).getHost();
                if (host != null && !host.isBlank()) return Optional.of("noreply@" + host);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return Optional.empty();
    }

    private String fromAddress() {
        return configuredFromAddress().orElse("noreply@localhost");
    }

    /** Claims and sends due pending emails using the highest-priority configured channel. */
    public void deliverDue() {
        var channel = activeChannel();
        if (channel.isEmpty()) return;

        var due = Sql.list(DueMail.class, """
                update blade_mail set next_at = now() + interval '1 minute'
                where id in (select id from blade_mail where state = 'PENDING' and next_at <= now() order by id limit 10 for update skip locked)
                returning id, recipient, subject, plain_body, html_body, tries""");
        for (var mail : due) {
            Thread.ofVirtual().name("blade-mail-" + mail.id).start(() -> sendOne(channel.get(), mail));
        }
    }

    private void sendOne(Channel channel, DueMail mail) {
        String secretToRedact = switch (channel) {
            case Channel.Resend r -> r.apiKey();
            case Channel.HttpApi h -> h.apiKey();
            case Channel.Smtp s -> s.smtpUrl();
        };
        try {
            switch (channel) {
                case Channel.Resend r -> deliverResend(r.baseUrl(), r.apiKey(), fromAddress(), mail);
                case Channel.HttpApi h -> deliverHttpApi(h.url(), h.apiKey(), fromAddress(), mail);
                case Channel.Smtp s -> deliverSmtp(s.smtpUrl(), configuredFromAddress().orElse(null),
                        mail.recipient, mail.subject, mail.plainBody, mail.htmlBody, online, null);
            }
            database.statement(() -> Sql.run(
                    "update blade_mail set state = 'SENT', sent_at = now(), last_error = null where id = ?", mail.id));
        } catch (PermanentMailException e) {
            String safeErr = redact(e.getMessage(), secretToRedact);
            Logs.LOG.log(Level.WARNING, "Mail {0} to {1} permanently rejected: {2}", mail.id, mail.recipient, safeErr);
            try {
                database.statement(() -> Sql.run(
                        "update blade_mail set state = 'FAILED', tries = ?, last_error = ? where id = ? and state = 'PENDING'",
                        mail.tries + 1, safeErr, mail.id));
            } catch (Exception dbErr) {
                Logs.LOG.log(Level.WARNING, "Could not mark failed mail row " + mail.id, dbErr);
            }
        } catch (Exception e) {
            int nextTries = mail.tries + 1;
            int delay = BACKOFF_SECONDS[Math.min(nextTries - 1, BACKOFF_SECONDS.length - 1)];
            String rawMsg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            String safeErr = redact(rawMsg, secretToRedact);
            Logs.LOG.log(Level.WARNING, "Mail {0} to {1} failed (try {2}), retrying in {3}s: {4}",
                    mail.id, mail.recipient, nextTries, delay, safeErr);
            try {
                database.statement(() -> Sql.run(
                        "update blade_mail set tries = ?, last_error = ?, next_at = now() + (? || ' seconds')::interval where id = ? and state = 'PENDING'",
                        nextTries, safeErr, String.valueOf(delay), mail.id));
            } catch (Exception dbErr) {
                Logs.LOG.log(Level.WARNING, "Could not update failed mail row " + mail.id, dbErr);
            }
        }
    }

    private void deliverResend(String baseUrl, String apiKey, String from, DueMail mail) throws IOException, InterruptedException {
        var trimmed = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        var endpoint = validateHttpEndpoint("RESEND_API_URL", trimmed + "/emails");
        var payload = JsonCodec.print(JsonCodec.object(
                "from", from,
                "to", List.of(mail.recipient),
                "subject", mail.subject,
                "html", mail.htmlBody,
                "text", mail.plainBody));
        var req = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        var res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        handleHttpResponse("Resend API", res.statusCode(), res.body(), apiKey);
    }

    private void deliverHttpApi(String rawUrl, String apiKey, String from, DueMail mail) throws IOException, InterruptedException {
        var endpoint = validateHttpEndpoint("MAIL_API_URL", rawUrl);
        var payload = JsonCodec.print(JsonCodec.object(
                "from", from,
                "to", mail.recipient,
                "subject", mail.subject,
                "html", mail.htmlBody,
                "text", mail.plainBody));
        var builder = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        if (apiKey != null && !apiKey.isEmpty()) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        var res = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        handleHttpResponse("Mail API", res.statusCode(), res.body(), apiKey);
    }

    private URI validateHttpEndpoint(String settingName, String rawUrl) {
        URI uri;
        try {
            uri = URI.create(rawUrl.strip());
        } catch (IllegalArgumentException e) {
            throw new PermanentMailException(settingName + " is not a valid URL");
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        var host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new PermanentMailException(settingName + " is missing a host");
        }
        if (scheme.equals("https")) return uri;
        if (scheme.equals("http") && !online && isLoopback(host)) return uri;
        throw new PermanentMailException(settingName + " must use https://");
    }

    private static void handleHttpResponse(String provider, int status, String body, String secret) throws IOException {
        if (status >= 200 && status < 300) return;
        String detail = summarizeBody(body, secret);
        String msg = provider + " returned HTTP " + status + (detail.isEmpty() ? "" : ": " + detail);
        if (status == 429 || status >= 500) {
            throw new IOException(msg);
        }
        throw new PermanentMailException(msg);
    }

    private static String summarizeBody(String body, String secret) {
        if (body == null || body.isBlank()) return "";
        String clean = redact(body.replaceAll("\\s+", " ").strip(), secret);
        return clean.length() > 300 ? clean.substring(0, 300) + "..." : clean;
    }

    private static String redact(String text, String secret) {
        if (text == null) return "";
        if (secret == null || secret.isEmpty()) return text;
        return text.replace(secret, "***");
    }

    public static void deliverSmtp(String rawUrl, String recipient, String subject, String plainBody, String htmlBody,
                                   boolean online, SSLSocketFactory sslSocketFactory) throws MessagingException {
        deliverSmtp(rawUrl, null, recipient, subject, plainBody, htmlBody, online, sslSocketFactory);
    }

    public static void deliverSmtp(String rawUrl, String defaultFrom, String recipient, String subject, String plainBody, String htmlBody,
                                   boolean online, SSLSocketFactory sslSocketFactory) throws MessagingException {
        var uri = URI.create(rawUrl.strip());
        var scheme = uri.getScheme() == null ? "smtp" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean implicitTls = scheme.equals("smtps");
        if (!scheme.equals("smtp") && !implicitTls) {
            throw new IllegalArgumentException("SMTP_URL must start with smtp:// or smtps://");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IllegalArgumentException("SMTP_URL is missing host");
        int port = uri.getPort() > 0 ? uri.getPort() : (implicitTls ? 465 : 587);
        String username = null;
        String password = null;
        if (uri.getRawUserInfo() != null) {
            var parts = uri.getRawUserInfo().split(":", 2);
            username = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            password = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
        }
        String from = (defaultFrom != null && !defaultFrom.isBlank()) ? defaultFrom.strip() : "noreply@" + host;
        boolean explicitFrom = false;
        boolean explicitTlsRequired = false;
        if (uri.getRawQuery() != null) {
            for (var pair : uri.getRawQuery().split("&")) {
                var kv = pair.split("=", 2);
                if (kv.length != 2) continue;
                var key = kv[0].toLowerCase(Locale.ROOT);
                var val = URLDecoder.decode(kv[1], StandardCharsets.UTF_8).strip();
                if (key.equals("from") && !val.isBlank()) {
                    from = val;
                    explicitFrom = true;
                } else if ((key.equals("tls") || key.equals("starttls"))
                        && (val.equalsIgnoreCase("required") || val.equalsIgnoreCase("true") || val.equals("1"))) {
                    explicitTlsRequired = true;
                }
            }
        }
        if (username != null && username.contains("@") && !explicitFrom && (defaultFrom == null || defaultFrom.isBlank())) {
            from = username;
        }

        String protocol = implicitTls ? "smtps" : "smtp";
        var props = new Properties();
        props.put("mail.transport.protocol", protocol);
        props.put("mail." + protocol + ".host", host);
        props.put("mail." + protocol + ".port", Integer.toString(port));
        props.put("mail." + protocol + ".connectiontimeout", "10000");
        props.put("mail." + protocol + ".timeout", "15000");
        props.put("mail." + protocol + ".writetimeout", "15000");
        // Always verify server certificate hostname against the target SMTP host.
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtps.ssl.checkserveridentity", "true");

        if (implicitTls) {
            props.put("mail.smtps.ssl.enable", "true");
            if (sslSocketFactory != null) {
                props.put("mail.smtps.ssl.socketFactory", sslSocketFactory);
                props.put("mail.smtps.ssl.socketFactory.fallback", "false");
            }
        } else {
            props.put("mail.smtp.starttls.enable", "true");
            // Never silently downgrade to plaintext in online mode, when authenticating, on non-loopback hosts, or when TLS is requested.
            boolean requireTls = online || username != null || !isLoopback(host) || explicitTlsRequired;
            props.put("mail.smtp.starttls.required", Boolean.toString(requireTls));
            if (sslSocketFactory != null) {
                props.put("mail.smtp.ssl.socketFactory", sslSocketFactory);
                props.put("mail.smtp.ssl.socketFactory.fallback", "false");
            }
        }
        if (username != null) {
            props.put("mail." + protocol + ".auth", "true");
        }

        var session = Session.getInstance(props);
        var message = new MimeMessage(session);
        message.setFrom(new InternetAddress(from));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(recipient));
        message.setSubject(subject, StandardCharsets.UTF_8.name());
        message.setSentDate(new Date());

        var alternative = new MimeMultipart("alternative");
        var plainPart = new MimeBodyPart();
        plainPart.setText(plainBody, StandardCharsets.UTF_8.name(), "plain");
        var htmlPart = new MimeBodyPart();
        htmlPart.setText(htmlBody, StandardCharsets.UTF_8.name(), "html");
        alternative.addBodyPart(plainPart);
        alternative.addBodyPart(htmlPart);
        message.setContent(alternative);
        message.saveChanges();

        Transport transport = session.getTransport(protocol);
        try {
            if (username != null) {
                transport.connect(host, port, username, password);
            } else {
                transport.connect();
            }
            transport.sendMessage(message, message.getAllRecipients());
        } finally {
            if (transport.isConnected()) {
                try {
                    transport.close();
                } catch (MessagingException ignored) {
                }
            }
        }
    }

    private static boolean isLoopback(String host) {
        var lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("localhost") || lower.equals("127.0.0.1") || lower.equals("::1") || lower.equals("[::1]");
    }

    // ---- Admin view for /blade

    public List<Map<String, Object>> listRecent(int limit) throws Exception {
        return database.statement(() -> Sql.list(OutboxRow.class, """
                select id, recipient, subject, plain_body, html_body, state, tries, last_error, created_at, sent_at
                from blade_mail order by id desc limit ?""", limit))
                .stream()
                .map(r -> {
                    var json = JsonCodec.object(
                            "id", r.id,
                            "to", r.recipient,
                            "subject", r.subject,
                            "plain", r.plainBody,
                            "html", r.htmlBody,
                            "state", r.state.toLowerCase(Locale.ROOT),
                            "tries", r.tries,
                            "createdAt", r.createdAt.toString());
                    r.lastError.ifPresent(err -> json.put("lastError", err));
                    r.sentAt.ifPresent(at -> json.put("sentAt", at.toString()));
                    return json;
                }).toList();
    }
}
