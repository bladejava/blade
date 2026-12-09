package wiki;

import dev.bladejava.Blade;
import dev.bladejava.Problem;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WikiTest {
    private final Blade blade = Blade.run();
    private final String ann = blade.signIn("Ann");
    private final String bob = blade.signIn("Bob");

    @AfterEach
    void close() {
        blade.close();
    }

    @Test
    void whatAnnWritesBobFindsInEnglishAndInChinese() {
        blade.as(ann).call(Wiki::add, "Releases", "No releases after Thursday.");
        blade.as(ann).call(Wiki::add, "发版", "周四以后不发版。");
        blade.as(ann).call(Wiki::add, "Expenses", "Send the receipt.");

        assertEquals(List.of("Releases"), titles("thursday", "release"));
        assertEquals(List.of("发版"), titles("周四", "上线"));
        assertEquals(List.of(), titles("100%"));
    }

    @Test
    void nobodyOverwritesAChangeTheyHaveNotSeen() {
        var page = blade.as(ann).call(Wiki::add, "Releases", "On Monday.");
        blade.as(bob).call(Wiki::edit, page.id(), "Releases", "On Tuesday.", page.version());

        assertThrows(Problem.class, () -> blade.as(ann).call(Wiki::edit, page.id(), "Releases", "On Friday.", page.version()));
        assertEquals("On Tuesday.", blade.as(ann).call(Wiki::pages).getFirst().text());
    }

    @Test
    void aPageNeedsATitle() {
        assertThrows(Problem.class, () -> blade.as(ann).call(Wiki::add, " ", "Text"));
    }

    private List<String> titles(String... words) {
        return blade.as(bob).call(Wiki::search, List.of(words)).stream().map(Wiki.Page::title).toList();
    }
}
