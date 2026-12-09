package dev.bladejava.internal.data;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;

/** A database for one test, with a clock that can be moved. */
public record Scratch(String server, String name) {
    /** Found before the now() of Postgres, also by the program's own SQL. */
    private static final String CLOCK = """
            create schema blade_clock;
            create table blade_clock.ahead(time interval not null);
            insert into blade_clock.ahead values('0');
            create function blade_clock.now() returns timestamptz stable language sql
                as 'select pg_catalog.now() + time from blade_clock.ahead';
            """;

    public static Scratch make(String server) {
        if (server == null) throw new IllegalStateException("DATABASE_URL is not set. `blade check` brings a database; elsewhere set postgres://user:password@host:5432/name");
        var scratch = new Scratch(server, "blade_test_" + UUID.randomUUID().toString().replace("-", ""));
        execute(server, "create database " + scratch.name);
        execute(scratch.url(), CLOCK);
        execute(scratch.url(), "alter database " + scratch.name + " set search_path = blade_clock, public, pg_catalog");
        return scratch;
    }

    /** The same address with another database. */
    public String url() {
        return server.replaceFirst("(//[^/?]*)(/[^?]*)?", "$1/" + name);
    }

    public void drop() {
        execute(server, "drop database if exists " + name + " with (force)");
    }

    public static void execute(String url, String sql) {
        try (var connection = DriverManager.getConnection(Database.jdbc(url))) {
            Database.execute(connection, sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot use the database server of DATABASE_URL: " + e.getMessage(), e);
        }
    }

    // ---- In the database of a running test

    public static int advance(Duration time) {
        return Sql.run("update blade_clock.ahead set time = time + ?::interval", time.toString());
    }

    public static int answer(boolean yes) {
        int answered = Sql.run("""
                with job as (select id, position from blade_job where state = 'ASKING' order by id limit 1),
                step as (update blade_step s set state = 'DONE', result = ? from job where s.job = job.id and s.position = job.position returning s.job)
                update blade_job set state = 'WORKING', reason = null, alert_at = null, wake_at = now() from step where id = step.job""",
                String.valueOf(yes));
        if (answered == 0) throw new IllegalStateException("No job is asking anything");
        return answered;
    }

    public static boolean isAtRest() {
        return Sql.list(boolean.class, """
                select not exists (select from blade_job where state = 'WORKING' or wake_at <= now())
                    and not exists (select from blade_at where due <= now())""").getFirst();
    }
}
