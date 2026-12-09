package dev.bladejava.test;

import dev.bladejava.internal.boot.Server;
import dev.bladejava.test.appalpha.AlphaApp;
import dev.bladejava.test.appbeta.BetaApp;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies Postgres schema collision protection across distinct Blade programs. */
class SchemaCollisionTest {

    @Test
    void differentProgramCannotShareSchemaWhileSameProgramAndSeparateSchemasSucceed() throws Exception {
        var db = Server.make("create table alpha_item(id int)");
        try {
            // 1. Alpha starts cleanly and records program_name = 'appalpha' in blade_meta.
            try (var alpha1 = db.run(new AlphaApp())) {
                assertEquals("\"alpha\"", TestSupport.get(alpha1.port(), "/api/alphaApp/who").body());

                // 2. Second instance of the same program shares the schema cleanly.
                try (var alpha2 = Server.on(db.url()).changes("create table alpha_item(id int)").run(new AlphaApp())) {
                    assertEquals("\"alpha\"", TestSupport.get(alpha2.port(), "/api/alphaApp/who").body());
                }

                // 3. Counter-proof: different program 'appbeta' is refused on the same schema, even with identical/empty migrations.
                var collision = assertThrows(IllegalStateException.class,
                        () -> Server.on(db.url()).run(new BetaApp()).close());
                assertTrue(collision.getMessage().contains("appalpha"), collision.getMessage());
                assertTrue(collision.getMessage().contains("appbeta"), collision.getMessage());
                assertTrue(collision.getMessage().contains("schema"), collision.getMessage());
            }

            // 4. Same program upgrading with a new migration succeeds.
            try (var upgraded = db.changes("create table alpha_item(id int)", "alter table alpha_item add note text").run(new AlphaApp())) {
                assertEquals("\"alpha\"", TestSupport.get(upgraded.port(), "/api/alphaApp/who").body());
            }

            // 5. Different program succeeds on the same Postgres database when given its own schema.
            db.sql("create schema appbeta");
            String sep = db.url().contains("?") ? "&" : "?";
            try (var beta = Server.on(db.url() + sep + "currentSchema=appbeta").run(new BetaApp())) {
                assertEquals("\"beta\"", TestSupport.get(beta.port(), "/api/betaApp/who").body());
            }
        } finally {
            db.drop();
        }
    }
}
