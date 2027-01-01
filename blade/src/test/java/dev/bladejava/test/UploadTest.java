package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.run.FilesStore;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static dev.bladejava.Who.GUEST;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UploadTest {

    public record StoredDoc(long id, String title, Upload file) {}

    public static class FilesApp {
        @Write(ANY_USER)
        public StoredDoc echoDoc(StoredDoc doc) {
            return doc;
        }

        @Write
        public StoredDoc saveDoc(User me, String title, Upload file) {
            long id = Db.one(Long.class, "insert into doc(owner, title, file) values(?, ?, ?) returning id",
                    me.id(), title, file);
            return new StoredDoc(id, title, file);
        }

        @Read
        public List<StoredDoc> myDocs(User me) {
            return Db.list(StoredDoc.class, "select id, title, file from doc where owner = ? order by id", me.id());
        }

        @Read(value = EVERYONE, path = "/raw/{id}")
        public Upload rawDoc(long id) {
            return Db.one(Upload.class, "select file from doc where id = ?", id);
        }

        @Write(value = GUEST)
        public String guestPing(User me) {
            return "guest:" + me.id();
        }

        @Write
        public void deleteDoc(User me, long id, boolean failAfterDelete) {
            var file = Db.one(Upload.class, "delete from doc where id = ? and owner = ? returning file", id, me.id());
            file.delete();
            if (failAfterDelete) throw new Problem("Rollback after delete");
        }

        @Read
        public String badReadDelete(User me, long id) {
            var file = Db.one(Upload.class, "select file from doc where id = ? and owner = ?", id, me.id());
            file.delete();
            return "bad";
        }
    }

    public static class DeleteInJobBodyApp {
        @Write(ANY_USER)
        public void bad(dev.bladejava.Job job, Upload file) {
            file.delete();
        }
    }

    public static class GuestUploadApp {
        @Write(value = GUEST)
        public StoredDoc guestSaveDoc(User me, String title, Upload file) {
            long id = Db.one(Long.class, "insert into doc(owner, title, file) values(?, ?, ?) returning id",
                    me.id(), title, file);
            return new StoredDoc(id, title, file);
        }
    }

    private static final String SCHEMA = """
            create table doc(
                id bigint generated always as identity primary key,
                owner bigint not null references blade_user on delete cascade,
                title text not null,
                file uuid not null
            );""";

    @Test
    void userUploadsAFilePassesItToAnActionAndDownloadsViaSignedLink() throws Exception {
        var db = Server.make(SCHEMA);
        try (var blade = db.run(new FilesApp())) {
            var ann = blade.signIn("Ann");
            byte[] png = new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3, 4};

            var uploaded = upload(blade.port(), ann, "avatar photo.png", "image/png", png);
            assertEquals(200, uploaded.status, uploaded.body());
            String fileId = TestSupport.Json.asString(uploaded.jsonObject().get("id"));
            assertNotNull(UUID.fromString(fileId));

            var saved = TestSupport.request(blade.port(), "POST", "/api/filesApp/saveDoc",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                    ("{\"title\":\"Avatar\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
            assertEquals(200, saved.status, saved.body());
            var savedFile = TestSupport.Json.asObject(saved.jsonObject().get("file"));
            assertEquals(fileId, savedFile.get("id"));
            assertEquals("avatar photo.png", savedFile.get("name"));
            assertEquals("image/png", savedFile.get("type"));
            assertEquals(png.length, TestSupport.Json.asInt(savedFile.get("size")));
            String url = TestSupport.Json.asString(savedFile.get("url"));
            assertTrue(url.startsWith("/api/blade/files/" + fileId + "?exp="), url);
            assertTrue(url.contains("&sig="), url);

            // Download signed link without any auth header -> 200 inline PNG with nosniff + sandbox
            var downloaded = anonGet(blade.port(), url);
            assertEquals(200, downloaded.status, downloaded.body());
            assertArrayEquals(png, downloaded.bodyBytes);
            assertEquals("image/png", downloaded.header("content-type"));
            assertEquals("inline; filename=\"avatar photo.png\"", downloaded.header("content-disposition"));
            assertEquals("nosniff", downloaded.header("x-content-type-options"));
            assertEquals("sandbox", downloaded.header("content-security-policy"));

            // Reading back via Postgres uuid column returns Upload with signed URL
            var list = TestSupport.request(blade.port(), "GET", "/api/filesApp/myDocs",
                    Map.of("Authorization", "Bearer " + ann), null);
            assertEquals(200, list.status, list.body());
            var firstDoc = TestSupport.Json.asObject(list.jsonArray().getFirst());
            var listFile = TestSupport.Json.asObject(firstDoc.get("file"));
            assertEquals("avatar photo.png", listFile.get("name"));
            assertTrue(TestSupport.Json.asString(listFile.get("url")).startsWith("/api/blade/files/" + fileId + "?exp="));

            // Java Caller API works directly with Upload.of(...)
            var viaCaller = blade.as(ann).call(FilesApp::saveDoc, "FromJava", Upload.of("hello.txt", "text/plain", "hi".getBytes(StandardCharsets.UTF_8)));
            assertEquals("hello.txt", viaCaller.file().name());
            assertEquals("hi", new String(viaCaller.file().bytes(), StandardCharsets.UTF_8));
        } finally {
            db.drop();
        }
    }

    @Test
    void anotherUserCannotPassSomeoneElsesUploadedFileId() throws Exception {
        var db = Server.make(SCHEMA);
        try (var blade = db.run(new FilesApp())) {
            var ann = blade.signIn("Ann");
            var bob = blade.signIn("Bob");

            var uploaded = upload(blade.port(), ann, "secret.txt", "text/plain", "ann-only".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, uploaded.status);
            String fileId = TestSupport.Json.asString(uploaded.jsonObject().get("id"));

            var stolen = TestSupport.request(blade.port(), "POST", "/api/filesApp/saveDoc",
                    Map.of("Authorization", "Bearer " + bob, "Content-Type", "application/json"),
                    ("{\"title\":\"Stolen\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
            assertEquals(403, stolen.status, stolen.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void htmlFilesForceAttachmentAndTamperedOrExpiredSignedLinksAreRefused() throws Exception {
        var db = Server.make(SCHEMA);
        try (var blade = db.run(new FilesApp())) {
            var ann = blade.signIn("Ann");
            byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

            var uploaded = upload(blade.port(), ann, "evil.html", "text/html", html);
            assertEquals(200, uploaded.status);
            String fileId = TestSupport.Json.asString(uploaded.jsonObject().get("id"));

            var saved = TestSupport.request(blade.port(), "POST", "/api/filesApp/saveDoc",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                    ("{\"title\":\"Page\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
            assertEquals(200, saved.status);
            String url = TestSupport.Json.asString(TestSupport.Json.asObject(saved.jsonObject().get("file")).get("url"));

            // Non-allowlisted MIME type forces attachment + nosniff + sandbox
            var dl = anonGet(blade.port(), url);
            assertEquals(200, dl.status);
            assertEquals("attachment; filename=\"evil.html\"", dl.header("content-disposition"));
            assertEquals("nosniff", dl.header("x-content-type-options"));
            assertEquals("sandbox", dl.header("content-security-policy"));

            // Tampered signature -> 403
            var suffix = url.endsWith("00") ? "ff" : "00";
            var tampered = anonGet(blade.port(), url.substring(0, url.length() - 2) + suffix);
            assertEquals(403, tampered.status, tampered.body());

            // Custom path returns raw Upload directly with same security headers
            var raw = anonGet(blade.port(), "/raw/1");
            assertEquals(200, raw.status, raw.body());
            assertArrayEquals(html, raw.bodyBytes);
            assertEquals("attachment; filename=\"evil.html\"", raw.header("content-disposition"));
            assertEquals("nosniff", raw.header("x-content-type-options"));
            assertEquals("sandbox", raw.header("content-security-policy"));

            // After advancing the clock > 1 hour, the signed URL expires -> 403
            blade.advance(Duration.ofMinutes(61));
            var expired = anonGet(blade.port(), url);
            assertEquals(403, expired.status, expired.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void fileUploadEnforcesPerFileUserUnverifiedGuestAndTotalQuotas() throws Exception {
        var db = Server.make(SCHEMA).env(Map.of("BLADE_FILES_GB", "2")).withoutAutoAdmin();
        try (var blade = db.run(new FilesApp())) {
            // 1. Admin signs up via real signup (first user -> admin); second user is unverified non-admin (50 MB cap)
            var adminRes = TestSupport.rawExchange(blade.port(), """
                    POST /api/blade/signup HTTP/1.1\r
                    Host: 127.0.0.1:%d\r
                    Content-Type: application/json\r
                    Content-Length: 75\r
                    Connection: close\r
                    \r
                    {"name":"Admin","email":"admin@test.example","password":"super-secret-pw1"}""".formatted(blade.port()));
            assertEquals(200, adminRes.status);

            var unverifiedRes = TestSupport.rawExchange(blade.port(), """
                    POST /api/blade/signup HTTP/1.1\r
                    Host: 127.0.0.1:%d\r
                    Content-Type: application/json\r
                    Content-Length: 75\r
                    Connection: close\r
                    \r
                    {"name":"Unver","email":"unver@test.example","password":"super-secret-pw1"}""".formatted(blade.port()));
            assertEquals(200, unverifiedRes.status);
            String unverToken = TestSupport.Json.asString(unverifiedRes.jsonObject().get("token"));
            long unverId = TestSupport.Json.asLong(unverifiedRes.jsonObject().get("id"));

            // Verified user via signIn (1 GB cap)
            String verifiedToken = blade.signIn("Verified");

            // Guest cookie via GUEST action (all guests share 1 GB cap)
            var guestRes = TestSupport.rawExchange(blade.port(), """
                    POST /api/filesApp/guestPing HTTP/1.1\r
                    Host: 127.0.0.1:%d\r
                    Content-Type: application/json\r
                    Content-Length: 2\r
                    Connection: close\r
                    \r
                    {}""".formatted(blade.port()));
            assertEquals(200, guestRes.status);
            String guestCookie = guestRes.header("set-cookie").split(";", 2)[0];

            // Seed metadata sizes directly in blade_file so we test exact 50 MB / 1 GB / 2 GB quota queries fast
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement()) {
                // Unverified user already at 50 MB
                st.execute("insert into blade_file(id, owner, name, content_type, size, data) values(gen_random_uuid(), "
                        + unverId + ", 'big.bin', 'application/octet-stream', " + (50L * 1024 * 1024) + ", '\\x00')");
                // Verified user already at 1 GB
                st.execute("insert into blade_file(id, owner, name, content_type, size, data) "
                        + "select gen_random_uuid(), id, 'v.bin', 'application/octet-stream', " + (1024L * 1024 * 1024) + ", '\\x00' "
                        + "from blade_user where name = 'Verified'");
                // Guest already at 1 GB
                st.execute("insert into blade_file(id, owner, name, content_type, size, data) "
                        + "select gen_random_uuid(), id, 'g.bin', 'application/octet-stream', " + (1024L * 1024 * 1024) + ", '\\x00' "
                        + "from blade_user where guest limit 1");
            }

            // Unverified user exceeds 50 MB -> 413
            var unverBlocked = upload(blade.port(), unverToken, "more.bin", "application/octet-stream", new byte[10]);
            assertEquals(413, unverBlocked.status, unverBlocked.body());

            // Verified user exceeds 1 GB -> 413
            var verBlocked = upload(blade.port(), verifiedToken, "more.bin", "application/octet-stream", new byte[10]);
            assertEquals(413, verBlocked.status, verBlocked.body());

            // Guest exceeds shared 1 GB guest quota -> 413
            var guestBlocked = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/files HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + guestCookie
                            + "\r\nSec-Fetch-Site: same-origin"
                            + "\r\nContent-Type: application/octet-stream\r\nX-Filename: g2.bin\r\nContent-Length: 4\r\nConnection: close\r\n\r\nabcd");
            assertEquals(413, guestBlocked.status, guestBlocked.body());

            // Even admin exceeds total BLADE_FILES_GB (2 GB, currently 2 GB + 50 MB) -> 413
            String adminToken = TestSupport.Json.asString(adminRes.jsonObject().get("token"));
            var totalBlocked = upload(blade.port(), adminToken, "over.bin", "application/octet-stream", new byte[10]);
            assertEquals(413, totalBlocked.status, totalBlocked.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void openApiDistinguishesUploadIdsFromMetadataInRecords() throws Exception {
        try (var blade = Server.make(SCHEMA).startAndDrop(new FilesApp())) {
            var spec = TestSupport.get(blade.port(), "/openapi.json").jsonObject();
            var post = objectAt(spec, "paths", "/api/filesApp/echoDoc", "post");
            var input = objectAt(post, "requestBody", "content", "application/json", "schema", "properties", "doc");
            var output = objectAt(post, "responses", "200", "content", "application/json", "schema");
            assertEquals("#/components/schemas/StoredDocInput", input.get("$ref"));
            assertEquals("#/components/schemas/StoredDoc", output.get("$ref"));
            var schemas = objectAt(spec, "components", "schemas");
            assertEquals(Map.of("type", "string", "format", "uuid"), objectAt(schemas, "StoredDocInput", "properties", "file"));
            assertEquals(Map.of("$ref", "#/components/schemas/BladeUpload"), objectAt(schemas, "StoredDoc", "properties", "file"));
        }
    }

    private static Map<String, Object> objectAt(Map<String, Object> object, String... keys) {
        for (var key : keys) object = TestSupport.Json.asObject(object.get(key));
        return object;
    }

    @Test
    void clientCodeAndOpenApiMapUploadCorrectly(@TempDir java.nio.file.Path dir) throws Exception {
        var tsFile = dir.resolve("blade.ts");
        Server.client(tsFile, new FilesApp());
        var ts = Files.readString(tsFile);
        assertTrue(ts.contains("export type Upload = { readonly id: string; readonly name: string; readonly type: string; readonly size: number; readonly url: string };"), ts);
        assertTrue(ts.contains("export type FilesAppSaveDocInput = { readonly title: string; readonly file: File | string };"), ts);
        assertTrue(ts.contains("export type StoredDoc = { readonly id: number; readonly title: string; readonly file: Upload };"), ts);

        var db = Server.make(SCHEMA);
        try (var blade = db.run(new FilesApp())) {
            var spec = TestSupport.get(blade.port(), "/openapi.json");
            assertEquals(200, spec.status);
            assertTrue(spec.body().contains("\"BladeUpload\""), spec.body());
            assertTrue(spec.body().contains("\"$ref\":\"#/components/schemas/BladeUpload\""), spec.body());
            assertTrue(spec.body().contains("\"format\":\"uuid\""), spec.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void firstTimeVisitorCanUploadWhenAppHasGuestUploadActionAndIsRefusedOtherwise() throws Exception {
        // 1. App WITHOUT any GUEST upload action -> unauthenticated POST /api/blade/files still returns 401
        var dbStrict = Server.make(SCHEMA);
        try (var blade = dbStrict.run(new FilesApp())) {
            var res = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/files HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: image/png\r\nX-Filename: photo.png\r\nContent-Length: 4\r\nConnection: close\r\n\r\nDATA");
            assertEquals(401, res.status, res.body());
        } finally {
            dbStrict.drop();
        }

        // 2. App WITH a GUEST action taking Upload -> first-time visitor gets guest cookie and upload succeeds!
        var dbGuest = Server.make(SCHEMA);
        try (var blade = dbGuest.run(new GuestUploadApp())) {
            var uploaded = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/files HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: image/png\r\nX-Filename: first.png\r\nContent-Length: 4\r\nConnection: close\r\n\r\nDATA");
            assertEquals(200, uploaded.status, uploaded.body());
            var setCookie = uploaded.header("set-cookie");
            assertNotNull(setCookie, "Guest upload must issue a guest session cookie");
            String guestCookie = setCookie.split(";", 2)[0];
            String fileId = TestSupport.Json.asString(uploaded.jsonObject().get("id"));

            // Passing the uploaded file ID to the GUEST action with that guest cookie succeeds
            String body = "{\"title\":\"First\",\"file\":\"" + fileId + "\"}";
            var saved = TestSupport.rawExchange(blade.port(),
                    "POST /api/guestUploadApp/guestSaveDoc HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + guestCookie + "\r\nSec-Fetch-Site: same-origin"
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length()
                            + "\r\nConnection: close\r\n\r\n" + body);
            assertEquals(200, saved.status, saved.body());
            assertEquals("first.png", TestSupport.Json.asObject(saved.jsonObject().get("file")).get("name"));
        } finally {
            dbGuest.drop();
        }
    }

    @Test
    void appCanDeleteStoredFileInWriteTransactionToFreeQuotaAndPreventDownload() throws Exception {
        // Calling Upload.delete() directly in a job body stops startup
        var startupErr = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> Server.start(new DeleteInJobBodyApp()));
        assertTrue(startupErr.getMessage().contains("job.save"), startupErr.getMessage());

        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new FilesApp())) {
            // Sign up admin + unverified user (50 MB quota)
            var adminBody = "{\"name\":\"Admin\",\"email\":\"a@del.test\",\"password\":\"admin-del-pass-123\"}";
            assertEquals(200, TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/signup HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + adminBody.length()
                            + "\r\nConnection: close\r\n\r\n" + adminBody).status);
            var userBody = "{\"name\":\"Bob\",\"email\":\"bob@del.test\",\"password\":\"bob-del-pass-1234\"}";
            var userRes = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/signup HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + userBody.length()
                            + "\r\nConnection: close\r\n\r\n" + userBody);
            assertEquals(200, userRes.status, userRes.body());
            String bob = TestSupport.Json.asString(userRes.jsonObject().get("token"));

            var uploaded = upload(blade.port(), bob, "temp.txt", "text/plain", "hello-delete".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, uploaded.status, uploaded.body());
            String fileId = TestSupport.Json.asString(uploaded.jsonObject().get("id"));

            var saved = TestSupport.request(blade.port(), "POST", "/api/filesApp/saveDoc",
                    Map.of("Authorization", "Bearer " + bob, "Content-Type", "application/json"),
                    ("{\"title\":\"Temp\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
            assertEquals(200, saved.status, saved.body());
            long docId = TestSupport.Json.asLong(saved.jsonObject().get("id"));
            String url = TestSupport.Json.asString(TestSupport.Json.asObject(saved.jsonObject().get("file")).get("url"));

            // Inflate this file's recorded size to 50 MB so Bob is at his unverified quota cap
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement()) {
                st.execute("update blade_file set size = " + (50L * 1024 * 1024) + " where id = '" + fileId + "'::uuid");
            }
            assertEquals(413, upload(blade.port(), bob, "blocked.txt", "text/plain", new byte[10]).status);

            // Calling Upload.delete() inside a @Read is refused (500 IllegalStateException)
            var badRead = TestSupport.request(blade.port(), "GET", "/api/filesApp/badReadDelete?id=" + docId,
                    Map.of("Authorization", "Bearer " + bob), null);
            assertEquals(500, badRead.status, badRead.body());

            // Transaction rollback after file.delete() preserves the file in blade_file
            var rolledBack = TestSupport.request(blade.port(), "POST", "/api/filesApp/deleteDoc",
                    Map.of("Authorization", "Bearer " + bob, "Content-Type", "application/json"),
                    ("{\"id\":" + docId + ",\"failAfterDelete\":true}").getBytes(StandardCharsets.UTF_8));
            assertEquals(400, rolledBack.status, rolledBack.body());
            assertEquals(200, anonGet(blade.port(), url).status, "File must still exist after transaction rollback");

            // Committing deleteDoc removes doc AND blade_file, invalidating download and freeing quota!
            var deleted = TestSupport.request(blade.port(), "POST", "/api/filesApp/deleteDoc",
                    Map.of("Authorization", "Bearer " + bob, "Content-Type", "application/json"),
                    ("{\"id\":" + docId + ",\"failAfterDelete\":false}").getBytes(StandardCharsets.UTF_8));
            assertEquals(204, deleted.status, deleted.body());
            assertEquals(404, anonGet(blade.port(), url).status, "Deleted file download must return 404");

            // Quota is freed so Bob can upload again
            var afterFree = upload(blade.port(), bob, "fresh.txt", "text/plain", "fresh".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, afterFree.status, afterFree.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void anUploadThatCannotFitIsRefusedFromItsContentLengthBeforeItsBodyIsRead() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new FilesApp())) {
            blade.signIn("Admin"); // the first is an admin, who has no limit of their own
            var ann = blade.signIn("Ann");
            db.sql("insert into blade_file(id, owner, name, content_type, size) select gen_random_uuid(), id, 'big.bin', "
                    + "'application/octet-stream', " + (1024L * 1024 * 1024 - 100) + " from blade_user where name = 'Ann'");
            // The answer comes from the header, long before the 25 MB of the body are sent.
            assertRefusedEarly(blade.port(), ann, FilesStore.MAX_FILE_BYTES + 1L); // larger than 25 MB
            assertRefusedEarly(blade.port(), ann, FilesStore.MAX_FILE_BYTES); // more than the 100 bytes left of 1 GB
            assertEquals(200, upload(blade.port(), ann, "fits.bin", "application/octet-stream", new byte[100]).status);
        } finally {
            db.drop();
        }
    }

    @Test
    void tooManyUploadsAtOnceAreAnswered503AndTheOthersFinish() throws Exception {
        var db = Server.make(SCHEMA);
        try (var blade = db.run(new FilesApp())) {
            var ann = blade.signIn("Ann");
            var held = new java.util.ArrayList<java.net.Socket>();
            for (int i = 0; i < FilesStore.UPLOADS_AT_ONCE; i++) { // each waits for the rest of its body, holding its turn
                var socket = new java.net.Socket("127.0.0.1", blade.port());
                socket.setSoTimeout(10_000);
                socket.getOutputStream().write(("POST /api/blade/files HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                        + "\r\nAuthorization: Bearer " + ann + "\r\nContent-Type: application/octet-stream\r\nX-Filename: held.bin"
                        + "\r\nContent-Length: 10\r\nConnection: close\r\n\r\nhalf").getBytes(StandardCharsets.UTF_8));
                socket.getOutputStream().flush();
                held.add(socket);
            }
            Thread.sleep(1000);
            var refused = upload(blade.port(), ann, "one-more.bin", "application/octet-stream", new byte[10]);
            assertEquals(503, refused.status, refused.body());
            for (var socket : held) {
                socket.getOutputStream().write("-done!".getBytes(StandardCharsets.UTF_8));
                socket.getOutputStream().flush();
                var answer = TestSupport.readHttpResponse(new java.io.BufferedInputStream(socket.getInputStream()));
                assertEquals(200, answer.status, answer.body());
                socket.close();
            }
            assertEquals(200, upload(blade.port(), ann, "one-more.bin", "application/octet-stream", new byte[10]).status);
        } finally {
            db.drop();
        }
    }

    @Test
    void theCountOfEachOwnerFollowsEveryUploadAndDeleteAndIsMadeForAnOlderDatabase() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try {
            try (var blade = db.run(new FilesApp())) {
                var people = List.of(blade.signIn("Ann"), blade.signIn("Bob"), blade.signIn("Cid"), blade.signIn("Dee"));
                var statuses = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
                var threads = new java.util.ArrayList<Thread>();
                for (var person : people) {
                    for (int i = 0; i < 5; i++) {
                        int size = 1000 + i;
                        threads.add(Thread.ofVirtual().start(() -> {
                            try {
                                statuses.add(upload(blade.port(), person, "f.bin", "application/octet-stream", new byte[size]).status);
                            } catch (Exception e) {
                                statuses.add(-1);
                            }
                        }));
                    }
                }
                for (var thread : threads) thread.join();
                assertEquals(java.util.Collections.nCopies(20, 200), List.copyOf(statuses));
                assertCountsMatchFiles(db);
                assertEquals(5010L, bytesOf(db, "Ann"));

                var fileId = TestSupport.Json.asString(upload(blade.port(), people.get(0), "doc.txt", "text/plain", new byte[7]).jsonObject().get("id"));
                var saved = TestSupport.request(blade.port(), "POST", "/api/filesApp/saveDoc",
                        Map.of("Authorization", "Bearer " + people.get(0), "Content-Type", "application/json"),
                        ("{\"title\":\"Doc\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
                assertEquals(5017L, bytesOf(db, "Ann"));
                long docId = TestSupport.Json.asLong(saved.jsonObject().get("id"));
                assertEquals(204, TestSupport.request(blade.port(), "POST", "/api/filesApp/deleteDoc",
                        Map.of("Authorization", "Bearer " + people.get(0), "Content-Type", "application/json"),
                        ("{\"id\":" + docId + ",\"failAfterDelete\":false}").getBytes(StandardCharsets.UTF_8)).status);
                assertEquals(5010L, bytesOf(db, "Ann"));
                db.sql("update blade_file set size = size + 1 where owner = (select id from blade_user where name = 'Bob')");
                db.sql("delete from blade_user where name = 'Cid'");
                assertCountsMatchFiles(db);
            }
            db.sql("drop table blade_file_usage; drop function blade_file_usage() cascade"); // a database made before the count
            try (var _ = db.run(new FilesApp())) {
                assertCountsMatchFiles(db);
                assertEquals(5015L, bytesOf(db, "Bob"));
            }
        } finally {
            db.drop();
        }
    }

    private static void assertCountsMatchFiles(Server db) throws Exception {
        try (var conn = DriverManager.getConnection(db.jdbc()); var st = conn.createStatement(); var rows = st.executeQuery("""
                select count(*) from (select owner, sum(size) as bytes from blade_file group by owner) f
                full join blade_file_usage u on coalesce(u.owner, 0) = coalesce(f.owner, 0)
                where coalesce(f.bytes, 0) <> coalesce(u.bytes, 0)""")) {
            rows.next();
            assertEquals(0, rows.getInt(1), "blade_file_usage must match blade_file");
        }
    }

    private static long bytesOf(Server db, String name) throws Exception {
        try (var conn = DriverManager.getConnection(db.jdbc()); var st = conn.createStatement(); var rows = st.executeQuery(
                "select bytes from blade_file_usage where owner = (select id from blade_user where name = '" + name + "')")) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }

    /** Sends the body in the background and reads the answer, which must come before the server could have read it all. */
    private static void assertRefusedEarly(int port, String token, long contentLength) throws Exception {
        try (var socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            var out = socket.getOutputStream();
            out.write(("POST /api/blade/files HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nAuthorization: Bearer " + token
                    + "\r\nContent-Type: application/octet-stream\r\nX-Filename: big.bin\r\nContent-Length: " + contentLength
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            var sent = new java.util.concurrent.atomic.AtomicLong();
            var sender = Thread.ofVirtual().start(() -> {
                var chunk = new byte[64 * 1024];
                try {
                    while (sent.get() < contentLength) {
                        int n = (int) Math.min(chunk.length, contentLength - sent.get());
                        out.write(chunk, 0, n);
                        sent.addAndGet(n);
                    }
                } catch (java.io.IOException closed) {
                    // the server has answered and closed
                }
            });
            var answer = TestSupport.readHttpResponse(new java.io.BufferedInputStream(socket.getInputStream()));
            long sentBeforeAnswer = sent.get();
            socket.close();
            sender.join();
            assertEquals(413, answer.status, answer.body());
            assertTrue(sentBeforeAnswer < FilesStore.MAX_FILE_BYTES - 1024 * 1024, "answered after " + sentBeforeAnswer + " bytes");
        }
    }

    private static TestSupport.RawResponse anonGet(int port, String path) throws Exception {
        return TestSupport.rawExchange(port, "GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nConnection: close\r\n\r\n");
    }

    private static TestSupport.RawResponse upload(int port, String token, String filename, String contentType, byte[] data) throws Exception {
        return TestSupport.request(port, "POST", "/api/blade/files",
                Map.of("Authorization", "Bearer " + token,
                        "Content-Type", contentType,
                        "X-Filename", java.net.URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20")),
                data);
    }
}
