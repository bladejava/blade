package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class HttpAndTypesTest {

    public enum Priority { LOW, MEDIUM, HIGH }

    public record Address(String city, String zip) {}

    public record Even(int number) {
        public Even {
            if (number % 2 != 0) throw new Problem(number + " is odd");
        }
    }

    public record FullPayload(
            String text,
            int primitiveInt,
            Integer boxedInt,
            long primitiveLong,
            Long boxedLong,
            double primitiveDouble,
            Double boxedDouble,
            boolean primitiveBool,
            Boolean boxedBool,
            BigDecimal amount,
            Priority priority,
            LocalDate date,
            Instant timestamp,
            UUID id,
            Address address,
            List<String> tags,
            Optional<String> note
    ) {}

    public static class TypesApp {
        @Read(value = EVERYONE, about = "Read all scalar types")
        public FullPayload readScalars(
                String text,
                int primitiveInt,
                Integer boxedInt,
                long primitiveLong,
                Long boxedLong,
                double primitiveDouble,
                Double boxedDouble,
                boolean primitiveBool,
                Boolean boxedBool,
                BigDecimal amount,
                Priority priority,
                LocalDate date,
                Instant timestamp,
                UUID id,
                List<String> tags,
                Optional<String> note
        ) {
            return new FullPayload(
                    text, primitiveInt, boxedInt, primitiveLong, boxedLong,
                    primitiveDouble, boxedDouble, primitiveBool, boxedBool,
                    amount, priority, date, timestamp, id,
                    new Address("Oslo", "0150"), tags, note
            );
        }

        @Read(value = EVERYONE, about = "Read with optional scalar")
        public String readOptional(String word, Optional<Integer> limit, Optional<Priority> priority) {
            return word + "|" + limit.map(Object::toString).orElse("none")
                    + "|" + priority.map(Enum::name).orElse("none");
        }

        @Read(value = EVERYONE, about = "Take an id")
        public UUID echoId(UUID id) {
            return id;
        }

        @Write(value = EVERYONE, about = "Take a double")
        public double echoDouble(double number) {
            return number;
        }

        @Write(value = EVERYONE, about = "Take a record that checks itself")
        public Even echoEven(Even even) {
            return even;
        }

        @Read(value = EVERYONE, about = "Read list of ints")
        public List<Integer> readIntList(List<Integer> nums) {
            return nums;
        }

        @Write(value = EVERYONE, about = "Echo full payload")
        public FullPayload echoPayload(FullPayload payload, Optional<Address> fallback) {
            if (fallback.isPresent()) {
                return new FullPayload(
                        payload.text(), payload.primitiveInt(), payload.boxedInt(),
                        payload.primitiveLong(), payload.boxedLong(),
                        payload.primitiveDouble(), payload.boxedDouble(),
                        payload.primitiveBool(), payload.boxedBool(),
                        payload.amount(), payload.priority(), payload.date(),
                        payload.timestamp(), payload.id(), fallback.get(),
                        payload.tags(), payload.note()
                );
            }
            return payload;
        }

        @Write(value = EVERYONE, about = "{{nonce}} {{name}} {{data}}")
        public Address echoAddress(Address address) {
            return address;
        }

        @Write(value = EVERYONE, about = "Record side effect with void return")
        public void bumpCount(int delta) {
            Db.run("insert into effect values(?)", delta);
        }

        @Read(value = EVERYONE, about = "Get side effect count")
        public int count() {
            return Db.one(int.class, "select coalesce(sum(delta), 0) from effect");
        }

        @Read(value = EVERYONE, about = "Read that throws Problem")
        public String failReadProblem(String code) {
            throw new Problem("Cannot read code " + code);
        }

        @Write(value = EVERYONE, about = "Write that throws Problem")
        public String failWriteProblem(String reason) {
            throw new Problem("Rejected: " + reason);
        }

        @Read(value = EVERYONE, about = "Read that throws unexpected exception")
        public String crashRead() {
            throw new IllegalStateException("SECRET_DB_CREDENTIAL_READ_98765");
        }

        @Write(value = EVERYONE, about = "Write that throws unexpected exception")
        public String crashWrite() {
            throw new RuntimeException("SECRET_INTERNAL_TOKEN_WRITE_54321");
        }

        @Read(value = EVERYONE, about = "Description with quotes")
        public String xssDescAction() {
            return "safe";
        }
    }

    @Test
    void readActionSupportsAllScalarsListsOptionalsAndUrlEncoding() throws Exception {
        UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        String encodedText = URLEncoder.encode("hello & café + 100%=ok", StandardCharsets.UTF_8);
        String query = "/api/typesApp/readScalars"
                + "?text=" + encodedText
                + "&primitiveInt=-42"
                + "&boxedInt=7"
                + "&primitiveLong=9007199254740991"
                + "&boxedLong=-9007199254740991"
                + "&primitiveDouble=3.25"
                + "&boxedDouble=-0.5"
                + "&primitiveBool=true"
                + "&boxedBool=false"
                + "&amount=12345678901234567890.123456789"
                + "&priority=HIGH"
                + "&date=2026-07-28"
                + "&timestamp=2026-07-28T12:34:56Z"
                + "&id=" + uuid
                + "&tags=alpha&tags=beta"
                + "&note=present";

        try (var app = Server.make("create table effect(delta integer not null)").startAndDrop(new TypesApp())) {
            var res = TestSupport.get(app.port(), query);
            assertEquals(200, res.status, res.body());
            Map<String, Object> obj = res.jsonObject();
            assertEquals("hello & café + 100%=ok", obj.get("text"));
            assertEquals(-42, TestSupport.Json.asInt(obj.get("primitiveInt")));
            assertEquals(7, TestSupport.Json.asInt(obj.get("boxedInt")));
            assertEquals(9007199254740991L, TestSupport.Json.asLong(obj.get("primitiveLong")));
            assertEquals(-9007199254740991L, TestSupport.Json.asLong(obj.get("boxedLong")));
            assertEquals(3.25, TestSupport.Json.asDecimal(obj.get("primitiveDouble")).doubleValue(), 1e-9);
            assertEquals(-0.5, TestSupport.Json.asDecimal(obj.get("boxedDouble")).doubleValue(), 1e-9);
            assertEquals(true, TestSupport.Json.asBool(obj.get("primitiveBool")));
            assertEquals(false, TestSupport.Json.asBool(obj.get("boxedBool")));
            assertEquals("12345678901234567890.123456789", obj.get("amount"));
            assertEquals("HIGH", obj.get("priority"));
            assertEquals("2026-07-28", obj.get("date"));
            assertEquals(Instant.parse("2026-07-28T12:34:56Z"), Instant.parse(TestSupport.Json.asString(obj.get("timestamp"))));
            assertEquals(uuid.toString(), obj.get("id"));
            assertEquals(List.of("alpha", "beta"), TestSupport.Json.asArray(obj.get("tags")));
            assertEquals("present", obj.get("note"));

            // Optional params omitted vs present
            var optOmitted = TestSupport.get(app.port(), "/api/typesApp/readOptional?word=go");
            assertEquals(200, optOmitted.status, optOmitted.body());
            assertEquals("go|none|none", TestSupport.Json.asString(optOmitted.json()));

            var optPresent = TestSupport.get(app.port(), "/api/typesApp/readOptional?word=go&limit=5&priority=LOW");
            assertEquals(200, optPresent.status, optPresent.body());
            assertEquals("go|5|LOW", TestSupport.Json.asString(optPresent.json()));

            // Repeated int list
            assertEquals(List.of(), TestSupport.get(app.port(), "/api/typesApp/readIntList").jsonArray());
            var intList = TestSupport.get(app.port(), "/api/typesApp/readIntList?nums=10&nums=20&nums=30");
            assertEquals(200, intList.status, intList.body());
            List<Object> nums = intList.jsonArray();
            assertEquals(3, nums.size());
            assertEquals(10, TestSupport.Json.asInt(nums.get(0)));
            assertEquals(20, TestSupport.Json.asInt(nums.get(1)));
            assertEquals(30, TestSupport.Json.asInt(nums.get(2)));
        }
    }

    @Test
    void writeActionSupportsFullNestedTypesAndVoidReturn() throws Exception {
        UUID uuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        String body = """
                {
                  "payload": {
                    "text": "order",
                    "primitiveInt": 12,
                    "boxedInt": 34,
                    "primitiveLong": 9007199254740990,
                    "boxedLong": 123456789012345,
                    "primitiveDouble": 1.5,
                    "boxedDouble": 2.25,
                    "primitiveBool": false,
                    "boxedBool": true,
                    "amount": "98765432109876543210.000001",
                    "priority": "MEDIUM",
                    "date": "2026-07-28",
                    "timestamp": "2026-07-28T08:15:30Z",
                    "id": "%s",
                    "address": {"city": "Bergen", "zip": "5003"},
                    "tags": ["fast", "local"],
                    "note": "ok"
                  }
                }
                """.formatted(uuid);

        try (var app = Server.make("create table effect(delta integer not null)").startAndDrop(new TypesApp())) {
            var res = TestSupport.postJson(app.port(), "/api/typesApp/echoPayload", body);
            assertEquals(200, res.status, res.body());
            Map<String, Object> obj = res.jsonObject();
            assertEquals("order", obj.get("text"));
            assertEquals(9007199254740990L, TestSupport.Json.asLong(obj.get("primitiveLong")));
            assertEquals("98765432109876543210.000001", obj.get("amount"));
            assertEquals("MEDIUM", obj.get("priority"));
            assertEquals("Bergen", TestSupport.Json.asObject(obj.get("address")).get("city"));
            assertEquals(List.of("fast", "local"), TestSupport.Json.asArray(obj.get("tags")));

            // A void action answers 204
            var voidRes = TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "{\"delta\": 5}");
            assertEquals(204, voidRes.status, voidRes.body());
            var countRes = TestSupport.get(app.port(), "/api/typesApp/count");
            assertEquals(200, countRes.status);
            assertEquals(5, TestSupport.Json.asInt(countRes.json()));
        }
    }

    @Test
    void wrongHttpMethodReturns405AndUnknownActionReturns404() throws Exception {
        try (var app = Server.make("create table effect(delta integer not null)").startAndDrop(new TypesApp())) {
            assertEquals(405, TestSupport.postJson(app.port(), "/api/typesApp/count", "{}").status);
            assertEquals(405, TestSupport.get(app.port(), "/api/typesApp/bumpCount?delta=1").status);
            assertEquals(405, TestSupport.request(app.port(), "PUT", "/api/typesApp/count", Map.of(), null).status);
            assertEquals(405, TestSupport.request(app.port(), "DELETE", "/api/typesApp/bumpCount", Map.of(), null).status);

            assertEquals(404, TestSupport.get(app.port(), "/api/doesNotExist").status);
            assertEquals(404, TestSupport.postJson(app.port(), "/api/doesNotExist", "{}").status);
        }
    }

    @Test
    void missingBadAndUnknownArgumentsReturn400NamingTheArgument() throws Exception {
        try (var app = Server.make("create table effect(delta integer not null)").startAndDrop(new TypesApp())) {
            // Missing required query param
            TestSupport.assertErrorJson(
                    TestSupport.get(app.port(), "/api/typesApp/readOptional"),
                    400, "'word' is required");

            // Bad type for query param
            TestSupport.assertErrorJson(
                    TestSupport.get(app.port(), "/api/typesApp/readOptional?word=ok&limit=notANumber"),
                    400, "limit");

            // Bad enum for query param
            TestSupport.assertErrorJson(
                    TestSupport.get(app.port(), "/api/typesApp/readOptional?word=ok&priority=BOGUS"),
                    400, "priority");

            // A single value given twice
            TestSupport.assertErrorJson(
                    TestSupport.get(app.port(), "/api/typesApp/readOptional?word=a&word=b"),
                    400, "'word' is given more than once");

            // A UUID that the JDK would pad
            TestSupport.assertErrorJson(TestSupport.get(app.port(), "/api/typesApp/echoId?id=1-1-1-1-1"), 400, "'id'");

            // A number too large for a double
            TestSupport.assertErrorJson(
                    TestSupport.postJson(app.port(), "/api/typesApp/echoDouble", "{\"number\": 1e400}"), 400, "'number'");

            // Unknown query param
            TestSupport.assertErrorJson(
                    TestSupport.get(app.port(), "/api/typesApp/readOptional?word=ok&mysteryParam=1"),
                    400, "mysteryParam");

            // Missing required JSON arg
            TestSupport.assertErrorJson(
                    TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "{}"),
                    400, "delta");

            // Null for required non-Optional JSON arg
            TestSupport.assertErrorJson(
                    TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "{\"delta\": null}"),
                    400, "delta");

            // Wrong type for JSON arg
            TestSupport.assertErrorJson(
                    TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "{\"delta\": \"oops\"}"),
                    400, "delta");

            // Unknown JSON arg
            TestSupport.assertErrorJson(
                    TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "{\"delta\": 1, \"sneakyExtra\": true}"),
                    400, "sneakyExtra");

            // Non-object JSON body for @Write(EVERYONE)
            var arrayBody = TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "[1, 2, 3]");
            TestSupport.assertErrorJson(arrayBody, 400, "Send a JSON object");

            // Malformed JSON body
            var malformed = TestSupport.postJson(app.port(), "/api/typesApp/bumpCount", "{bad json");
            TestSupport.assertErrorJson(malformed, 400, "invalid json at character 2");

            // Unknown field inside a record
            TestSupport.assertErrorJson(
                    TestSupport.postJson(app.port(), "/api/typesApp/echoAddress",
                            "{\"address\":{\"city\":\"Bergen\",\"zip\":\"5003\",\"street\":\"x\"}}"),
                    400, "'address.street' is unknown", "city, zip");
        }
    }

    @Test
    void problemReturns400WithExactMessageAndOtherExceptionsReturn500WithoutLeakingDetails() throws Exception {
        try (var app = Server.make("create table effect(delta integer not null)").startAndDrop(new TypesApp())) {
            var readProb = TestSupport.get(app.port(), "/api/typesApp/failReadProblem?code=E42");
            assertEquals(400, readProb.status);
            assertEquals("Cannot read code E42", readProb.jsonObject().get("error"));

            var writeProb = TestSupport.postJson(app.port(), "/api/typesApp/failWriteProblem", "{\"reason\":\"duplicate\"}");
            assertEquals(400, writeProb.status);
            assertEquals("Rejected: duplicate", writeProb.jsonObject().get("error"));

            var fromRecord = TestSupport.postJson(app.port(), "/api/typesApp/echoEven", "{\"even\":{\"number\":3}}");
            assertEquals(400, fromRecord.status);
            assertEquals("3 is odd", fromRecord.jsonObject().get("error"));

            var readCrash = TestSupport.get(app.port(), "/api/typesApp/crashRead");
            assertEquals(500, readCrash.status);
            String readErr = TestSupport.Json.asString(readCrash.jsonObject().get("error"));
            assertFalse(readErr.isBlank());
            assertFalse(readErr.contains("SECRET_DB_CREDENTIAL_READ_98765"), "500 leaked exception message: " + readErr);
            assertFalse(readErr.contains("IllegalStateException"), "500 leaked exception class: " + readErr);
            assertFalse(readErr.contains("TypesApp"), "500 leaked stack frame: " + readErr);

            var writeCrash = TestSupport.postJson(app.port(), "/api/typesApp/crashWrite", "{}");
            assertEquals(500, writeCrash.status);
            String writeErr = TestSupport.Json.asString(writeCrash.jsonObject().get("error"));
            assertFalse(writeErr.isBlank());
            assertFalse(writeErr.contains("SECRET_INTERNAL_TOKEN_WRITE_54321"), "500 leaked exception message: " + writeErr);
            assertFalse(writeErr.contains("RuntimeException"), "500 leaked exception class: " + writeErr);
            assertFalse(writeErr.contains("TypesApp"), "500 leaked stack frame: " + writeErr);
        }
    }

    public record ForeignPayment(String paymentIntent, long amountTotal, Optional<String> customerEmail, ForeignMeta nestedInfo) {}
    public record ForeignMeta(String clientReferenceId, String paymentStatus) {}
    public record ExactSnake(String access_token) {}

    @Test
    void jsonReadMatchesSnakeCaseFieldsToJavaCamelCaseRecordComponents() {
        var json = """
                {
                  "payment_intent": "pi_3ABC",
                  "amount_total": 8000,
                  "customer_email": "ann@example.com",
                  "ignored_extra_field": true,
                  "nested_info": {
                    "client_reference_id": "42",
                    "payment_status": "paid"
                  }
                }
                """;
        var parsed = dev.bladejava.Json.read(json, ForeignPayment.class);
        assertEquals("pi_3ABC", parsed.paymentIntent());
        assertEquals(8000L, parsed.amountTotal());
        assertEquals(Optional.of("ann@example.com"), parsed.customerEmail());
        assertEquals("42", parsed.nestedInfo().clientReferenceId());
        assertEquals("paid", parsed.nestedInfo().paymentStatus());

        // Exact camelCase and exact snake_case record component names continue to work
        var exact = dev.bladejava.Json.read("{\"access_token\":\"tok_1\"}", ExactSnake.class);
        assertEquals("tok_1", exact.access_token());
    }
}
