package dev.bladejava.internal.model;

import dev.bladejava.Json;
import dev.bladejava.Problem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** In this package because over HTTP only whole requests can be tried, not the parser and the printer alone. */
class JsonTest {
    private static final String PIECES = "{}[]\",:\\/u0019aFeE+-.tfn \n\0é😀";

    private final Random random = new Random(3);

    @Test
    void anyTextIsAValueThatSurvivesPrintingOrAProblem() {
        for (int i = 0; i < 20_000; i++) {
            var tree = tree(0);
            var text = JsonCodec.print(tree);
            assertEquals(tree, JsonCodec.parse(text), text);
            check(mutated(text));
            check(text(30));
            check(number());
        }
    }

    private static void check(String text) {
        Object tree;
        try {
            tree = JsonCodec.parse(text);
        } catch (Problem expected) {
            return;
        } catch (Throwable e) {
            throw new AssertionError("Parsing " + text, e);
        }
        try {
            assertEquals(tree, JsonCodec.parse(JsonCodec.print(tree)), text);
        } catch (RuntimeException e) {
            throw new AssertionError("Printing " + text, e);
        }
    }

    private Object tree(int depth) {
        return switch (random.nextInt(depth < 5 ? 7 : 5)) {
            case 0 -> null;
            case 1 -> random.nextBoolean();
            case 2 -> new BigDecimal(random.nextLong()).movePointLeft(random.nextInt(30));
            case 3, 4 -> text(8);
            case 5 -> {
                var list = new ArrayList<>();
                for (int i = random.nextInt(4); i > 0; i--) list.add(tree(depth + 1));
                yield list;
            }
            default -> {
                var map = new LinkedHashMap<String, Object>();
                for (int i = random.nextInt(4); i > 0; i--) map.put(text(8), tree(depth + 1));
                yield map;
            }
        };
    }

    private String mutated(String text) {
        var out = new StringBuilder(text);
        for (int i = random.nextInt(3); i >= 0; i--) {
            int from = random.nextInt(out.length() + 1);
            int to = Math.min(out.length(), from + random.nextInt(3));
            out.replace(from, to, text(3));
        }
        return out.toString();
    }

    private String text(int maxLength) {
        var out = new StringBuilder();
        for (int i = random.nextInt(maxLength + 1); i > 0; i--) out.append(PIECES.charAt(random.nextInt(PIECES.length())));
        return out.toString();
    }

    /** Around the limits: 1,100 characters and an exponent of 1000. */
    private String number() {
        var zeros = "0".repeat(random.nextInt(1100));
        var exponent = random.nextBoolean() ? "" : "e" + (random.nextInt(2100) - 1050);
        return (random.nextBoolean() ? "0." + zeros : "1" + zeros + ".") + random.nextInt(1000) + exponent;
    }
}
