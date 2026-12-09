package dev.bladejava.test;

import com.sun.net.httpserver.HttpServer;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Mail;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.run.Mailer;
import dev.bladejava.Write;
import jakarta.mail.MessagingException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailTest {

    public static class MailApp {
        @Write(ANY_USER)
        public void invite(String email, String team, String url, boolean failAfter) {
            Mail.send(email, "You are invited",
                    "Welcome to **%s**!\n\n- Collaborate with your team\n- Share files\n\n[Join %s](%s)",
                    team, team, url);
            if (failAfter) throw new Problem("Invite aborted");
        }

        @Write(ANY_USER)
        public void notifyInJob(Job job, String email, String note) {
            job.save(this::sendFromSave, email, note);
        }

        void sendFromSave(String email, String note) {
            Mail.send(email, "Update", "Note: %s", note);
        }
    }

    public static class MailInReadApp {
        @Read(EVERYONE)
        public String bad() {
            Mail.send("a@example.com", "Hi", "Not allowed in read");
            return "no";
        }
    }

    public static class MailInJobBodyApp {
        @Write(ANY_USER)
        public void bad(Job job) {
            Mail.send("a@example.com", "Hi", "Not allowed in job body");
        }
    }

    public static class DynamicMailTextApp {
        @Write(ANY_USER)
        public void bad(String dynamicBody) {
            Mail.send("a@example.com", "Hi", dynamicBody);
        }
    }

    @Test
    void mailIsStoredInSameTransactionAndRolledBackWhenWriteFails() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new MailApp())) {
            var signup = TestSupport.rawExchange(blade.port(), """
                    POST /api/blade/signup HTTP/1.1\r
                    Host: 127.0.0.1:%d\r
                    Content-Type: application/json\r
                    Content-Length: 75\r
                    Connection: close\r
                    \r
                    {"name":"Admin","email":"admin@test.example","password":"super-secret-pw1"}""".formatted(blade.port()));
            assertEquals(200, signup.status);
            String cookie = signup.header("set-cookie").split(";", 2)[0];
            String token = TestSupport.Json.asString(signup.jsonObject().get("token"));

            // Failing transaction rolls back mail -> zero rows in blade_mail
            var failed = TestSupport.request(blade.port(), "POST", "/api/mailApp/invite",
                    Map.of("Authorization", "Bearer " + token, "Content-Type", "application/json"),
                    "{\"email\":\"bob@example.com\",\"team\":\"Acme\",\"url\":\"https://desk.example/join\",\"failAfter\":true}".getBytes(StandardCharsets.UTF_8));
            assertEquals(400, failed.status);

            var mailListEmpty = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/admin/mail HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, mailListEmpty.status);
            assertEquals(List.of(), TestSupport.Json.asArray(mailListEmpty.jsonObject().get("mail")));

            // Successful transaction commits mail with both plain and HTML rendered
            var ok = TestSupport.request(blade.port(), "POST", "/api/mailApp/invite",
                    Map.of("Authorization", "Bearer " + token, "Content-Type", "application/json"),
                    "{\"email\":\"bob@example.com\",\"team\":\"Acme\",\"url\":\"https://desk.example/join?a=1&b=2\",\"failAfter\":false}".getBytes(StandardCharsets.UTF_8));
            assertEquals(204, ok.status, ok.body());

            var mailList = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/admin/mail HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, mailList.status);
            assertEquals(false, mailList.jsonObject().get("smtpConfigured"));
            var mail = TestSupport.Json.asObject(TestSupport.Json.asArray(mailList.jsonObject().get("mail")).getFirst());
            assertEquals("bob@example.com", mail.get("to"));
            assertEquals("You are invited", mail.get("subject"));
            String plain = TestSupport.Json.asString(mail.get("plain"));
            String html = TestSupport.Json.asString(mail.get("html"));
            assertTrue(plain.contains("Welcome to Acme!"), plain);
            assertTrue(plain.contains("- Collaborate with your team"), plain);
            assertTrue(plain.contains("Join Acme (https://desk.example/join?a=1&b=2)"), plain);
            assertTrue(html.contains("<p>Welcome to <strong>Acme</strong>!</p>"), html);
            assertTrue(html.contains("<ul><li>Collaborate with your team</li><li>Share files</li></ul>"), html);
            assertTrue(html.contains("<a href=\"https://desk.example/join?a=1&amp;b=2\">Join Acme</a>"), html);

            // Mail inside job.save also commits cleanly
            blade.as(token).call(MailApp::notifyInJob, "carol@example.com", "All done");
            var mailList2 = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/admin/mail HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(2, TestSupport.Json.asArray(mailList2.jsonObject().get("mail")).size());
        } finally {
            db.drop();
        }
    }

    @Test
    void mailArgumentsAreEscapedAgainstHtmlAndLinkInjection() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new MailApp())) {
            var signup = TestSupport.rawExchange(blade.port(), """
                    POST /api/blade/signup HTTP/1.1\r
                    Host: 127.0.0.1:%d\r
                    Content-Type: application/json\r
                    Content-Length: 75\r
                    Connection: close\r
                    \r
                    {"name":"Admin","email":"admin@test.example","password":"super-secret-pw1"}""".formatted(blade.port()));
            String cookie = signup.header("set-cookie").split(";", 2)[0];
            String token = TestSupport.Json.asString(signup.jsonObject().get("token"));

            // Attempt HTML injection, markdown link breakout, and javascript: scheme
            blade.as(token).call(MailApp::invite, "victim@example.com",
                    "<script>alert(1)</script>](https://phish.example) [evil",
                    "javascript:alert(1)", false);

            var list = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/admin/mail HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            var mail = TestSupport.Json.asObject(TestSupport.Json.asArray(list.jsonObject().get("mail")).getFirst());
            String html = TestSupport.Json.asString(mail.get("html"));
            assertFalse(html.contains("<script>"), html);
            assertFalse(html.contains("<a "), "Unsafe javascript: link must not become an anchor: " + html);
            assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), html);
        } finally {
            db.drop();
        }
    }

    @Test
    void mailRulesRefuseReadsJobBodiesAndDynamicTemplates() {
        var readErr = assertThrows(IllegalStateException.class, () -> Server.start(new MailInReadApp()));
        assertTrue(readErr.getMessage().contains("Mail.send"), readErr.getMessage());

        var jobErr = assertThrows(IllegalStateException.class, () -> Server.start(new MailInJobBodyApp()));
        assertTrue(jobErr.getMessage().contains("job.save"), jobErr.getMessage());

        var dynErr = assertThrows(IllegalStateException.class, () -> Server.start(new DynamicMailTextApp()));
        assertTrue(dynErr.getMessage().contains("constant"), dynErr.getMessage());
    }

    @Test
    void onlineServerWithoutSmtpUrlFlagsMissingSetting() throws Exception {
        var db = Server.make().online().withoutAutoAdmin();
        try (var blade = db.run(new MailApp())) {
            String firstAdmin = Server.firstAdminToken(blade).orElseThrow();
            var setupBody = "{\"token\":\"" + firstAdmin + "\",\"name\":\"Admin\",\"email\":\"admin@test.example\",\"password\":\"super-secret-pw1\"}";
            var setupRes = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/setup HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + setupBody.length()
                            + "\r\nConnection: close\r\n\r\n" + setupBody);
            assertEquals(200, setupRes.status, setupRes.body());
            String cookie = setupRes.header("set-cookie").split(";", 2)[0];

            var settingsRes = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/settings HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, settingsRes.status);
            var groups = TestSupport.Json.asArray(settingsRes.jsonObject().get("settings"));
            var bladeGroup = groups.stream().map(TestSupport.Json::asObject)
                    .filter(g -> "blade".equals(g.get("name"))).findFirst().orElseThrow();
            assertTrue(TestSupport.Json.asArray(bladeGroup.get("missing")).contains("smtpUrl"), bladeGroup.toString());
        } finally {
            db.drop();
        }
    }

    @Test
    void backgroundMailerDeliversViaSmtpAndRetriesAfterTemporaryError() throws Exception {
        var attempts = new AtomicInteger();
        var receivedData = new CopyOnWriteArrayList<String>();
        try (var smtp = new ServerSocket(0)) {
            Thread serverThread = Thread.ofVirtual().start(() -> {
                while (!smtp.isClosed()) {
                    try (Socket s = smtp.accept();
                         var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                         var out = new PrintWriter(s.getOutputStream(), true, StandardCharsets.UTF_8)) {
                        int attempt = attempts.incrementAndGet();
                        out.print("220 mock.smtp ESMTP\r\n");
                        out.flush();
                        String line;
                        var dataBuf = new StringBuilder();
                        boolean inData = false;
                        while ((line = in.readLine()) != null) {
                            if (inData) {
                                if (line.equals(".")) {
                                    inData = false;
                                    if (attempt == 1) {
                                        out.print("451 Temporary failure, retry\r\n");
                                    } else {
                                        receivedData.add(dataBuf.toString());
                                        out.print("250 OK queued\r\n");
                                    }
                                    out.flush();
                                } else {
                                    dataBuf.append(line).append('\n');
                                }
                                continue;
                            }
                            if (line.startsWith("EHLO")) {
                                out.print("250-mock.smtp\r\n250 OK\r\n");
                            } else if (line.startsWith("MAIL FROM") || line.startsWith("RCPT TO")) {
                                out.print("250 OK\r\n");
                            } else if (line.equals("DATA")) {
                                inData = true;
                                out.print("354 Start mail input\r\n");
                            } else if (line.equals("QUIT")) {
                                out.print("221 Bye\r\n");
                                out.flush();
                                break;
                            } else {
                                out.print("250 OK\r\n");
                            }
                            out.flush();
                        }
                    } catch (Exception ignored) {
                    }
                }
            });

            var db = Server.make().env(Map.of("SMTP_URL", "smtp://127.0.0.1:" + smtp.getLocalPort() + "?from=noreply@desk.example"));
            try (var blade = db.run(new MailApp())) {
                var ann = blade.signIn("Ann");
                blade.as(ann).call(MailApp::invite, "bob@example.com", "Acme", "https://desk.example/join", false);

                // Wait for attempt 1 to fail, then advance clock past 5s backoff so attempt 2 succeeds
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                while (attempts.get() < 1 && System.nanoTime() < deadline) Thread.sleep(20);
                assertTrue(attempts.get() >= 1);

                blade.advance(java.time.Duration.ofSeconds(10));
                deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                while (receivedData.isEmpty() && System.nanoTime() < deadline) Thread.sleep(20);

                assertEquals(1, receivedData.size(), "Expected delivery after retry");
                String raw = receivedData.getFirst();
                assertTrue(raw.contains("To: bob@example.com"), raw);
                assertTrue(raw.contains("multipart/alternative"), raw);
                assertTrue(raw.contains("text/plain"), raw);
                assertTrue(raw.contains("text/html"), raw);

                // DB row should now be SENT
                deadline = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
                String state = "";
                while (!"SENT".equals(state) && System.nanoTime() < deadline) {
                    try (var conn = DriverManager.getConnection(db.jdbc());
                         var st = conn.createStatement();
                         var rs = st.executeQuery("select state from blade_mail limit 1")) {
                        if (rs.next()) state = rs.getString(1);
                    }
                    if (!"SENT".equals(state)) Thread.sleep(20);
                }
                assertEquals("SENT", state);
            } finally {
                db.drop();
                smtp.close();
                serverThread.interrupt();
            }
        }
    }

    @Test
    void smtpDeliveryUsesMailFromEnvWhenSmtpUrlOmitsFromParam() throws Exception {
        var receivedData = new CopyOnWriteArrayList<String>();
        try (var smtp = new ServerSocket(0)) {
            Thread serverThread = Thread.ofVirtual().start(() -> serveSmtpOnce(smtp, null, receivedData));
            var db = Server.make().env(Map.of(
                    "SMTP_URL", "smtp://127.0.0.1:" + smtp.getLocalPort(),
                    "MAIL_FROM", "Blade App <hello@blade.test>"));
            try (var blade = db.run(new MailApp())) {
                var ann = blade.signIn("Ann");
                blade.as(ann).call(MailApp::invite, "bob@example.com", "Acme", "https://desk.example/join", false);
                waitUntil(() -> !receivedData.isEmpty());
                String raw = receivedData.getFirst();
                assertTrue(raw.contains("From: Blade App <hello@blade.test>") || raw.contains("hello@blade.test"),
                        "Expected MAIL_FROM to be used as SMTP From header, got:\n" + raw);
            } finally {
                db.drop();
                smtp.close();
                serverThread.interrupt();
            }
        }
    }

    @Test
    void sentMailAndOldErrorsAreForgotten() throws Exception {
        var db = Server.make();
        try (var blade = db.run(new MailApp())) {
            db.sql("""
                    insert into blade_mail(recipient, subject, plain_body, html_body, state, created_at) values
                        ('old@example.com', 's', 'p', 'h', 'SENT', now() - interval '8 days'), ('new@example.com', 's', 'p', 'h', 'SENT', now());
                    insert into blade_error(message, made_at) values ('old', now() - interval '31 days'), ('new', now())""");
            var deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
            var left = "";
            while (!left.equals("new@example.com new") && System.nanoTime() < deadline) {
                try (var conn = DriverManager.getConnection(db.jdbc()); var st = conn.createStatement(); var rs = st.executeQuery(
                        "select (select string_agg(recipient, ',') from blade_mail) || ' ' || (select string_agg(message, ',') from blade_error)")) {
                    rs.next();
                    left = rs.getString(1);
                }
                Thread.sleep(200);
            }
            assertEquals("new@example.com new", left);
        } finally {
            db.drop();
        }
    }

    @Test
    void angusMailRejectsCertificateHostnameMismatchAndAcceptsMatchingCert(@TempDir Path temp) throws Exception {
        var wrongStore = generateSelfSignedKeystore(temp.resolve("wrong.p12"), "wrong.example", "dns:wrong.example");
        var rightStore = generateSelfSignedKeystore(temp.resolve("right.p12"), "localhost", "dns:localhost");

        // Trust BOTH certs so only server hostname verification separates them.
        var clientSsl = trustContext(wrongStore, rightStore);

        // 1) SMTPS with trusted wrong-domain certificate MUST fail hostname check
        var wrongServerSsl = serverSslContext(wrongStore);
        try (SSLServerSocket smtps = (SSLServerSocket) wrongServerSsl.getServerSocketFactory().createServerSocket(0)) {
            Thread t = Thread.ofVirtual().start(() -> serveSmtpOnce(smtps, null, new CopyOnWriteArrayList<>()));
            var err = assertThrows(MessagingException.class, () -> Mailer.deliverSmtp(
                    "smtps://localhost:" + smtps.getLocalPort() + "?from=noreply@desk.example",
                    "bob@example.com", "TLS check", "plain", "<p>html</p>", true, clientSsl.getSocketFactory()));
            assertTrue(hasTlsFailureCause(err), "Expected TLS hostname failure, got: " + describeChain(err));
            t.interrupt();
        }

        // 2) STARTTLS with trusted wrong-domain certificate MUST also fail hostname check
        try (var smtp = new ServerSocket(0)) {
            Thread t = Thread.ofVirtual().start(() -> serveSmtpOnce(smtp, wrongServerSsl, new CopyOnWriteArrayList<>()));
            var err = assertThrows(MessagingException.class, () -> Mailer.deliverSmtp(
                    "smtp://localhost:" + smtp.getLocalPort() + "?from=noreply@desk.example&tls=required",
                    "bob@example.com", "STARTTLS check", "plain", "<p>html</p>", false, clientSsl.getSocketFactory()));
            assertTrue(hasTlsFailureCause(err), "Expected STARTTLS hostname failure, got: " + describeChain(err));
            t.interrupt();
        }

        // 3) SMTPS with matching localhost certificate MUST succeed
        var rightServerSsl = serverSslContext(rightStore);
        var received = new CopyOnWriteArrayList<String>();
        try (SSLServerSocket smtps = (SSLServerSocket) rightServerSsl.getServerSocketFactory().createServerSocket(0)) {
            Thread t = Thread.ofVirtual().start(() -> serveSmtpOnce(smtps, null, received));
            Mailer.deliverSmtp(
                    "smtps://localhost:" + smtps.getLocalPort() + "?from=noreply@desk.example",
                    "bob@example.com", "TLS ok", "hello tls", "<p>hello tls</p>", true, clientSsl.getSocketFactory());
            t.join(5000);
            assertEquals(1, received.size(), "Expected SMTPS mail delivery");
            assertTrue(received.getFirst().contains("To: bob@example.com"), received.getFirst());
        }
    }

    @Test
    void angusMailRefusesSilentDowngradeToPlaintextWhenTlsIsRequired() throws Exception {
        var sawAuthOrMailFrom = new AtomicBoolean(false);
        try (var smtp = new ServerSocket(0)) {
            Thread t = Thread.ofVirtual().start(() -> {
                while (!smtp.isClosed()) {
                    try (Socket s = smtp.accept();
                         var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                         var out = new PrintWriter(s.getOutputStream(), true, StandardCharsets.UTF_8)) {
                        out.print("220 stripped.smtp ESMTP\r\n");
                        out.flush();
                        String line;
                        while ((line = in.readLine()) != null) {
                            if (line.startsWith("EHLO")) {
                                // Intentionally omit STARTTLS to simulate downgrade attack
                                out.print("250-stripped.smtp\r\n250 AUTH PLAIN\r\n");
                            } else if (line.startsWith("AUTH") || line.startsWith("MAIL FROM")) {
                                sawAuthOrMailFrom.set(true);
                                out.print("250 OK\r\n");
                            } else if (line.equals("QUIT")) {
                                out.print("221 Bye\r\n");
                                out.flush();
                                break;
                            } else {
                                out.print("250 OK\r\n");
                            }
                            out.flush();
                        }
                    } catch (Exception ignored) {
                    }
                }
            });

            // online=true must require STARTTLS even on loopback
            assertThrows(MessagingException.class, () -> Mailer.deliverSmtp(
                    "smtp://127.0.0.1:" + smtp.getLocalPort() + "?from=noreply@desk.example",
                    "bob@example.com", "No downgrade", "body", "<p>body</p>", true, null));
            // credentials must require STARTTLS even when online=false
            assertThrows(MessagingException.class, () -> Mailer.deliverSmtp(
                    "smtp://alice:supersecret@127.0.0.1:" + smtp.getLocalPort() + "?from=noreply@desk.example",
                    "bob@example.com", "No cleartext auth", "body", "<p>body</p>", false, null));
            assertFalse(sawAuthOrMailFrom.get(), "Credentials or MAIL FROM must never be sent when STARTTLS is missing");
            t.interrupt();
        }
    }

    @Test
    void resendHttpChannelDeliversRetriesOn429And500AndRedactsKeyOn4xx() throws Exception {
        var secretKey = "re_test_super_secret_key_987654";
        var calls = new AtomicInteger();
        var authHeaders = new CopyOnWriteArrayList<String>();
        var payloads = new CopyOnWriteArrayList<Map<String, Object>>();
        var paths = new CopyOnWriteArrayList<String>();
        var mode = new AtomicInteger(0); // 0 = retry test (429 -> 500 -> 200), 1 = 422 echoing secret

        var mockResend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockResend.createContext("/", ex -> {
            try {
                paths.add(ex.getRequestURI().getPath());
                authHeaders.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
                var body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                payloads.add(TestSupport.Json.asObject(TestSupport.Json.parse(body)));
                int n = calls.incrementAndGet();
                byte[] resp;
                int status;
                if (mode.get() == 0) {
                    if (n == 1) {
                        status = 429;
                        resp = ("{\"message\":\"Rate limited for " + secretKey + "\"}").getBytes(StandardCharsets.UTF_8);
                    } else if (n == 2) {
                        status = 500;
                        resp = "{\"message\":\"Internal error\"}".getBytes(StandardCharsets.UTF_8);
                    } else {
                        status = 200;
                        resp = "{\"id\":\"em_123\"}".getBytes(StandardCharsets.UTF_8);
                    }
                } else {
                    status = 422;
                    resp = ("{\"message\":\"Rejected key " + secretKey + "\"}").getBytes(StandardCharsets.UTF_8);
                }
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(status, resp.length);
                ex.getResponseBody().write(resp);
            } finally {
                ex.close();
            }
        });
        mockResend.start();
        var baseUrl = "http://127.0.0.1:" + mockResend.getAddress().getPort();
        var db = Server.make().env(Map.of(
                "RESEND_API_KEY", secretKey,
                "RESEND_API_URL", baseUrl,
                "MAIL_FROM", "Blade <noreply@blade.test>"));
        try (var blade = db.run(new MailApp())) {
            var ann = blade.signIn("Ann");
            blade.as(ann).call(MailApp::invite, "bob@example.com", "Acme", "https://desk.example/join", false);

            // Attempt 1 -> 429 (verify secret redacted in last_error)
            waitUntil(() -> calls.get() >= 1);
            waitUntil(() -> !readMailColumn(db.jdbc(), "last_error", "bob@example.com").isEmpty());
            var err1 = readMailColumn(db.jdbc(), "last_error", "bob@example.com");
            assertFalse(err1.contains(secretKey), "Retryable error must never leak RESEND_API_KEY: " + err1);
            assertTrue(err1.contains("429"), err1);

            // Advance past 5s backoff -> attempt 2 (500)
            blade.advance(java.time.Duration.ofSeconds(10));
            waitUntil(() -> calls.get() >= 2);
            waitUntil(() -> readMailColumn(db.jdbc(), "last_error", "bob@example.com").contains("500"));

            // Advance past 25s backoff -> attempt 3 (200)
            blade.advance(java.time.Duration.ofSeconds(30));
            waitUntil(() -> "SENT".equals(readMailColumn(db.jdbc(), "state", "bob@example.com")));

            assertEquals("/emails", paths.getFirst());
            assertEquals("Bearer " + secretKey, authHeaders.getFirst());
            var sent = payloads.getLast();
            assertEquals("Blade <noreply@blade.test>", sent.get("from"));
            assertEquals(List.of("bob@example.com"), TestSupport.Json.asArray(sent.get("to")));
            assertEquals("You are invited", sent.get("subject"));
            assertTrue(TestSupport.Json.asString(sent.get("html")).contains("<strong>Acme</strong>"));
            assertTrue(TestSupport.Json.asString(sent.get("text")).contains("Welcome to Acme!"));

            // Permanent 4xx -> marks FAILED, no infinite retry, and redacts secret
            mode.set(1);
            int callsBefore4xx = calls.get();
            blade.as(ann).call(MailApp::invite, "carol@example.com", "Acme", "https://desk.example/join", false);
            waitUntil(() -> "FAILED".equals(readMailColumn(db.jdbc(), "state", "carol@example.com")));
            var err4xx = readMailColumn(db.jdbc(), "last_error", "carol@example.com");
            assertTrue(err4xx.contains("422"), err4xx);
            assertFalse(err4xx.contains(secretKey), "4xx error must never leak RESEND_API_KEY: " + err4xx);
            assertEquals(callsBefore4xx + 1, calls.get());
        } finally {
            db.drop();
            mockResend.stop(0);
        }
    }

    @Test
    void onlineServerWithResendApiKeyDoesNotFlagMissingSmtpUrl() throws Exception {
        var db = Server.make().online().withoutAutoAdmin().env(Map.of("RESEND_API_KEY", "re_online_key_123"));
        try (var blade = db.run(new MailApp())) {
            String firstAdmin = Server.firstAdminToken(blade).orElseThrow();
            var setupBody = "{\"token\":\"" + firstAdmin + "\",\"name\":\"Admin\",\"email\":\"admin@test.example\",\"password\":\"super-secret-pw1\"}";
            var setupRes = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/setup HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + setupBody.length()
                            + "\r\nConnection: close\r\n\r\n" + setupBody);
            assertEquals(200, setupRes.status, setupRes.body());
            String cookie = setupRes.header("set-cookie").split(";", 2)[0];

            var settingsRes = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/settings HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, settingsRes.status);
            var groups = TestSupport.Json.asArray(settingsRes.jsonObject().get("settings"));
            var bladeGroup = groups.stream().map(TestSupport.Json::asObject)
                    .filter(g -> "blade".equals(g.get("name"))).findFirst().orElseThrow();
            assertFalse(TestSupport.Json.asArray(bladeGroup.get("missing")).contains("smtpUrl"), bladeGroup.toString());
        } finally {
            db.drop();
        }
    }

    @Test
    void genericMailApiChannelSendsBearerAndClearsKeyWhenUrlChangesInSettings() throws Exception {
        var receivedAuth = new CopyOnWriteArrayList<String>();
        var receivedPayloads = new CopyOnWriteArrayList<Map<String, Object>>();
        var mockApi1 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockApi1.createContext("/send", ex -> {
            try {
                var auth = ex.getRequestHeaders().getFirst("Authorization");
                receivedAuth.add(auth == null ? "" : auth);
                var body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                receivedPayloads.add(TestSupport.Json.asObject(TestSupport.Json.parse(body)));
                byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, resp.length);
                ex.getResponseBody().write(resp);
            } finally {
                ex.close();
            }
        });
        mockApi1.start();

        var receivedAuth2 = new CopyOnWriteArrayList<String>();
        var mockApi2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockApi2.createContext("/send2", ex -> {
            try {
                var auth = ex.getRequestHeaders().getFirst("Authorization");
                receivedAuth2.add(auth == null ? "" : auth);
                byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, resp.length);
                ex.getResponseBody().write(resp);
            } finally {
                ex.close();
            }
        });
        mockApi2.start();

        var url1 = "http://127.0.0.1:" + mockApi1.getAddress().getPort() + "/send";
        var url2 = "http://127.0.0.1:" + mockApi2.getAddress().getPort() + "/send2";
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new MailApp())) {
            var signupBody = "{\"name\":\"Admin\",\"email\":\"admin@test.example\",\"password\":\"super-secret-pw1\"}";
            var signup = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/signup HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + signupBody.length()
                            + "\r\nConnection: close\r\n\r\n" + signupBody);
            assertEquals(200, signup.status, signup.body());
            var cookie = signup.header("set-cookie").split(";", 2)[0];
            var token = TestSupport.Json.asString(signup.jsonObject().get("token"));

            // Configure mailApiUrl + mailApiKey on /blade settings
            var save1Body = "{\"version\":0,\"values\":{\"mailApiUrl\":\"" + url1 + "\",\"mailApiKey\":\"cf_worker_secret_1\"}}";
            var save1 = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/settings/blade HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nSec-Fetch-Site: same-origin"
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + save1Body.length()
                            + "\r\nConnection: close\r\n\r\n" + save1Body);
            assertEquals(200, save1.status, save1.body());

            blade.as(token).call(MailApp::invite, "alice@example.com", "CloudTeam", "https://desk.example/join", false);
            waitUntil(() -> "SENT".equals(readMailColumn(db.jdbc(), "state", "alice@example.com")));
            assertEquals(List.of("Bearer cf_worker_secret_1"), receivedAuth);
            var payload = receivedPayloads.getFirst();
            assertEquals("alice@example.com", payload.get("to"));
            assertEquals("You are invited", payload.get("subject"));
            assertTrue(TestSupport.Json.asString(payload.get("from")).contains("@"));
            assertTrue(TestSupport.Json.asString(payload.get("html")).contains("CloudTeam"));
            assertTrue(TestSupport.Json.asString(payload.get("text")).contains("CloudTeam"));

            // Contract 21: changing mailApiUrl without submitting a new mailApiKey MUST clear old mailApiKey!
            var save2Body = "{\"version\":1,\"values\":{\"mailApiUrl\":\"" + url2 + "\",\"mailApiKey\":\"\"}}";
            var save2 = TestSupport.rawExchange(blade.port(),
                    "POST /api/blade/settings/blade HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nCookie: " + cookie + "\r\nSec-Fetch-Site: same-origin"
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + save2Body.length()
                            + "\r\nConnection: close\r\n\r\n" + save2Body);
            assertEquals(200, save2.status, save2.body());

            blade.as(token).call(MailApp::invite, "dave@example.com", "CloudTeam", "https://desk.example/join", false);
            waitUntil(() -> "SENT".equals(readMailColumn(db.jdbc(), "state", "dave@example.com")));
            assertEquals(List.of(""), receivedAuth2, "Old mailApiKey must NOT be sent to the new mailApiUrl");
        } finally {
            db.drop();
            mockApi1.stop(0);
            mockApi2.stop(0);
        }
    }

    @Test
    void mailChannelPriorityPrefersResendThenMailApiUrlOverSmtp() throws Exception {
        var resendHits = new AtomicInteger();
        var mailApiHits = new AtomicInteger();
        var smtpHits = new AtomicInteger();

        var resendServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        resendServer.createContext("/emails", ex -> {
            resendHits.incrementAndGet();
            ex.sendResponseHeaders(200, 2);
            ex.getResponseBody().write("{}".getBytes(StandardCharsets.UTF_8));
            ex.close();
        });
        resendServer.start();

        var mailApiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mailApiServer.createContext("/send", ex -> {
            mailApiHits.incrementAndGet();
            ex.sendResponseHeaders(200, 2);
            ex.getResponseBody().write("{}".getBytes(StandardCharsets.UTF_8));
            ex.close();
        });
        mailApiServer.start();

        try (var smtp = new ServerSocket(0)) {
            Thread smtpThread = Thread.ofVirtual().start(() -> {
                while (!smtp.isClosed()) {
                    try (Socket s = smtp.accept()) {
                        smtpHits.incrementAndGet();
                    } catch (Exception ignored) {
                    }
                }
            });

            // 1) RESEND_API_KEY + MAIL_API_URL + SMTP_URL -> Resend wins
            var db1 = Server.make().env(Map.of(
                    "RESEND_API_KEY", "re_priority_key",
                    "RESEND_API_URL", "http://127.0.0.1:" + resendServer.getAddress().getPort(),
                    "MAIL_API_URL", "http://127.0.0.1:" + mailApiServer.getAddress().getPort() + "/send",
                    "SMTP_URL", "smtp://127.0.0.1:" + smtp.getLocalPort()));
            try (var blade = db1.run(new MailApp())) {
                var u = blade.signIn("Ann");
                blade.as(u).call(MailApp::invite, "one@example.com", "Team", "https://desk.example/join", false);
                waitUntil(() -> "SENT".equals(readMailColumn(db1.jdbc(), "state", "one@example.com")));
                assertEquals(1, resendHits.get());
                assertEquals(0, mailApiHits.get());
                assertEquals(0, smtpHits.get());
            } finally {
                db1.drop();
            }

            // 2) MAIL_API_URL + SMTP_URL (no RESEND_API_KEY) -> MAIL_API_URL wins
            var db2 = Server.make().env(Map.of(
                    "MAIL_API_URL", "http://127.0.0.1:" + mailApiServer.getAddress().getPort() + "/send",
                    "SMTP_URL", "smtp://127.0.0.1:" + smtp.getLocalPort()));
            try (var blade = db2.run(new MailApp())) {
                var u = blade.signIn("Ann");
                blade.as(u).call(MailApp::invite, "two@example.com", "Team", "https://desk.example/join", false);
                waitUntil(() -> "SENT".equals(readMailColumn(db2.jdbc(), "state", "two@example.com")));
                assertEquals(1, resendHits.get());
                assertEquals(1, mailApiHits.get());
                assertEquals(0, smtpHits.get());
            } finally {
                db2.drop();
            }
            smtp.close();
            smtpThread.interrupt();
        } finally {
            resendServer.stop(0);
            mailApiServer.stop(0);
        }
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(20);
        assertTrue(condition.getAsBoolean(), "Condition not met within 10s");
    }

    private static String readMailColumn(String jdbc, String column, String recipient) {
        try (var conn = DriverManager.getConnection(jdbc);
             var ps = conn.prepareStatement("select coalesce(" + column + ", '') from blade_mail where recipient = ? order by id desc limit 1")) {
            ps.setString(1, recipient);
            try (var rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : "";
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Path generateSelfSignedKeystore(Path path, String cn, String san) throws Exception {
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        var proc = new ProcessBuilder(keytool,
                "-genkeypair", "-alias", "smtp",
                "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=" + cn,
                "-ext", "SAN=" + san,
                "-validity", "30",
                "-storetype", "PKCS12",
                "-keystore", path.toString(),
                "-storepass", "changeit",
                "-keypass", "changeit")
                .redirectErrorStream(true)
                .start();
        String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, proc.waitFor(), "keytool failed: " + output);
        return path;
    }

    private static SSLContext serverSslContext(Path keystorePath) throws Exception {
        var ks = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(keystorePath)) {
            ks.load(in, "changeit".toCharArray());
        }
        var kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, "changeit".toCharArray());
        var ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    private static SSLContext trustContext(Path... keystorePaths) throws Exception {
        var trustStore = KeyStore.getInstance("PKCS12");
        trustStore.load(null, null);
        int idx = 0;
        for (var path : keystorePaths) {
            var ks = KeyStore.getInstance("PKCS12");
            try (var in = Files.newInputStream(path)) {
                ks.load(in, "changeit".toCharArray());
            }
            trustStore.setCertificateEntry("cert-" + (idx++), ks.getCertificate("smtp"));
        }
        var tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trustStore);
        var ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tmf.getTrustManagers(), null);
        return ctx;
    }

    private static void serveSmtpOnce(ServerSocket server, SSLContext startTlsContext, CopyOnWriteArrayList<String> received) {
        while (!server.isClosed()) {
            try (Socket raw = server.accept()) {
                Socket active = raw;
                var in = new BufferedReader(new InputStreamReader(active.getInputStream(), StandardCharsets.UTF_8));
                var out = new PrintWriter(active.getOutputStream(), true, StandardCharsets.UTF_8);
                out.print("220 tls.smtp ESMTP\r\n");
                out.flush();
                String line;
                boolean inData = false;
                var buf = new StringBuilder();
                while ((line = in.readLine()) != null) {
                    if (inData) {
                        if (line.equals(".")) {
                            inData = false;
                            received.add(buf.toString());
                            out.print("250 OK\r\n");
                            out.flush();
                        } else {
                            buf.append(line).append('\n');
                        }
                        continue;
                    }
                    if (line.startsWith("EHLO")) {
                        if (startTlsContext != null && !(active instanceof SSLSocket)) {
                            out.print("250-tls.smtp\r\n250 STARTTLS\r\n");
                        } else {
                            out.print("250-tls.smtp\r\n250 OK\r\n");
                        }
                    } else if (line.equals("STARTTLS") && startTlsContext != null) {
                        out.print("220 Ready to start TLS\r\n");
                        out.flush();
                        SSLSocket tls = (SSLSocket) startTlsContext.getSocketFactory()
                                .createSocket(active, active.getInetAddress().getHostAddress(), active.getPort(), true);
                        tls.setUseClientMode(false);
                        tls.startHandshake();
                        active = tls;
                        in = new BufferedReader(new InputStreamReader(active.getInputStream(), StandardCharsets.UTF_8));
                        out = new PrintWriter(active.getOutputStream(), true, StandardCharsets.UTF_8);
                        continue;
                    } else if (line.startsWith("MAIL FROM") || line.startsWith("RCPT TO")) {
                        out.print("250 OK\r\n");
                    } else if (line.equals("DATA")) {
                        inData = true;
                        out.print("354 Go ahead\r\n");
                    } else if (line.equals("QUIT")) {
                        out.print("221 Bye\r\n");
                        out.flush();
                        return;
                    } else {
                        out.print("250 OK\r\n");
                    }
                    out.flush();
                }
            } catch (Exception ignored) {
                if (server.isClosed()) return;
            }
        }
    }

    private static boolean hasTlsFailureCause(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof javax.net.ssl.SSLException || cur instanceof java.security.cert.CertificateException) {
                return true;
            }
            if (cur.getMessage() != null && (cur.getMessage().toLowerCase().contains("hostname")
                    || cur.getMessage().toLowerCase().contains("name")
                    || cur.getMessage().toLowerCase().contains("identity")
                    || cur.getMessage().toLowerCase().contains("certificate"))) {
                return true;
            }
        }
        return false;
    }

    private static String describeChain(Throwable t) {
        var sb = new StringBuilder();
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (!sb.isEmpty()) sb.append(" -> ");
            sb.append(cur.getClass().getName()).append(": ").append(cur.getMessage());
        }
        return sb.toString();
    }
}
