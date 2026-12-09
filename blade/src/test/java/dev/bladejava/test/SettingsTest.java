package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Secret;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Settings;
import dev.bladejava.Write;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Step 3 tests for Settings, Secret, AES-256-GCM encryption, rotation, env locks, UNSET auto-resume, and two-server sync. */
class SettingsTest {

    enum Mode { FAST, SAFE }

    record Sms(Secret key, String sender) implements Settings {}

    record Shop(int freePhotos, long maxBytes, double ratio, BigDecimal fee, boolean open, Mode mode,
                Optional<String> banner, Optional<Secret> extraKey) implements Settings {
        Shop() {
            this(3, 1024L, 1.5, new BigDecimal("9.99"), true, Mode.SAFE, Optional.empty(), Optional.empty());
        }

        Shop {
            if (freePhotos < 0) throw new Problem("freePhotos must not be negative");
        }
    }

    record BadSetting(List<String> unsupported) implements Settings {}

    static class ClinitSettingsApp {
        static {
            if (Boolean.getBoolean("blade.never.true")) Settings.get(Shop.class);
        }

        @Read(EVERYONE)
        int ok() { return 1; }
    }

    static class SettingsApp {
        @Read(EVERYONE)
        String smsSummary() {
            var sms = Settings.get(Sms.class);
            return sms.sender() + ":" + sms.key().value();
        }

        @Read(EVERYONE)
        String shopSummary() {
            var s = Settings.get(Shop.class);
            return s.freePhotos() + ":" + s.open() + ":" + s.mode() + ":" + s.banner().orElse("-") + ":" + s.fee();
        }

        @Write(ADMIN)
        String jobWithSave(Job job) {
            return job.save(this::readSmsInSave);
        }

        @Write(ADMIN)
        String jobWithRetry(Job job) {
            return job.retry(this::readSmsInRetry);
        }

        @Write(ADMIN)
        String jobWithOnce(Job job) {
            return job.once(this::readSmsInOnce);
        }

        String readSmsInSave() {
            var sms = Settings.get(Sms.class);
            return "save:" + sms.sender() + ":" + sms.key().value();
        }

        String readSmsInRetry() {
            var sms = Settings.get(Sms.class);
            return "retry:" + sms.sender() + ":" + sms.key().value();
        }

        String readSmsInOnce() {
            var sms = Settings.get(Sms.class);
            return "once:" + sms.sender() + ":" + sms.key().value();
        }
    }

    private static String signUpAdminCookie(int port) throws Exception {
        var raw = TestSupport.rawExchange(port, """
                POST /api/blade/signup HTTP/1.1\r
                Host: 127.0.0.1:%d\r
                Content-Type: application/json\r
                Content-Length: 75\r
                Connection: close\r
                \r
                {"name":"Admin","email":"admin@test.example","password":"super-secret-pw1"}""".formatted(port));
        assertEquals(200, raw.status, raw.body());
        return raw.header("set-cookie").split(";", 2)[0];
    }

    private static TestSupport.RawResponse cookieGet(int port, String cookie, String path) throws Exception {
        return TestSupport.rawExchange(port, "GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
    }

    private static TestSupport.RawResponse cookiePostJson(int port, String cookie, String path, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        byte[] head = ("POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                + "\r\nCookie: " + cookie
                + "\r\nSec-Fetch-Site: same-origin"
                + "\r\nContent-Type: application/json"
                + "\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return TestSupport.rawExchange(port, all);
    }

    private static void until(BooleanSupplier condition) throws InterruptedException {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15); !condition.getAsBoolean(); Thread.sleep(20)) {
            assertTrue(System.nanoTime() < end, "Condition not met within 15 seconds");
        }
    }

    @Test
    void secretToStringIsAlwaysStarsAndEqualityWorks() {
        var s1 = new Secret("sk_live_top_secret");
        var s2 = new Secret("sk_live_top_secret");
        var s3 = new Secret("sk_live_other");
        assertEquals("***", s1.toString());
        assertEquals("***", String.valueOf(s1));
        assertEquals("sk_live_top_secret", s1.value());
        assertEquals(s1, s2);
        assertNotEquals(s1, s3);
    }

