package wiki;

import dev.bladejava.Db;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Write;
import java.util.List;

import static dev.bladejava.Who.ANY_USER;

/** The pages of one team. People read and write them in the browser, agents over MCP. BLADE_SIGNUP=invite keeps strangers out. */
class Wiki {
    record Page(long id, String title, String text, int version) {}

    /** Pages with any of the words, most words first. Full-text search cannot split Chinese into words, so this looks for parts of the text. */
    private static final String FIND = """
            select p.id, p.title, p.text, p.version
            from page p, unnest(?::text[]) word
            where strpos(lower(p.title || ' ' || p.text), lower(word)) > 0
            group by p.id order by count(*) desc, p.id limit 3""";

    @Read(ANY_USER)
    List<Page> search(List<String> words) {
        return Db.list(Page.class, FIND, words);
    }

    @Read(ANY_USER)
    List<Page> pages() {
        return Db.list(Page.class, "select id, title, text, version from page order by id");
    }

    @Write(ANY_USER)
    Page add(String title, String text) {
        return Db.one(Page.class, "insert into page(title, text) values(?, ?) returning id, title, text, version",
                filled(title, "title"), filled(text, "text"));
    }

    @Write(value = ANY_USER, about = "Change a page. Send the version you read.")
    Page edit(long id, String title, String text, int version) {
        return Db.list(Page.class, """
                update page set title = ?, text = ?, version = version + 1
                where id = ? and version = ? returning id, title, text, version""",
                filled(title, "title"), filled(text, "text"), id, version)
                .stream().findFirst()
                .orElseThrow(() -> new Problem("Somebody changed this page after you opened it. Open it again first."));
    }

    private static String filled(String value, String name) {
        if (value.isBlank()) throw new Problem("The " + name + " is empty.");
        return value.strip();
    }
}
