package dev.bladejava.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Offline documentation bundled inside blade-cli.jar.
 */
final class Docs {
    static final List<String> PAGES = List.of(
            "2fa", "agents", "approvals", "ask", "backups", "blade-ts",
            "blade-ts-api", "booking", "changing-jobs", "cli", "company-login", "conversations",
            "database", "docker", "dokploy", "environment", "errors", "excel", "files", "forms", "github-wechat", "hear", "http-api",
            "install", "java-api", "job-api", "jobs", "limits", "login",
            "logs", "mail", "mcp", "models", "music-images", "openrouter",
            "optional-sql", "own-login", "photo-tool", "prerender", "progress", "project",
            "read-write", "s3", "saas", "schedules", "security",
            "separate-page", "settings", "several-servers", "spending", "startup-checks", "steps",
            "stripe", "stuck", "support-agent", "tables", "tests", "tokens",
            "tools", "types", "webhooks", "what-is-blade", "who");

    private record Page(String slug, String title, String description, String body) {}

    private Docs() {}

    static void run(String[] args) throws IOException {
        if (args.length == 0) {
            for (var page : loadAll()) {
                IO.println(String.format("%-18s %s", page.slug, page.description));
            }
            IO.println("Read a page with: blade docs <page> (or search: blade docs --find <word>)");
            return;
        }
        if (args[0].equals("--find") || args[0].startsWith("--find=")) {
            String query;
            if (args[0].startsWith("--find=")) {
                if (args.length != 1) throw new Main.Failure("Usage: blade docs --find <word>");
                query = args[0].substring("--find=".length());
            } else {
                if (args.length != 2) throw new Main.Failure("Usage: blade docs --find <word>");
                query = args[1];
            }
            if (query.isBlank()) throw new Main.Failure("Give a word to search for.\nUsage: blade docs --find <word>");
            find(query);
            return;
        }
        if (args.length != 1 || args[0].startsWith("-")) {
            throw new Main.Failure("Usage: blade docs [page | --find <word>]");
        }
        var wanted = args[0].replaceFirst("\\.md$", "").toLowerCase(Locale.ROOT);
        for (var page : loadAll()) {
            if (page.slug.equals(wanted)) {
                if (!page.title.isEmpty()) IO.println("# " + page.title + "\n");
                IO.println(page.body);
                return;
            }
        }
        throw new Main.Failure("Unknown doc page '" + args[0] + "'. Available: " + String.join(", ", PAGES));
    }

    private static void find(String query) throws IOException {
        var needle = query.toLowerCase(Locale.ROOT);
        int matches = 0;
        for (var page : loadAll()) {
            var lines = page.body.split("\\R");
            var snippets = new ArrayList<String>();
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].toLowerCase(Locale.ROOT).contains(needle)) {
                    snippets.add("  " + (i + 1) + ": " + lines[i].strip());
                }
            }
            boolean metaMatch = page.slug.contains(needle)
                    || page.title.toLowerCase(Locale.ROOT).contains(needle)
                    || page.description.toLowerCase(Locale.ROOT).contains(needle);
            if (metaMatch || !snippets.isEmpty()) {
                matches++;
                IO.println(page.slug + (page.title.isEmpty() ? "" : " — " + page.title));
                for (int i = 0; i < Math.min(3, snippets.size()); i++) {
                    IO.println(snippets.get(i));
                }
            }
        }
        if (matches == 0) {
            IO.println("No docs matched '" + query + "'. Run blade docs to list all pages.");
        }
    }

    private static List<Page> loadAll() throws IOException {
        var pages = new ArrayList<Page>(PAGES.size());
        for (var slug : PAGES) {
            try (var in = Docs.class.getResourceAsStream("docs/" + slug + ".md")) {
                if (in == null) throw new IOException("Missing bundled doc: " + slug + ".md");
                var raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                pages.add(parse(slug, raw));
            }
        }
        return pages;
    }

    private static Page parse(String slug, String raw) {
        var title = "";
        var description = "";
        var body = raw;
        if (raw.startsWith("---\n") || raw.startsWith("---\r\n")) {
            int end = raw.indexOf("\n---", 3);
            if (end > 0) {
                var fm = raw.substring(4, end);
                for (var line : fm.split("\\R")) {
                    if (line.startsWith("title:")) title = line.substring("title:".length()).strip();
                    else if (line.startsWith("description:")) description = line.substring("description:".length()).strip();
                }
                body = raw.substring(end + 4).stripLeading();
            }
            return new Page(slug, title, description, body.stripTrailing());
        }

        var lines = raw.split("\\R", -1);
        int start = 0;
        if (lines.length > 0 && lines[0].startsWith("# ")) {
            title = lines[0].substring(2).strip();
            start = 1;
            while (start < lines.length && lines[start].isBlank()) start++;
        }
        for (int i = start; i < lines.length; i++) {
            var line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(">")) continue;
            description = line;
            break;
        }
        var rest = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (i > start) rest.append('\n');
            rest.append(lines[i]);
        }
        return new Page(slug, title, description, rest.toString().stripTrailing());
    }
}