    @Test
    void startupRulesForbidSystemGetenvSecretFieldsSettingsInConstructorAndBadTypes() {
        // System.getenv in @Read, @Write, retry -> refused with Settings record suggestion
        var getenvRead = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Read(EVERYONE) String readEnv() { return System.getenv("STRIPE_KEY"); }
        }).close());
        assertTrue(getenvRead.getMessage().contains("implements Settings"), getenvRead.getMessage());
        assertTrue(getenvRead.getMessage().contains("Secret key"), getenvRead.getMessage());

        var getenvWrite = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Write(EVERYONE) String writeEnv() { return System.getenv("APP_HOST"); }
        }).close());
        assertTrue(getenvWrite.getMessage().contains("implements Settings"), getenvWrite.getMessage());

        // Secret as action parameter or return value -> refused
        var secretParam = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Write(EVERYONE) void take(Secret s) {}
        }).close());
        assertTrue(secretParam.getMessage().contains("Secret"), secretParam.getMessage());

        var secretReturn = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Read(EVERYONE) Secret give() { return new Secret("x"); }
        }).close());
        assertTrue(secretReturn.getMessage().contains("Secret"), secretReturn.getMessage());

        // Secret as step parameter or return value -> refused
        var secretStep = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Write(ADMIN) void job(Job job) { job.retry(this::step); }
            Secret step() { return new Secret("x"); }
        }).close());
        assertTrue(secretStep.getMessage().contains("Secret"), secretStep.getMessage());

        // Field holding Secret -> refused
        var secretField = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            final Secret cached = new Secret("x");
            @Read(EVERYONE) int ok() { return 1; }
        }).close());
        assertTrue(secretField.getMessage().contains("holds a Secret"), secretField.getMessage());

        // Field holding Settings record -> refused
        var settingsField = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            final Shop cached = new Shop();
            @Read(EVERYONE) int ok() { return 1; }
        }).close());
        assertTrue(settingsField.getMessage().contains("holds a Settings"), settingsField.getMessage());

        // Settings.get in constructor -> refused by bytecode analysis (non-constant branch so javac keeps the call)
        var inCtor = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            final boolean flag = Boolean.getBoolean("blade.never.true");
            {
                if (flag) Settings.get(Shop.class);
            }
            @Read(EVERYONE) int ok() { return 1; }
        }).close());
        assertTrue(inCtor.getMessage().contains("constructor or static initializer"), inCtor.getMessage());

        // Settings.get in static initializer -> refused by bytecode analysis
        var inClinit = assertThrows(IllegalStateException.class, () -> Server.start(new ClinitSettingsApp()).close());
        assertTrue(inClinit.getMessage().contains("constructor or static initializer"), inClinit.getMessage());

        // Settings.get in Job body -> refused
        var inJobBody = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Write(ADMIN) boolean job(Job job) { return Settings.get(Shop.class).open(); }
        }).close());
        assertTrue(inJobBody.getMessage().contains("job.save or job.retry"), inJobBody.getMessage());

        // Unsupported component type in Settings record -> refused
        var badComponent = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            @Read(EVERYONE) int readBad() { return Settings.get(BadSetting.class).unsupported().size(); }
        }).close());
        assertTrue(badComponent.getMessage().contains("does not support"), badComponent.getMessage());
    }

    @Test
    void encryptedStorageOptimisticLockingAuditAndDefaultsWork() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new SettingsApp())) {
            var cookie = signUpAdminCookie(blade.port());

            // Shop has defaults; Sms is missing -> 503
            assertEquals("\"3:true:SAFE:-:9.99\"", TestSupport.get(blade.port(), "/api/settingsApp/shopSummary").body());
            assertEquals(503, TestSupport.get(blade.port(), "/api/settingsApp/smsSummary").status);

            // Compact constructor validation Problem returned as 400
            var badShop = cookiePostJson(blade.port(), cookie, "/api/blade/settings/Shop",
                    "{\"version\":0,\"values\":{\"freePhotos\":-5}}");
            assertEquals(400, badShop.status, badShop.body());
            assertTrue(badShop.body().contains("negative"), badShop.body());

            // Save Sms with Secret
            var saved = cookiePostJson(blade.port(), cookie, "/api/blade/settings/Sms",
                    "{\"version\":0,\"values\":{\"key\":\"sk_ultra_secret_42\",\"sender\":\"BladeHQ\"}}");
            assertEquals(200, saved.status, saved.body());
            assertFalse(saved.body().contains("sk_ultra_secret_42"), "API response must never leak secret plaintext");
            assertEquals("\"BladeHQ:sk_ultra_secret_42\"", TestSupport.get(blade.port(), "/api/settingsApp/smsSummary").body());

            // Optimistic locking: stale version 0 -> 409 Conflict
            var stale = cookiePostJson(blade.port(), cookie, "/api/blade/settings/Sms",
                    "{\"version\":0,\"values\":{\"sender\":\"Other\"}}");
            assertEquals(409, stale.status, stale.body());

            // Empty secret field on version 1 keeps existing secret unchanged!
            var keepSecret = cookiePostJson(blade.port(), cookie, "/api/blade/settings/Sms",
                    "{\"version\":1,\"values\":{\"key\":\"\",\"sender\":\"BladeNew\"}}");
            assertEquals(200, keepSecret.status, keepSecret.body());
            assertEquals("\"BladeNew:sk_ultra_secret_42\"", TestSupport.get(blade.port(), "/api/settingsApp/smsSummary").body());

            // Verify DB stores AES-256-GCM ciphertext, NOT plaintext, and audit log has no secret plaintext
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement()) {
                var rs = st.executeQuery("select values::text from blade_settings where name = 'Sms'");
                assertTrue(rs.next());
                var rawValues = rs.getString(1);
                assertTrue(rawValues.contains("enc:v1:"), "Secret must be AES-256-GCM encrypted in Postgres: " + rawValues);
                assertFalse(rawValues.contains("sk_ultra_secret_42"), "Plaintext must never appear in blade_settings");

                var auditRs = st.executeQuery("select setting, field, actor, is_secret from blade_settings_audit order by id");
                int count = 0;
                while (auditRs.next()) count++;
                assertTrue(count >= 3, "Expected audit entries for key, sender, and sender update");
            }
            var auditRes = cookieGet(blade.port(), cookie, "/api/blade/settings/audit");
            assertEquals(200, auditRes.status);
            assertFalse(auditRes.body().contains("sk_ultra_secret_42"));
        } finally {
            db.drop();
        }
    }

    @Test
    void bladeSecretRotationWrongSecretAndOnlineMinLength() throws Exception {
        var oldKey = "old-blade-secret-must-be-at-least-32-characters-1111";
        var newKey = "new-blade-secret-must-be-at-least-32-characters-2222";
        var wrongKey = "wrong-blade-secret-must-be-at-least-32-characters-33";

        // Online mode refuses missing or < 32 char BLADE_SECRET
        var missingOnline = assertThrows(IllegalStateException.class, () ->
                Server.make().onlineWithRawSecret(null).startAndDrop(new SettingsApp()).close());
        assertTrue(missingOnline.getMessage().contains("32"), missingOnline.getMessage());

        var shortOnline = assertThrows(IllegalStateException.class, () ->
                Server.make().onlineWithRawSecret("too-short-secret").startAndDrop(new SettingsApp()).close());
        assertTrue(shortOnline.getMessage().contains("32"), shortOnline.getMessage());

        // Local mode auto-generates data/blade.secret and persists it
        Path tmpData = Files.createTempDirectory("blade-local-secret-");
        try {
            Server.ensureLocalSecret(tmpData);
            Path secretFile = tmpData.resolve("blade.secret");
            assertTrue(Files.isRegularFile(secretFile), "Local mode must create data/blade.secret");
            String firstGen = Files.readString(secretFile, StandardCharsets.UTF_8).strip();
            assertTrue(firstGen.length() >= 32, "Generated local secret must be >= 32 chars");
            Server.ensureLocalSecret(tmpData);
            assertEquals(firstGen, Files.readString(secretFile, StandardCharsets.UTF_8).strip(), "Existing local secret must be reused");

            var localDb = Server.make();
            try (var first = localDb.secret(oldKey).withoutAutoAdmin().run(new SettingsApp())) {
                var cookie = signUpAdminCookie(first.port());
                assertEquals(200, cookiePostJson(first.port(), cookie, "/api/blade/settings/Sms",
                        "{\"version\":0,\"values\":{\"key\":\"rotated_secret_val\",\"sender\":\"Rot\"}}").status);
                assertEquals("\"Rot:rotated_secret_val\"", TestSupport.get(first.port(), "/api/settingsApp/smsSummary").body());
            }

            // Restart with BLADE_SECRET=new,old -> automatically re-encrypts with newKey
            try (var rotating = Server.on(localDb.url()).secret(newKey + "," + oldKey).withoutAutoAdmin().run(new SettingsApp())) {
                assertEquals("\"Rot:rotated_secret_val\"", TestSupport.get(rotating.port(), "/api/settingsApp/smsSummary").body());
            }

            // Restart with ONLY newKey -> oldKey is gone and secret still reads cleanly!
            try (var afterRotation = Server.on(localDb.url()).secret(newKey).withoutAutoAdmin().run(new SettingsApp())) {
                assertEquals("\"Rot:rotated_secret_val\"", TestSupport.get(afterRotation.port(), "/api/settingsApp/smsSummary").body());
            }

            // Restart with WRONG key -> 503 on read AND /api/blade/settings reports unreadable (NEVER empty!)
            try (var wrong = Server.on(localDb.url()).secret(wrongKey).withoutAutoAdmin().run(new SettingsApp())) {
                var readRes = TestSupport.get(wrong.port(), "/api/settingsApp/smsSummary");
                assertEquals(503, readRes.status, readRes.body());
                assertTrue(readRes.body().contains("BLADE_SECRET"), readRes.body());

                // Login as admin and inspect /api/blade/settings
                var login = TestSupport.rawExchange(wrong.port(), """
                        POST /api/blade/login HTTP/1.1\r
                        Host: 127.0.0.1:%d\r
                        Content-Type: application/json\r
                        Content-Length: 60\r
                        Connection: close\r
                        \r
                        {"email":"admin@test.example","password":"super-secret-pw1"}""".formatted(wrong.port()));
                assertEquals(200, login.status, login.body());
                var cookie = login.header("set-cookie").split(";", 2)[0];
                var settingsRes = cookieGet(wrong.port(), cookie, "/api/blade/settings");
                assertEquals(200, settingsRes.status, settingsRes.body());
                assertTrue(settingsRes.body().contains("\"unreadable\":true"), "Wrong BLADE_SECRET must mark setting unreadable, not empty: " + settingsRes.body());
                assertTrue(settingsRes.body().contains("\"hasValue\":true"), "Unreadable secret must not look empty: " + settingsRes.body());
            } finally {
                localDb.drop();
            }
        } finally {
            Files.deleteIfExists(tmpData.resolve("blade.secret"));
            Files.deleteIfExists(tmpData);
        }
    }

    @Test
    void envVarLocksFieldAndTestModeIgnoresProcessEnv() throws Exception {
        // Test mode with provided Settings record works without DB row
        try (var blade = Server.start(new SettingsApp(), new Sms(new Secret("provided_key"), "Provided"))) {
            assertEquals("\"Provided:provided_key\"", TestSupport.get(blade.port(), "/api/settingsApp/smsSummary").body());
        }

        // Env override locks SMS_KEY and rejects modification
        var db = Server.make().withoutAutoAdmin().env(Map.of("SMS_KEY", "env_locked_secret", "SMS_SENDER", "EnvSender"));
        try (var blade = db.run(new SettingsApp())) {
            var cookie = signUpAdminCookie(blade.port());
            assertEquals("\"EnvSender:env_locked_secret\"", TestSupport.get(blade.port(), "/api/settingsApp/smsSummary").body());

            var desc = cookieGet(blade.port(), cookie, "/api/blade/settings");
            assertEquals(200, desc.status);
            assertTrue(desc.body().contains("\"lockedByEnv\":true"), desc.body());
            assertTrue(desc.body().contains("\"envName\":\"SMS_KEY\""), desc.body());

            // Attempt to overwrite env-locked secret -> 400
            var attempt = cookiePostJson(blade.port(), cookie, "/api/blade/settings/Sms",
                    "{\"version\":0,\"values\":{\"key\":\"trying_to_override\"}}");
            assertEquals(400, attempt.status, attempt.body());
            assertTrue(attempt.body().contains("fixed by the environment"), attempt.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void missingSettingPutsSaveAndRetryJobsIntoUnsetAndAutoResumesWhenFilledWhileOnceIsStuck() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new SettingsApp())) {
            var cookie = signUpAdminCookie(blade.port());

            var saveJob = cookiePostJson(blade.port(), cookie, "/api/settingsApp/jobWithSave", "{}");
            // Add Idempotency-Key via raw request
            var saveRes = postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithSave", "k-save");
            assertEquals(202, saveRes.status, saveRes.body());
            assertTrue(saveRes.body().contains("\"state\":\"unset\""), "save must enter unset: " + saveRes.body());

            var retryRes = postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithRetry", "k-retry");
            assertEquals(202, retryRes.status, retryRes.body());
            assertTrue(retryRes.body().contains("\"state\":\"unset\""), "retry must enter unset: " + retryRes.body());

            var onceRes = postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithOnce", "k-once");
            assertEquals(202, onceRes.status, onceRes.body());
            assertTrue(onceRes.body().contains("\"state\":\"stuck\""), "once must enter stuck: " + onceRes.body());

            // Now admin fills in Sms setting -> save & retry jobs automatically resume and complete!
            assertEquals(200, cookiePostJson(blade.port(), cookie, "/api/blade/settings/Sms",
                    "{\"version\":0,\"values\":{\"key\":\"auto_resume_key\",\"sender\":\"Auto\"}}").status);

            until(() -> {
                try {
                    return postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithSave", "k-save").status == 200
                            && postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithRetry", "k-retry").status == 200;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            assertEquals("\"save:Auto:auto_resume_key\"", postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithSave", "k-save").body());
            assertEquals("\"retry:Auto:auto_resume_key\"", postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithRetry", "k-retry").body());
            // once job remains stuck until an admin explicitly settles it
            assertTrue(postJobWithCookie(blade.port(), cookie, "/api/settingsApp/jobWithOnce", "k-once").body().contains("\"state\":\"stuck\""));
        } finally {
            db.drop();
        }
    }

    @Test
    void twoServersSharePostgresAndSettingChangeTakesEffectOnNextCall() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var serverA = db.run(new SettingsApp());
             var serverB = Server.on(db.url()).withoutAutoAdmin().run(new SettingsApp())) {
            var cookieA = signUpAdminCookie(serverA.port());

            // Initially missing on both servers -> 503 on both
            assertEquals(503, TestSupport.get(serverA.port(), "/api/settingsApp/smsSummary").status);
            assertEquals(503, TestSupport.get(serverB.port(), "/api/settingsApp/smsSummary").status);

            // Admin configures Sms on Server A -> Server B sees it on the VERY NEXT call!
            assertEquals(200, cookiePostJson(serverA.port(), cookieA, "/api/blade/settings/Sms",
                    "{\"version\":0,\"values\":{\"key\":\"sync_secret_v1\",\"sender\":\"NodeA\"}}").status);
            assertEquals("\"NodeA:sync_secret_v1\"", TestSupport.get(serverB.port(), "/api/settingsApp/smsSummary").body());

            // Admin updates both Sms and Shop on Server A -> Server B sees BOTH immediately without restart!
            assertEquals(200, cookiePostJson(serverA.port(), cookieA, "/api/blade/settings/Sms",
                    "{\"version\":1,\"values\":{\"key\":\"sync_secret_v2\",\"sender\":\"NodeA2\"}}").status);
            assertEquals("\"NodeA2:sync_secret_v2\"", TestSupport.get(serverB.port(), "/api/settingsApp/smsSummary").body());

            assertEquals(200, cookiePostJson(serverA.port(), cookieA, "/api/blade/settings/Shop",
                    "{\"version\":0,\"values\":{\"freePhotos\":7,\"open\":false,\"mode\":\"FAST\",\"banner\":\"Sale\"}}").status);
            assertEquals("\"7:false:FAST:Sale:9.99\"", TestSupport.get(serverB.port(), "/api/settingsApp/shopSummary").body());
        } finally {
            db.drop();
        }
    }

    private static TestSupport.RawResponse postJobWithCookie(int port, String cookie, String path, String key) throws Exception {
        return TestSupport.rawExchange(port, "POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                + "\r\nCookie: " + cookie
                + "\r\nSec-Fetch-Site: same-origin"
                + "\r\nIdempotency-Key: " + key
                + "\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}");
    }
}
