package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Login;
import dev.bladejava.Mail;
import dev.bladejava.OnSignUp;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.User;
import dev.bladejava.internal.boot.Server;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OnSignUpHookTest {

    private static final String SCHEMA = """
            create table wallet(
                owner bigint primary key references blade_user on delete cascade,
                credits int not null
            );
            """;

    static class WalletApp {
        @Read
        int balance(User me) {
            return Db.one(Integer.class, "select credits from wallet where owner = ?", me.id());
        }

        @Read(EVERYONE)
        long walletCount() {
            return Db.one(Long.class, "select count(*) from wallet");
        }
    }

    static class WelcomeBonusHook implements OnSignUp {
        @Override
        public void onSignUp(User user) {
            Db.run("insert into wallet(owner, credits) values(?, ?)", user.id(), 100);
            if (!user.email().isEmpty()) {
                Mail.send(user.email(), "Welcome", "Hello %s, you received 100 credits.", user.name());
            }
        }
    }

    static class RejectingHook implements OnSignUp {
        @Override
        public void onSignUp(User user) {
            Db.run("insert into wallet(owner, credits) values(?, ?)", user.id(), 100);
            if (user.name().equals("FailMe")) {
                throw new Problem("Sign-up bonus policy refused this account");
            }
        }
    }

    static class NetworkCallHook implements OnSignUp {
        @Override
        public void onSignUp(User user) {
            HttpClient.newHttpClient();
        }
    }

    static class SmsLogin implements Login {
        @Override
        public Person person(Request request) {
            var id = request.body().strip();
            return new Person(id, "SmsUser-" + id);
        }
    }

    private static TestSupport.RawResponse post(int port, String path, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        var head = ("POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return TestSupport.rawExchange(port, all);
    }

    private static TestSupport.RawResponse get(int port, String bearer, String path) throws Exception {
        var sb = new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (bearer != null) sb.append("Authorization: Bearer ").append(bearer).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    @Test
    void onSignUpGrantsCreditsAndWelcomeMailForPasswordAndFirstExternalLoginOnly() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new WalletApp(), new WelcomeBonusHook(), new SmsLogin())) {
            // 1. Email/password signup atomically creates user, wallet credits, and queued mail
            var res = post(blade.port(), "/api/blade/signup",
                    "{\"name\":\"Alice\",\"email\":\"alice@hook.test\",\"password\":\"password-12345\"}");
            assertEquals(200, res.status, res.body());
            var token = TestSupport.Json.asString(res.jsonObject().get("token"));
            assertEquals("100", get(blade.port(), token, "/api/walletApp/balance").body());

            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select count(*) from blade_mail where recipient = 'alice@hook.test' and subject = 'Welcome'")) {
                rs.next();
                assertEquals(1L, rs.getLong(1));
            }

            // 2. First-time external Login creates user and triggers OnSignUp
            var ext1 = post(blade.port(), "/api/blade/login/smslogin", "ext-42");
            assertEquals(200, ext1.status, ext1.body());
            var extToken = TestSupport.Json.asString(ext1.jsonObject().get("token"));
            assertEquals("100", get(blade.port(), extToken, "/api/walletApp/balance").body());

            // 3. Returning external Login does NOT re-trigger OnSignUp (would hit PK violation if called again)
            var ext2 = post(blade.port(), "/api/blade/login/smslogin", "ext-42");
            assertEquals(200, ext2.status, ext2.body());
            assertEquals("2", get(blade.port(), null, "/api/walletApp/walletCount").body());
        } finally {
            db.drop();
        }
    }

    @Test
    void onSignUpFailureRollsBackUserAccountAndWritesAtomically() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new WalletApp(), new RejectingHook())) {
            var failed = post(blade.port(), "/api/blade/signup",
                    "{\"name\":\"FailMe\",\"email\":\"rollback@hook.test\",\"password\":\"password-12345\"}");
            assertEquals(400, failed.status, failed.body());

            // Both blade_user and wallet must be rolled back completely
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement()) {
                try (var rs = st.executeQuery("select count(*) from blade_user where email = 'rollback@hook.test'")) {
                    rs.next();
                    assertEquals(0L, rs.getLong(1), "User account must be rolled back when OnSignUp throws");
                }
                try (var rs = st.executeQuery("select count(*) from wallet")) {
                    rs.next();
                    assertEquals(0L, rs.getLong(1), "Wallet insert must be rolled back when OnSignUp throws");
                }
            }

            // Same email can still sign up when hook succeeds
            var ok = post(blade.port(), "/api/blade/signup",
                    "{\"name\":\"PassMe\",\"email\":\"rollback@hook.test\",\"password\":\"password-12345\"}");
            assertEquals(200, ok.status, ok.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void rulesRefuseNetworkCallsInsideOnSignUpHook() {
        var db = Server.make(SCHEMA);
        try {
            var error = assertThrows(IllegalStateException.class, () -> {
                try (var ignored = db.run(new WalletApp(), new NetworkCallHook())) {
                    // should fail at startup
                }
            });
            assertTrue(error.getMessage().contains("HttpClient") && error.getMessage().contains("transaction"),
                    error.getMessage());
        } finally {
            db.drop();
        }
    }
}
