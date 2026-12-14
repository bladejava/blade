package dev.bladejava.test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.bladejava.Db;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.boot.Server;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static dev.bladejava.Who.GUEST;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end verification of native pure-JDK S3/R2 object storage:
 * AWS SigV4 header signing, presigned PUT/GET URLs, zero-byte Postgres data rows,
 * post-commit remote delete, public CDN URLs, runtime /blade settings, and Postgres fallback.
 */
class ObjectStorageTest {

    public record StoredDoc(long id, String title, Upload file) {}

    public static class MediaApp {
        @Write
        public StoredDoc saveDoc(User me, String title, Upload file) {
            long id = Db.one(Long.class, "insert into doc(owner, title, file) values(?, ?, ?) returning id",
                    me.id(), title, file);
            return new StoredDoc(id, title, file);
        }

        @Write
        public StoredDoc savePublicDoc(User me, String title, Upload file) {
            var pub = file.publicly();
            long id = Db.one(Long.class, "insert into doc(owner, title, file) values(?, ?, ?) returning id",
                    me.id(), title, pub);
            return new StoredDoc(id, title, pub);
        }

        @Write
        public StoredDoc generatePublicPoster(User me, String title) {
            byte[] png = new byte[] {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4};
            var poster = Upload.of("poster.png", "image/png", png).publicly();
            long id = Db.one(Long.class, "insert into doc(owner, title, file) values(?, ?, ?) returning id",
                    me.id(), title, poster);
            return new StoredDoc(id, title, poster);
        }

        @Write(ANY_USER)
        public int byteCount(Upload file) {
            return file.bytes().length;
        }

        @Read
        public List<StoredDoc> myDocs(User me) {
            return Db.list(StoredDoc.class, "select id, title, file from doc where owner = ? order by id", me.id());
        }

        @Read(value = EVERYONE, path = "/raw/{id}")
        public Upload rawDoc(long id) {
            return Db.one(Upload.class, "select file from doc where id = ?", id);
        }

        @Write
        public void deleteDoc(User me, long id, boolean failAfterDelete) {
            var file = Db.one(Upload.class, "delete from doc where id = ? and owner = ? returning file", id, me.id());
            file.delete();
            if (failAfterDelete) throw new Problem("Rollback after delete");
        }
    }

