package dev.bladejava.internal.web;

import dev.bladejava.internal.model.JsonCodec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Loads the self-contained HTML, CSS, and JS resources for {@code /blade} pages. */
final class AdminPages {
    private static final String SHARED_CSS = load("admin/shared.css");
    private static final String COMMON_JS = load("admin/common.js");
    private static final String ADMIN_HTML = assemble("admin");
    private static final String LOGIN_HTML = assemble("login");
    private static final String ACCOUNT_HTML = assemble("account");
    private static final String SETUP_HTML = assemble("setup");
    private static final String RESET_HTML = assemble("reset");

    private AdminPages() {}

    static String admin(String appName) {
        return ADMIN_HTML.replace("{{APP_NAME}}", escapeHtml(appName));
    }

    static String login(String appName) {
        return LOGIN_HTML.replace("{{APP_NAME}}", escapeHtml(appName));
    }

    static String account(String appName) {
        return ACCOUNT_HTML.replace("{{APP_NAME}}", escapeHtml(appName));
    }

    static String setup(String appName, String token) {
        return SETUP_HTML
                .replace("{{APP_NAME}}", escapeHtml(appName))
                .replace("{{TOKEN_JSON}}", jsonForScript(token));
    }

    static String reset(String appName, String token) {
        return RESET_HTML
                .replace("{{APP_NAME}}", escapeHtml(appName))
                .replace("{{TOKEN_JSON}}", jsonForScript(token));
    }

    private static String assemble(String page) {
        return load("admin/" + page + ".html")
                .replace("{{SHARED_CSS}}", SHARED_CSS)
                .replace("{{COMMON_JS}}", COMMON_JS)
                .replace("{{PAGE_JS}}", load("admin/" + page + ".js"));
    }

    private static String load(String name) {
        try (var in = AdminPages.class.getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("Missing Blade admin resource: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String jsonForScript(String value) {
        return JsonCodec.print(value).replace("<", "\\u003c");
    }
}
