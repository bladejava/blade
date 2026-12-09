package dev.bladejava.test;

import dev.bladejava.Job;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class StartupValidationTest {

    public record Item(int id, String label) {}

    public static final class NonRecordPojo {
        public final String value;
        public NonRecordPojo(String value) { this.value = value; }
    }

    public record RecordWithMap(Map<Integer, String> entries) {}

    public static class AlphaApp {
        @Read(value = EVERYONE, about = "Read from alpha")
        public String alphaPing() { return "alpha"; }
    }

    public static class BetaApp {
        @Read(value = EVERYONE, about = "Read from beta")
        public String betaPing() { return "beta"; }
    }

    static class One {
        static class Orders {
            @Read(EVERYONE)
            String list() { return "one"; }
        }
    }

    static class Two {
        static class Orders {
            @Read(EVERYONE)
            String find() { return "two"; }
        }
    }

    static class Orders_old {
        @Read(EVERYONE)
        String list() { return "old"; }
    }

    static class Orders {
        @Read(EVERYONE)
        String old_list() { return "new"; }
    }

    static class APIKeys {
        @Read(EVERYONE)
        String list() { return "keys"; }
    }

    static class Blade {
        @Read(EVERYONE)
        String list() { return "mine"; }
    }

    public static class OverloadedApp {
        @Read(EVERYONE)
        public String overloadedAction(String text) { return text; }

        @Read(EVERYONE)
        public int overloadedAction(int number) { return number; }
    }

    @Test
    void anActionIsNamedAfterItsClassAndMethod() throws Exception {
        try (var app = Server.start(new AlphaApp(), new BetaApp(), new APIKeys(), new Orders_old())) {
            assertEquals("\"keys\"", TestSupport.get(app.port(), "/api/apiKeys/list").body());
            assertEquals("\"old\"", TestSupport.get(app.port(), "/api/orders_old/list").body());
            var r1 = TestSupport.get(app.port(), "/api/alphaApp/alphaPing");
            assertEquals(200, r1.status);
            assertEquals("alpha", TestSupport.Json.asString(r1.json()));

            var r2 = TestSupport.get(app.port(), "/api/betaApp/betaPing");
            assertEquals(200, r2.status);
            assertEquals("beta", TestSupport.Json.asString(r2.json()));
        }
    }

    @Test
    void classesAndActionsThatWouldShareANameStopIt() {
        assertStartupFailsWith("Two classes with actions are both 'orders'", new One.Orders(), new Two.Orders());
        assertStartupFailsWith("Two actions are both the tool 'orders_old_list' for a model", new Orders_old(), new Orders());
        assertStartupFailsWith("is in a class named Blade, which is for Blade's own actions", new Blade());
    }

    @Test
    void overloadedActionStopsStartupNamingBothMethods() {
        var ex = assertThrows(IllegalStateException.class,
                () -> startAndClose(new OverloadedApp()));
        String msg = fullMessage(ex);
        assertTrue(countOccurrences(msg, "overloadedAction") >= 2
                        || (msg.contains("overloadedAction") && msg.contains("String") && msg.contains("int")),
                "Error must name both overloaded methods, got: " + msg);
    }

    @Test
    void classCompiledWithoutParametersStopsStartupWithFixHint(@TempDir Path tempDir) throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "JDK compiler must be available");

        Path src = tempDir.resolve("NoParamsApp.java");
        Files.writeString(src, """
                import dev.bladejava.Read;
                public class NoParamsApp {
                    @Read(dev.bladejava.Who.EVERYONE)
                    public String greet(String personName) {
                        return "hello " + personName;
                    }
                }
                """, StandardCharsets.UTF_8);

        int rc = compiler.run(null, null, null,
                "-cp", System.getProperty("java.class.path"),
                "-d", tempDir.toString(),
                src.toString());
        assertEquals(0, rc, "Compiling fixture without -parameters must succeed");

        try (URLClassLoader loader = new URLClassLoader(new URL[]{tempDir.toUri().toURL()},
                getClass().getClassLoader())) {
            Object app = loader.loadClass("NoParamsApp").getDeclaredConstructor().newInstance();
            var ex = assertThrows(IllegalStateException.class, () -> startAndClose(app));
            String msg = fullMessage(ex);
            assertTrue(msg.contains("-parameters"),
                    "Startup error must say how to fix missing parameter names (-parameters), got: " + msg);
        }
    }

    @Test
    void readActionRejectsRecordParameter() {
        Object app = new Object() {
            @Read(EVERYONE)
            public String readRecord(Item item) { return item.label(); }
        };
        assertStartupFailsNaming(app, "readRecord", "Item");
    }

    @Test
    void readActionRejectsListOfRecordsParameter() {
        Object app = new Object() {
            @Read(EVERYONE)
            public int readRecordList(List<Item> items) { return items.size(); }
        };
        assertStartupFailsNaming(app, "readRecordList", "Item");
    }

    @Test
    void readActionRejectsOptionalRecordParameter() {
        Object app = new Object() {
            @Read(EVERYONE)
            public boolean readOptionalRecord(Optional<Item> item) { return item.isPresent(); }
        };
        assertStartupFailsNaming(app, "readOptionalRecord", "Item");
    }

    @Test
    void readActionRejectsOptionalListParameter() {
        Object app = new Object() {
            @Read(EVERYONE)
            public boolean readOptionalList(Optional<List<String>> tags) { return tags.isPresent(); }
        };
        assertStartupFailsNaming(app, "readOptionalList", "List");
    }

    @Test
    void readActionRejectsNestedListParameter() {
        Object app = new Object() {
            @Read(EVERYONE)
            public int readNestedList(List<List<String>> matrix) { return matrix.size(); }
        };
        assertStartupFailsNaming(app, "readNestedList", "List");
    }

    @Test
    void unsupportedParameterTypesStopStartupNamingMethodAndType() {
        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withMap(Map<Integer, String> data) {}
        }, "withMap", "Map");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withSet(Set<String> data) {}
        }, "withSet", "Set");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withObject(Object data) {}
        }, "withObject", "Object");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withFloat(float amount) {}
        }, "withFloat", "float");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withShort(short count) {}
        }, "withShort", "short");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withArray(String[] tags) {}
        }, "withArray", "String");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withPojo(NonRecordPojo pojo) {}
        }, "withPojo", "NonRecordPojo");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            @SuppressWarnings("rawtypes")
            public void withRawList(List raw) {}
        }, "withRawList", "List");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            @SuppressWarnings("rawtypes")
            public void withRawOptional(Optional raw) {}
        }, "withRawOptional", "Optional");

        assertStartupFailsNaming(new Object() {
            @Write(EVERYONE)
            public void withRecordContainingMap(RecordWithMap payload) {}
        }, "withRecordContainingMap", "Map");
    }

    @Test
    void unsupportedReturnTypesStopStartupNamingMethodAndType() {
        assertStartupFailsNaming(new Object() {
            @Read(EVERYONE)
            public Map<Long, String> returnsMap() { return Map.of(); }
        }, "returnsMap", "Map");

        assertStartupFailsNaming(new Object() {
            @Read(EVERYONE)
            public Set<String> returnsSet() { return Set.of(); }
        }, "returnsSet", "Set");

        assertStartupFailsNaming(new Object() {
            @Read(EVERYONE)
            public NonRecordPojo returnsPojo() { return new NonRecordPojo("x"); }
        }, "returnsPojo", "NonRecordPojo");

        assertStartupFailsNaming(new Object() {
            @Read(EVERYONE)
            public Object returnsObject() { return "x"; }
        }, "returnsObject", "Object");
    }

    @Test
    void everyOtherStartupMistakeSaysWhatToDo() throws Exception {
        assertStartupFailsWith("has no actions. Put @Read or @Write on a method", new Object());
        assertStartupFailsWith("has both @Read and @Write. Keep one", new Object() {
            @Read(EVERYONE)
            @Write(EVERYONE)
            public void both() {}
        });

        assertStartupFailsWith("takes a Job, so it must be a @Write", new Object() {
            @Read(ADMIN)
            public void readsWithJob(Job job) {}
        });
        assertStartupFailsWith("takes at most 64 letters, digits, '-' and '_'", new Object() {
            @Read(EVERYONE)
            public void thisNameIsTooLongTogetherWithTheNameOfItsClass() {}
        });
    }

    private static void assertStartupFailsWith(String text, Object... apps) {
        var e = assertThrows(IllegalStateException.class, () -> startAndClose(apps));
        assertTrue(e.getMessage().contains(text), e.getMessage());
    }

    private static void assertStartupFailsNaming(Object app, String methodName, String typeName) {
        var ex = assertThrows(IllegalStateException.class, () -> startAndClose(app),
                "Expected startup failure for method " + methodName + " and type " + typeName);
        String msg = fullMessage(ex);
        assertTrue(msg.contains(methodName),
                "Startup error must name method '" + methodName + "', got: " + msg);
        assertTrue(msg.contains(typeName),
                "Startup error must name type '" + typeName + "', got: " + msg);
    }

    private static void startAndClose(Object... apps) {
        try (var handle = Server.start(apps)) {
            fail("Expected startup failure, got port " + handle.port());
        }
    }

    private static String fullMessage(Throwable ex) {
        StringBuilder sb = new StringBuilder();
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur.getMessage() != null) {
                sb.append(cur.getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