    public static class GuestPresignApp {
        @Write(GUEST)
        public StoredDoc guestSave(User me, String title, Upload file) {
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

    private static final String BUCKET = "ai-assets";
    private static final String REGION = "auto";
    private static final String ACCESS_KEY = "R2KEY1234567890";
    private static final String SECRET_KEY = "r2-super-secret-signing-key-abcdef";

    @Test
    void sigV4SignedUploadReadAndDeleteKeepPostgresDataEmpty() throws Exception {
        try (var s3 = new FakeS3Server(BUCKET, REGION, ACCESS_KEY, SECRET_KEY)) {
            var db = Server.make(SCHEMA).env(Map.of(
                    "S3_ENDPOINT", s3.endpoint(),
                    "S3_BUCKET", BUCKET,
                    "S3_REGION", REGION,
                    "S3_ACCESS_KEY_ID", ACCESS_KEY,
                    "S3_SECRET_ACCESS_KEY", SECRET_KEY));
            try (var blade = db.run(new MediaApp())) {
                var ann = blade.signIn("Ann");
                byte[] payload = "generated-ai-image-bytes-0123456789".getBytes(StandardCharsets.UTF_8);

                // 1. Upload via POST /api/blade/files -> SigV4 PUT to fake S3, Postgres data column is 0 bytes
                var uploaded = upload(blade.port(), ann, "art piece.png", "image/png", payload);
                assertEquals(200, uploaded.status, uploaded.body());
                String fileId = TestSupport.Json.asString(uploaded.jsonObject().get("id"));

                assertEquals(1, s3.objects.size(), "Expected 1 object stored in fake S3");
                var putReq = s3.requests.stream().filter(r -> r.method().equals("PUT")).findFirst().orElseThrow();
                assertEquals("header", putReq.authKind());
                assertTrue(putReq.authorization().startsWith("AWS4-HMAC-SHA256 Credential=" + ACCESS_KEY + "/"), putReq.authorization());
                assertTrue(putReq.authorization().contains("/" + REGION + "/s3/aws4_request, SignedHeaders="), putReq.authorization());
                assertTrue(putReq.amzDate().matches("\\d{8}T\\d{6}Z"), putReq.amzDate());
                assertEquals(sha256Hex(payload), putReq.contentSha256());

                // Verify Postgres blade_file.data is 0 bytes and storage_key is populated
                String storageKey;
                try (var conn = DriverManager.getConnection(db.jdbc());
                     var st = conn.createStatement();
                     var rs = st.executeQuery("select octet_length(data), storage_key, is_public from blade_file where id = '" + fileId + "'::uuid")) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "Postgres blade_file.data must be 0 bytes when S3 is configured");
                    storageKey = rs.getString(2);
                    assertNotNull(storageKey);
                    assertTrue(storageKey.startsWith("files/" + fileId + "/"), storageKey);
                    assertFalse(rs.getBoolean(3));
                }
                assertArrayEquals(payload, s3.objects.get("/" + BUCKET + "/" + storageKey).bytes());

                // 2. Save in action -> serialized url is a valid SigV4 presigned GET URL
                var saved = TestSupport.request(blade.port(), "POST", "/api/mediaApp/saveDoc",
                        Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                        ("{\"title\":\"Art\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, saved.status, saved.body());
                long docId = TestSupport.Json.asLong(saved.jsonObject().get("id"));
                String presignedUrl = TestSupport.Json.asString(TestSupport.Json.asObject(saved.jsonObject().get("file")).get("url"));
                assertTrue(presignedUrl.startsWith(s3.endpoint() + "/" + BUCKET + "/" + storageKey + "?"), presignedUrl);
                assertTrue(presignedUrl.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256"), presignedUrl);
                assertTrue(presignedUrl.contains("X-Amz-Expires=3600"), presignedUrl);
                assertTrue(presignedUrl.contains("X-Amz-Signature="), presignedUrl);

                // Fetch presigned GET URL directly against fake S3 -> 200 with exact bytes
                var client = HttpClient.newHttpClient();
                var dlRes = client.send(HttpRequest.newBuilder(URI.create(presignedUrl)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200, dlRes.statusCode());
                assertArrayEquals(payload, dlRes.body());

                // Tampered presigned signature -> 403 from S3
                String tamperedUrl = presignedUrl.substring(0, presignedUrl.length() - 2)
                        + (presignedUrl.endsWith("00") ? "ff" : "00");
                var badRes = client.send(HttpRequest.newBuilder(URI.create(tamperedUrl)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(403, badRes.statusCode());

                // 3. Reading bytes via custom path & Java Caller API pulls from S3 via SigV4 GET
                var raw = TestSupport.get(blade.port(), "/raw/" + docId);
                assertEquals(200, raw.status, raw.body());
                assertArrayEquals(payload, raw.bodyBytes);

                var fromJava = blade.as(ann).call(MediaApp::myDocs);
                assertEquals(1, fromJava.size());
                assertArrayEquals(payload, fromJava.getFirst().file().bytes());

                // 4. Rollback after Upload.delete() must preserve both Postgres row and S3 object
                var rolledBack = TestSupport.request(blade.port(), "POST", "/api/mediaApp/deleteDoc",
                        Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                        ("{\"id\":" + docId + ",\"failAfterDelete\":true}").getBytes(StandardCharsets.UTF_8));
                assertEquals(400, rolledBack.status, rolledBack.body());
                assertTrue(s3.objects.containsKey("/" + BUCKET + "/" + storageKey), "S3 object must survive tx rollback");

                // 5. Committed Upload.delete() deletes Postgres row AND fires SigV4 DELETE against S3 after commit
                var deleted = TestSupport.request(blade.port(), "POST", "/api/mediaApp/deleteDoc",
                        Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                        ("{\"id\":" + docId + ",\"failAfterDelete\":false}").getBytes(StandardCharsets.UTF_8));
                assertEquals(204, deleted.status, deleted.body());
                assertFalse(s3.objects.containsKey("/" + BUCKET + "/" + storageKey), "S3 object must be deleted after tx commit");
                assertTrue(s3.requests.stream().anyMatch(r -> r.method().equals("DELETE") && r.path().equals("/" + BUCKET + "/" + storageKey)));
            } finally {
                db.drop();
            }
        }
    }

    @Test
    void presignedPutDirectUploadWorksAndEnforcesAuthAndQuotas() throws Exception {
        try (var s3 = new FakeS3Server(BUCKET, REGION, ACCESS_KEY, SECRET_KEY)) {
            var db = Server.make(SCHEMA).env(Map.of(
                    "S3_ENDPOINT", s3.endpoint(),
                    "S3_BUCKET", BUCKET,
                    "S3_ACCESS_KEY_ID", ACCESS_KEY,
                    "S3_SECRET_ACCESS_KEY", SECRET_KEY)).withoutAutoAdmin();
            try (var blade = db.run(new MediaApp())) {
                // Unauthenticated presign without GUEST upload action -> 401
                var unauth = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Content-Type", "application/json"),
                        "{\"name\":\"big.mp4\",\"type\":\"video/mp4\",\"size\":1024}".getBytes(StandardCharsets.UTF_8));
                assertEquals(401, unauth.status, unauth.body());

                // Sign up admin + unverified user (50 MB cap)
                var adminSignup = TestSupport.request(blade.port(), "POST", "/api/blade/signup",
                        Map.of("Content-Type", "application/json"),
                        "{\"name\":\"Admin\",\"email\":\"a@s3.test\",\"password\":\"admin-s3-pass-123\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, adminSignup.status);
                var userSignup = TestSupport.request(blade.port(), "POST", "/api/blade/signup",
                        Map.of("Content-Type", "application/json"),
                        "{\"name\":\"User\",\"email\":\"u@s3.test\",\"password\":\"user-s3-pass-1234\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, userSignup.status);
                String userToken = TestSupport.Json.asString(userSignup.jsonObject().get("token"));

                // Quota check: unverified user asking for > 50 MB -> 413
                var tooBig = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Authorization", "Bearer " + userToken, "Content-Type", "application/json"),
                        ("{\"name\":\"huge.mp4\",\"type\":\"video/mp4\",\"size\":" + (60L * 1024 * 1024) + "}").getBytes(StandardCharsets.UTF_8));
                assertEquals(413, tooBig.status, tooBig.body());

                // Valid presign request (including > 25 MB for verified user / admin to prove bypass of 25 MB heap cap!)
                String adminToken = TestSupport.Json.asString(adminSignup.jsonObject().get("token"));
                var largeMeta = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Authorization", "Bearer " + adminToken, "Content-Type", "application/json"),
                        ("{\"name\":\"model-output.mp4\",\"type\":\"video/mp4\",\"size\":" + (100L * 1024 * 1024) + "}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, largeMeta.status, largeMeta.body());
                assertEquals("PUT", largeMeta.jsonObject().get("method"));

                // Normal direct upload flow for user
                byte[] directBytes = "client-direct-to-r2-payload".getBytes(StandardCharsets.UTF_8);
                var presigned = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Authorization", "Bearer " + userToken, "Content-Type", "application/json"),
                        ("{\"name\":\"direct clip.mp4\",\"type\":\"video/mp4\",\"size\":" + directBytes.length + "}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, presigned.status, presigned.body());
                var json = presigned.jsonObject();
                String fileId = TestSupport.Json.asString(json.get("id"));
                String uploadUrl = TestSupport.Json.asString(json.get("uploadUrl"));
                String downloadUrl = TestSupport.Json.asString(json.get("url"));
                var headers = TestSupport.Json.asObject(json.get("headers"));
                assertEquals("PUT", json.get("method"));
                assertEquals("video/mp4", headers.get("Content-Type"));
                assertEquals(String.valueOf(directBytes.length), headers.get("Content-Length"));
                assertTrue(uploadUrl.contains("X-Amz-Signature="), uploadUrl);
                assertTrue(uploadUrl.contains("X-Amz-Expires=900"), uploadUrl);
                assertTrue(uploadUrl.contains("X-Amz-SignedHeaders=content-length%3Bcontent-type%3Bhost"), uploadUrl);

                var client = HttpClient.newHttpClient();
                // Wrong Content-Type rejected with 403 by SigV4 verifier
                var wrongType = client.send(HttpRequest.newBuilder(URI.create(uploadUrl))
                        .header("Content-Type", "text/html")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(directBytes)).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(403, wrongType.statusCode());

                // Quota bypass tamper: request presign for 10 bytes, attempt to PUT 100 bytes -> rejected with 403!
                var smallPresign = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Authorization", "Bearer " + userToken, "Content-Type", "application/json"),
                        "{\"name\":\"tiny.bin\",\"type\":\"application/octet-stream\",\"size\":10}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, smallPresign.status, smallPresign.body());
                String smallUploadUrl = TestSupport.Json.asString(smallPresign.jsonObject().get("uploadUrl"));
                assertEquals("10", TestSupport.Json.asObject(smallPresign.jsonObject().get("headers")).get("Content-Length"));
                var wrongLength = client.send(HttpRequest.newBuilder(URI.create(smallUploadUrl))
                        .header("Content-Type", "application/octet-stream")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[100])).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(403, wrongLength.statusCode(), "Tampered Content-Length must be rejected with 403");

                // Correct Content-Type PUT directly to S3 succeeds!
                var putRes = client.send(HttpRequest.newBuilder(URI.create(uploadUrl))
                        .header("Content-Type", "video/mp4")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(directBytes)).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, putRes.statusCode(), putRes.body());

                // Pass presigned fileId to Blade action -> succeeds & reads back exact bytes
                var saved = TestSupport.request(blade.port(), "POST", "/api/mediaApp/saveDoc",
                        Map.of("Authorization", "Bearer " + userToken, "Content-Type", "application/json"),
                        ("{\"title\":\"Direct\",\"file\":\"" + fileId + "\"}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, saved.status, saved.body());

                var dlRes = client.send(HttpRequest.newBuilder(URI.create(downloadUrl)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200, dlRes.statusCode());
                assertArrayEquals(directBytes, dlRes.body());
            } finally {
                db.drop();
            }

            // Guest presign auto-issues guest cookie when app has GUEST action taking Upload
            var dbGuest = Server.make(SCHEMA).env(Map.of(
                    "S3_ENDPOINT", s3.endpoint(),
                    "S3_BUCKET", BUCKET,
                    "S3_ACCESS_KEY_ID", ACCESS_KEY,
                    "S3_SECRET_ACCESS_KEY", SECRET_KEY));
            try (var blade = dbGuest.run(new GuestPresignApp())) {
                String body = "{\"name\":\"guest.png\",\"type\":\"image/png\",\"size\":16}";
                var res = TestSupport.rawExchange(blade.port(),
                        "POST /api/blade/files/presign HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length()
                                + "\r\nConnection: close\r\n\r\n" + body);
                assertEquals(200, res.status, res.body());
                assertNotNull(res.header("set-cookie"), "Guest presign must issue guest session cookie");
                assertTrue(TestSupport.Json.asString(res.jsonObject().get("uploadUrl")).contains("X-Amz-Signature="));
            } finally {
                dbGuest.drop();
            }
        }
    }

    @Test
    void bytesOfAnObjectLargerThan25MbAreRefusedInsteadOfReadIntoMemory() throws Exception {
        try (var s3 = new FakeS3Server(BUCKET, REGION, ACCESS_KEY, SECRET_KEY)) {
            var db = Server.make(SCHEMA).env(Map.of(
                    "S3_ENDPOINT", s3.endpoint(),
                    "S3_BUCKET", BUCKET,
                    "S3_ACCESS_KEY_ID", ACCESS_KEY,
                    "S3_SECRET_ACCESS_KEY", SECRET_KEY));
            try (var blade = db.run(new MediaApp())) {
                var ann = blade.signIn("Ann");
                var client = HttpClient.newHttpClient();
                for (int size : List.of(1000, 30 * 1024 * 1024)) {
                    var presigned = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                            Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                            ("{\"name\":\"clip.mp4\",\"type\":\"video/mp4\",\"size\":" + size + "}").getBytes(StandardCharsets.UTF_8));
                    assertEquals(200, presigned.status, presigned.body());
                    var put = client.send(HttpRequest.newBuilder(URI.create(TestSupport.Json.asString(presigned.jsonObject().get("uploadUrl"))))
                            .header("Content-Type", "video/mp4")
                            .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[size])).build(), HttpResponse.BodyHandlers.ofString());
                    assertEquals(200, put.statusCode());
                    var read = TestSupport.request(blade.port(), "POST", "/api/mediaApp/byteCount",
                            Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                            ("{\"file\":\"" + TestSupport.Json.asString(presigned.jsonObject().get("id")) + "\"}").getBytes(StandardCharsets.UTF_8));
                    if (size == 1000) {
                        assertEquals(200, read.status, read.body());
                        assertEquals("1000", read.body());
                    } else {
                        assertEquals(400, read.status, read.body());
                        assertTrue(read.body().contains("larger than 25 MB"), read.body());
                    }
                }
            } finally {
                db.drop();
            }
        }
    }

    @Test
    void publicFilesReturnLongLivedCdnUrlWhenS3PublicUrlIsConfigured() throws Exception {
        try (var s3 = new FakeS3Server(BUCKET, REGION, ACCESS_KEY, SECRET_KEY)) {
            var db = Server.make(SCHEMA).env(Map.of(
                    "S3_ENDPOINT", s3.endpoint(),
                    "S3_BUCKET", BUCKET,
                    "S3_ACCESS_KEY_ID", ACCESS_KEY,
                    "S3_SECRET_ACCESS_KEY", SECRET_KEY,
                    "S3_PUBLIC_URL", "https://oss.example.com/"));
            try (var blade = db.run(new MediaApp())) {
                var ann = blade.signIn("Ann");

                // 1. Server-generated public file via Upload.of(...).publicly()
                var gen = TestSupport.request(blade.port(), "POST", "/api/mediaApp/generatePublicPoster",
                        Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                        "{\"title\":\"Poster\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, gen.status, gen.body());
                var genFile = TestSupport.Json.asObject(gen.jsonObject().get("file"));
                String genId = TestSupport.Json.asString(genFile.get("id"));
                String genUrl = TestSupport.Json.asString(genFile.get("url"));
                assertEquals("https://oss.example.com/files/" + genId + "/poster.png", genUrl);
                assertFalse(genUrl.contains("X-Amz-Signature"), "Public CDN URL must not expire");

                // 2. Uploaded file marked public via file.publicly() inside @Write
                var upPub = upload(blade.port(), ann, "hero banner.webp", "image/webp", "webp-data".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, upPub.status);
                String pubId = TestSupport.Json.asString(upPub.jsonObject().get("id"));
                var savedPub = TestSupport.request(blade.port(), "POST", "/api/mediaApp/savePublicDoc",
                        Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                        ("{\"title\":\"Hero\",\"file\":\"" + pubId + "\"}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, savedPub.status, savedPub.body());
                String pubUrl = TestSupport.Json.asString(TestSupport.Json.asObject(savedPub.jsonObject().get("file")).get("url"));
                assertEquals("https://oss.example.com/files/" + pubId + "/hero_banner.webp", pubUrl);

                // 3. Private uploaded file in the same app still returns 1-hour SigV4 presigned GET URL
                var upPriv = upload(blade.port(), ann, "private.pdf", "application/pdf", "pdf-data".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, upPriv.status);
                String privId = TestSupport.Json.asString(upPriv.jsonObject().get("id"));
                var savedPriv = TestSupport.request(blade.port(), "POST", "/api/mediaApp/saveDoc",
                        Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json"),
                        ("{\"title\":\"Secret\",\"file\":\"" + privId + "\"}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, savedPriv.status, savedPriv.body());
                String privUrl = TestSupport.Json.asString(TestSupport.Json.asObject(savedPriv.jsonObject().get("file")).get("url"));
                assertTrue(privUrl.startsWith(s3.endpoint() + "/"), privUrl);
                assertTrue(privUrl.contains("X-Amz-Signature="), privUrl);

                // 4. Reading back from DB preserves public vs private URLs and isPublic()
                var docs = blade.as(ann).call(MediaApp::myDocs);
                assertEquals(3, docs.size());
                assertTrue(docs.get(0).file().isPublic());
                assertTrue(docs.get(1).file().isPublic());
                assertFalse(docs.get(2).file().isPublic());
            } finally {
                db.drop();
            }
        }
    }

    @Test
    void fallbackToPostgresWhenUnconfiguredAndSwitchLiveViaBladeSettings() throws Exception {
        try (var s3 = new FakeS3Server(BUCKET, REGION, ACCESS_KEY, SECRET_KEY)) {
            var db = Server.make(SCHEMA).withoutAutoAdmin();
            try (var blade = db.run(new MediaApp())) {
                // Admin signup via raw HTTP to get cookie
                String signupJson = "{\"name\":\"Admin\",\"email\":\"admin@pg.test\",\"password\":\"super-secret-pw1\"}";
                var signup = TestSupport.rawExchange(blade.port(),
                        "POST /api/blade/signup HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                                + "\r\nContent-Type: application/json\r\nContent-Length: " + signupJson.length()
                                + "\r\nConnection: close\r\n\r\n" + signupJson);
                assertEquals(200, signup.status, signup.body());
                String cookie = signup.header("set-cookie").split(";", 2)[0];
                String token = TestSupport.Json.asString(signup.jsonObject().get("token"));

                // 1. Without S3 configured: presign returns 400
                var noS3 = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Authorization", "Bearer " + token, "Content-Type", "application/json"),
                        "{\"name\":\"a.png\",\"type\":\"image/png\",\"size\":10}".getBytes(StandardCharsets.UTF_8));
                assertEquals(400, noS3.status, noS3.body());
                assertTrue(noS3.body().contains("S3_ENDPOINT"), noS3.body());

                // 2. Without S3 configured: upload falls back to Postgres blade_file.data
                byte[] pgBytes = "stored-in-postgres".getBytes(StandardCharsets.UTF_8);
                var pgUp = upload(blade.port(), token, "pg.txt", "text/plain", pgBytes);
                assertEquals(200, pgUp.status);
                String pgId = TestSupport.Json.asString(pgUp.jsonObject().get("id"));
                assertEquals(0, s3.objects.size());

                try (var conn = DriverManager.getConnection(db.jdbc());
                     var st = conn.createStatement();
                     var rs = st.executeQuery("select octet_length(data), storage_key from blade_file where id = '" + pgId + "'::uuid")) {
                    assertTrue(rs.next());
                    assertEquals(pgBytes.length, rs.getInt(1));
                    assertNull(rs.getString(2));
                }
                var pgSaved = TestSupport.request(blade.port(), "POST", "/api/mediaApp/saveDoc",
                        Map.of("Authorization", "Bearer " + token, "Content-Type", "application/json"),
                        ("{\"title\":\"PG\",\"file\":\"" + pgId + "\"}").getBytes(StandardCharsets.UTF_8));
                assertEquals(200, pgSaved.status);
                String pgUrl = TestSupport.Json.asString(TestSupport.Json.asObject(pgSaved.jsonObject().get("file")).get("url"));
                assertTrue(pgUrl.startsWith("/api/blade/files/" + pgId + "?exp="), pgUrl);

                // 3. Configure S3 dynamically on /blade settings (Secret encrypted in DB, takes effect on next call!)
                String settingsPayload = """
                        {"version":0,"values":{
                          "s3Endpoint":"%s",
                          "s3Bucket":"%s",
                          "s3AccessKeyId":"%s",
                          "s3SecretAccessKey":"%s",
                          "s3PublicUrl":"https://cdn.blade.test"
                        }}""".formatted(s3.endpoint(), BUCKET, ACCESS_KEY, SECRET_KEY);
                byte[] sBytes = settingsPayload.getBytes(StandardCharsets.UTF_8);
                var saveSettings = TestSupport.rawExchange(blade.port(),
                        "POST /api/blade/settings/blade HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                                + "\r\nCookie: " + cookie
                                + "\r\nSec-Fetch-Site: same-origin"
                                + "\r\nContent-Type: application/json\r\nContent-Length: " + sBytes.length
                                + "\r\nConnection: close\r\n\r\n" + settingsPayload);
                assertEquals(200, saveSettings.status, saveSettings.body());
                assertFalse(saveSettings.body().contains(SECRET_KEY), "s3SecretAccessKey must never leak in settings response");

                // Next upload routes straight to S3 without restart!
                var s3Up = upload(blade.port(), token, "cloud.txt", "text/plain", "in-r2-now".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, s3Up.status, s3Up.body());
                assertEquals(1, s3.objects.size());

                // Presign now works!
                var presignOk = TestSupport.request(blade.port(), "POST", "/api/blade/files/presign",
                        Map.of("Authorization", "Bearer " + token, "Content-Type", "application/json"),
                        "{\"name\":\"big.bin\",\"type\":\"application/octet-stream\",\"size\":1024}".getBytes(StandardCharsets.UTF_8));
                assertEquals(200, presignOk.status, presignOk.body());

                // Previously uploaded Postgres file is still downloadable!
                var pgDownload = TestSupport.get(blade.port(), pgUrl);
                assertEquals(200, pgDownload.status);
                assertArrayEquals(pgBytes, pgDownload.bodyBytes);
            } finally {
                db.drop();
            }
        }
    }

    private static TestSupport.RawResponse upload(int port, String token, String filename, String contentType, byte[] data) throws Exception {
        return TestSupport.request(port, "POST", "/api/blade/files",
                Map.of("Authorization", "Bearer " + token,
                        "Content-Type", contentType,
                        "X-Filename", java.net.URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20")),
                data);
    }

    private static String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    /**
     * Minimal local S3/R2-compatible HTTP server built on JDK HttpServer that strictly verifies
     * AWS Signature Version 4 (both Authorization header and presigned query string auth).
     */
    private static final class FakeS3Server implements AutoCloseable {
        private static final Pattern AUTH_PATTERN = Pattern.compile(
                "^AWS4-HMAC-SHA256 Credential=([^/]+)/(\\d{8})/([^/]+)/s3/aws4_request, SignedHeaders=([^,]+), Signature=([0-9a-f]{64})$");

        record StoredObject(String contentType, byte[] bytes) {}

        record RecordedRequest(String method, String path, String authKind, String authorization, String amzDate, String contentSha256) {}

        private final HttpServer server;
        private final String bucket;
        private final String region;
        private final String accessKey;
        private final String secretKey;
        final Map<String, StoredObject> objects = new ConcurrentHashMap<>();
        final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

        FakeS3Server(String bucket, String region, String accessKey, String secretKey) throws IOException {
            this.bucket = bucket;
            this.region = region;
            this.accessKey = accessKey;
            this.secretKey = secretKey;
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.createContext("/", this::handle);
            this.server.start();
        }

        String endpoint() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange) throws IOException {
            try {
                String method = exchange.getRequestMethod();
                String rawPath = exchange.getRequestURI().getRawPath();
                String rawQuery = exchange.getRequestURI().getRawQuery();
                byte[] body = exchange.getRequestBody().readAllBytes();

                if (!rawPath.startsWith("/" + bucket + "/")) {
                    send(exchange, 404, "text/plain", "NoSuchBucket".getBytes(StandardCharsets.UTF_8));
                    return;
                }

                boolean verified;
                if (rawQuery != null && rawQuery.contains("X-Amz-Signature=")) {
                    verified = verifyPresigned(exchange, method, rawPath, rawQuery, body.length);
                    requests.add(new RecordedRequest(method, rawPath, "presigned", "", "", "UNSIGNED-PAYLOAD"));
                } else {
                    String auth = exchange.getRequestHeaders().getFirst("Authorization");
                    String amzDate = exchange.getRequestHeaders().getFirst("X-Amz-Date");
                    String contentSha = exchange.getRequestHeaders().getFirst("X-Amz-Content-Sha256");
                    verified = verifyHeaderAuth(exchange, method, rawPath, body, auth, amzDate, contentSha);
                    requests.add(new RecordedRequest(method, rawPath, "header",
                            auth == null ? "" : auth, amzDate == null ? "" : amzDate, contentSha == null ? "" : contentSha));
                }

                if (!verified) {
                    send(exchange, 403, "text/plain", "SignatureDoesNotMatch".getBytes(StandardCharsets.UTF_8));
                    return;
                }

                switch (method) {
                    case "PUT" -> {
                        String ct = exchange.getRequestHeaders().getFirst("Content-Type");
                        objects.put(rawPath, new StoredObject(ct == null ? "application/octet-stream" : ct, body));
                        send(exchange, 200, "text/plain", new byte[0]);
                    }
                    case "GET" -> {
                        var obj = objects.get(rawPath);
                        if (obj == null) {
                            send(exchange, 404, "text/plain", "NoSuchKey".getBytes(StandardCharsets.UTF_8));
                        } else {
                            send(exchange, 200, obj.contentType(), obj.bytes());
                        }
                    }
                    case "DELETE" -> {
                        objects.remove(rawPath);
                        send(exchange, 204, "text/plain", new byte[0]);
                    }
                    default -> send(exchange, 405, "text/plain", "MethodNotAllowed".getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                send(exchange, 500, "text/plain", ("Error: " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
            }
        }

        private boolean verifyHeaderAuth(HttpExchange exchange, String method, String rawPath, byte[] body,
                                         String auth, String amzDate, String contentSha) throws Exception {
            if (auth == null || amzDate == null || contentSha == null) return false;
            var m = AUTH_PATTERN.matcher(auth);
            if (!m.matches()) return false;
            String keyId = m.group(1);
            String dateStamp = m.group(2);
            String reqRegion = m.group(3);
            String signedHeaders = m.group(4);
            String providedSig = m.group(5);
            if (!keyId.equals(accessKey) || !reqRegion.equals(region)) return false;
            if (!amzDate.startsWith(dateStamp + "T")) return false;
            if (!sha256Hex(body).equals(contentSha)) return false;

            var canonicalHeaders = new StringBuilder();
            for (String h : signedHeaders.split(";")) {
                String val = headerValue(exchange, h);
                if (val == null) return false;
                canonicalHeaders.append(h).append(':').append(val.strip().replaceAll(" +", " ")).append('\n');
            }
            String canonicalRequest = method + "\n"
                    + rawPath + "\n"
                    + "\n"
                    + canonicalHeaders + "\n"
                    + signedHeaders + "\n"
                    + contentSha;
            String scope = dateStamp + "/" + reqRegion + "/s3/aws4_request";
            String expectedSig = computeSignature(amzDate, dateStamp, reqRegion, scope, canonicalRequest);
            return expectedSig.equals(providedSig);
        }

        private boolean verifyPresigned(HttpExchange exchange, String method, String rawPath, String rawQuery, int actualBodyLength) throws Exception {
            var rawParams = new TreeMap<String, String>();
            for (String pair : rawQuery.split("&")) {
                int eq = pair.indexOf('=');
                if (eq < 0) return false;
                rawParams.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
            String providedSig = rawParams.remove("X-Amz-Signature");
            if (providedSig == null || !providedSig.matches("[0-9a-f]{64}")) return false;
            if (!"AWS4-HMAC-SHA256".equals(rawParams.get("X-Amz-Algorithm"))) return false;
            String amzDate = rawParams.get("X-Amz-Date");
            String expires = rawParams.get("X-Amz-Expires");
            String credEncoded = rawParams.get("X-Amz-Credential");
            String signedHeadersEncoded = rawParams.get("X-Amz-SignedHeaders");
            if (amzDate == null || expires == null || credEncoded == null || signedHeadersEncoded == null) return false;
            if (Long.parseLong(expires) <= 0) return false;

            String cred = URLDecoder.decode(credEncoded, StandardCharsets.UTF_8);
            String signedHeaders = URLDecoder.decode(signedHeadersEncoded, StandardCharsets.UTF_8);
            var credParts = cred.split("/");
            if (credParts.length != 5 || !credParts[0].equals(accessKey) || !credParts[2].equals(region)
                    || !credParts[3].equals("s3") || !credParts[4].equals("aws4_request")) return false;
            String dateStamp = credParts[1];
            if (!amzDate.startsWith(dateStamp + "T")) return false;

            var canonicalHeaders = new StringBuilder();
            for (String h : signedHeaders.split(";")) {
                String val = headerValue(exchange, h);
                if (val == null) return false;
                if (h.equals("content-length") && Long.parseLong(val.strip()) != actualBodyLength) return false;
                canonicalHeaders.append(h).append(':').append(val.strip().replaceAll(" +", " ")).append('\n');
            }
            String canonicalQuery = rawParams.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining("&"));
            String canonicalRequest = method + "\n"
                    + rawPath + "\n"
                    + canonicalQuery + "\n"
                    + canonicalHeaders + "\n"
                    + signedHeaders + "\n"
                    + "UNSIGNED-PAYLOAD";
            String scope = dateStamp + "/" + region + "/s3/aws4_request";
            String expectedSig = computeSignature(amzDate, dateStamp, region, scope, canonicalRequest);
            return expectedSig.equals(providedSig);
        }

        private String headerValue(HttpExchange exchange, String lowerName) {
            for (var entry : exchange.getRequestHeaders().entrySet()) {
                if (entry.getKey().toLowerCase(Locale.ROOT).equals(lowerName) && !entry.getValue().isEmpty()) {
                    return entry.getValue().getFirst();
                }
            }
            return null;
        }

        private String computeSignature(String amzDate, String dateStamp, String reqRegion, String scope, String canonicalRequest) throws Exception {
            String stringToSign = "AWS4-HMAC-SHA256\n"
                    + amzDate + "\n"
                    + scope + "\n"
                    + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
            byte[] kDate = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
            byte[] kRegion = hmac(kDate, reqRegion);
            byte[] kService = hmac(kRegion, "s3");
            byte[] kSigning = hmac(kService, "aws4_request");
            return HexFormat.of().formatHex(hmac(kSigning, stringToSign));
        }

        private static byte[] hmac(byte[] key, String message) throws Exception {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        }

        private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
            exchange.getResponseHeaders().set("Content-Type", contentType);
            if (status == 204) {
                exchange.sendResponseHeaders(204, -1);
            } else {
                exchange.sendResponseHeaders(status, body.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
