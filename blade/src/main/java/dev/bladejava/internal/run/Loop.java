package dev.bladejava.internal.run;

import dev.bladejava.Write;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Query;
import dev.bladejava.internal.data.RateLimiter;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.data.Tables;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Alerts;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;

import java.lang.System.Logger.Level;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Says every five seconds that this server is alive, and takes what is due: jobs that woke up, jobs of dead servers,
 * actions that run at a time, and alerts. One thread, with a connection that nobody else uses.
 */
public final class Loop {
    public static final int DEFAULT_JOB_RETENTION_DAYS = 30;
    public static final int MAX_JOB_RETENTION_DAYS = 36_500;
    private static final Duration REPORT = Duration.ofSeconds(5);
    private static final Duration FRESH = Duration.ofSeconds(10);
    private static final Duration DEAD = Duration.ofSeconds(20); // also in Tables.ALIVE
    private static final int MAX_CLAIMS = 100;
    private static final int MAX_RUNNING = 1000;

    /** Both clocks, because one stands still while the machine sleeps, and the other can be set back. */
    private record Moment(long nanos, long millis) {
        public static Moment now() {
            return new Moment(System.nanoTime(), System.currentTimeMillis());
        }

        public boolean isWithin(Duration time) {
            var now = now();
            return now.nanos - nanos < time.toNanos() && now.millis - millis < time.toMillis();
        }
    }

    private record Due(String action, Instant due) {}

    private record Alert(long id, String action, String state, String reason) {}

    private final Database database;
    private final Journal journal;
    private final Jobs jobs;
    private final Mailer mailer;
    private final SettingsStore settings;
    private final Map<String, Action> actions;
    private final UUID server;
    private final String build;
    private final Supplier<Optional<URI>> alertUrl;
    private final Logs.Config logsConfig;
    private final int jobRetentionDays;
    private final Semaphore wakes = new Semaphore(0);
    private final Set<String> runningAt = ConcurrentHashMap.newKeySet();
    private Map<Journal.Work, Moment> orphans = Map.of(); // used by the thread only
    private final Thread thread = Thread.ofPlatform().daemon().name("blade-loop").unstarted(this::run);
    private Connection connection; // used by the thread only, after start
    private volatile Optional<Moment> reported = Optional.empty();
    private volatile boolean superseded;
    private volatile boolean closing;

    Loop(Database database, Journal journal, Jobs jobs, Mailer mailer, SettingsStore settings, Map<String, Action> actions, UUID server, String build,
         Supplier<Optional<URI>> alertUrl, Logs.Config logsConfig, int jobRetentionDays) {
        this.database = database;
        this.journal = journal;
        this.jobs = jobs;
        this.mailer = mailer;
        this.settings = settings;
        this.actions = actions;
        this.server = server;
        this.build = build;
        this.alertUrl = alertUrl;
        this.logsConfig = logsConfig;
        this.jobRetentionDays = jobRetentionDays;
    }

    /** Whether other servers surely still count this one as alive. */
    public boolean isFresh() {
        return reported.filter(moment -> moment.isWithin(FRESH)).isPresent();
    }

    /** Whether newer code is running. Then this server takes no new jobs. */
    public boolean isSuperseded() {
        return superseded;
    }

    /** Looks at once for what is due. */
    public void wake() {
        wakes.release();
    }

    /** The loop knows what is due until its next report. This is for what became known since then. */
    public void wakeSoon(Instant time) {
        if (time.isBefore(Instant.now().plus(REPORT))) wake();
    }

    /** Reports once before it returns, so that newer versions see this one's SQL. */
    public void start(List<Query> queries) throws Exception {
        connection = database.connect();
        use(() -> {
            Sql.run("insert into blade_build(id, sql) values(?, ?) on conflict (id) do update set sql = excluded.sql", build, Query.print(queries));
            report();
            schedule();
            return null;
        });
        thread.start();
    }

    /** Stops taking work. The last report stays until leave. */
    public void stop() throws InterruptedException {
        closing = true;
        wake();
        thread.join(DEAD);
    }

    /** Hands over what is still running here, and is gone for the others. */
    public void leave() {
        try {
            if (connection == null || connection.isClosed()) connection = database.connect();
            use(() -> {
                Sql.run("update blade_job set owner = null, wake_at = now() where owner = ?", server);
                return Sql.run("delete from blade_server where id = ?", server);
            });
            connection.close();
        } catch (Exception e) {
            Logs.LOG.log(Level.WARNING, "Could not sign off. Other servers take over in " + DEAD.toSeconds() + " seconds.", e);
        }
    }

    private <T> T use(Callable<T> work) throws Exception {
        return ScopedValue.where(Logs.CONFIG, logsConfig)
                .where(Database.CURRENT, new Database.Transaction(database, connection, List.of())).call(work::call);
    }

    private void run() {
        boolean mayJudge = false; // others may be silent only because the database was away, so they get one more round
        while (!closing) {
            long pause = REPORT.toMillis();
            try {
                if (connection.isClosed()) connection = database.connect();
                boolean judge = mayJudge;
                pause = use(() -> look(judge));
                mayJudge = true;
            } catch (Exception e) {
                mayJudge = false;
                pause = 1000;
                Logs.LOG.log(Level.WARNING, "The database does not answer: " + e.getMessage());
                close(connection);
            }
            try {
                if (wakes.tryAcquire(pause, TimeUnit.MILLISECONDS)) wakes.drainPermits();
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static void close(Connection connection) {
        try {
            connection.close();
        } catch (SQLException e) {
            // It is gone.
        }
    }

    /** Returns how many milliseconds there is nothing to do. */
    private long look(boolean judge) {
        boolean wasSilent = reported.filter(moment -> moment.isWithin(DEAD)).isEmpty();
        report();
        if (closing) return 0;
        if (judge && !wasSilent) {
            takeFromTheDead();
            abandonOrphans();
            Journal.purgeDone(jobRetentionDays);
            Journal.forgetOld(Math.clamp(settings.bladeLong("jobDays", 90), 1, 36_500));
        }
        boolean more = false;
        if (!superseded && !closing) {
            runScheduled();
            journal.wakeListening();
            mailer.deliverDue();
            int most = Math.min(MAX_CLAIMS, Math.max(MAX_RUNNING, jobs.maxOutside()) - jobs.running());
            var claimed = most <= 0 ? List.<Journal.Work>of() : journal.claim(most, jobs.maxRunningForUser());
            claimed.forEach(jobs::execute);
            more = claimed.size() == MAX_CLAIMS;
        }
        alertUrl.get().ifPresent(this::alert);
        return more ? 0 : untilNext();
    }

    private void report() {
        var moment = Moment.now();
        superseded = Sql.list(boolean.class, """
                with mine as (
                    insert into blade_server(id, build, seen_at) values(?, ?, clock_timestamp())
                    on conflict (id) do update set seen_at = excluded.seen_at returning build)
                select exists (select from blade_server s join blade_build b on b.id = s.build
                    where b.number > (select number from blade_build where id = (select build from mine)) and\s"""
                + Tables.ALIVE + ")", server, build).getFirst();
        reported = Optional.of(moment);
    }

    private static void takeFromTheDead() {
        Sql.run("with dead as (delete from blade_server where not " + Tables.ALIVE + " returning id) "
                + "update blade_job set owner = null, wake_at = now() from dead where owner = dead.id");
        Sql.run("delete from blade_call where made_at < now() - interval '7 days'");
        Sql.run("delete from blade_message where said_at < now() - interval '30 days'");
        // Both hold people's addresses, sign-in links and pages, so they are kept only as long as they help to find a fault.
        Sql.run("delete from blade_mail where state <> 'PENDING' and created_at < now() - interval '7 days'");
        Sql.run("delete from blade_error where made_at < now() - interval '30 days'");
        RateLimiter.forgetOld();
        Users.forgetGuests();
    }

    /**
     * A job that is this server's in the database, but whose method ended without leaving it, would wait for nobody.
     * Only one held so for a whole report is left: one that starts here has its row a moment before it has its id.
     */
    private void abandonOrphans() {
        var held = journal.held();
        var running = jobs.runningIds();
        var seen = new HashMap<Journal.Work, Moment>();
        for (var work : held) {
            if (running.contains(work.id())) continue;
            var since = orphans.getOrDefault(work, Moment.now());
            if (since.isWithin(REPORT)) seen.put(work, since);
            else if (journal.abandon(work, Journal.Standing.stuck(Journal.Cure.RETRY,
                    "This server stopped running it without saying why. The log has the details. Try again."))) {
                Logs.LOG.log(Level.WARNING, "job {0} of {1} ran nowhere and is stuck now", String.valueOf(work.id()), work.action());
            }
        }
        orphans = seen;
    }

    private long untilNext() {
        long left;
        if (mailer.isConfigured()) {
            left = Sql.list(Long.class, """
                    select coalesce(ceil(extract(epoch from least(
                        (select min(wake_at) from blade_job where wake_at is not null),
                        (select min(due) from blade_at),
                        (select min(next_at) from blade_mail where state = 'PENDING')
                    ) - now()) * 1000), ?::bigint)::bigint""", REPORT.toMillis()).getFirst();
        } else {
            left = Sql.list(Long.class, """
                    select coalesce(ceil(extract(epoch from least(
                        (select min(wake_at) from blade_job where wake_at is not null),
                        (select min(due) from blade_at)
                    ) - now()) * 1000), ?::bigint)::bigint""", REPORT.toMillis()).getFirst();
        }
        return Math.clamp(left, 20, REPORT.toMillis()); // what is due and not for this server must not keep it busy
    }

    // ---- Actions that run at a time

    private void schedule() {
        for (var action : actions.values()) {
            action.at().ifPresent(cron -> Sql.run("""
                    insert into blade_at(action, cron, due) values(?, ?, ?)
                    on conflict (action) do update set cron = excluded.cron, due = excluded.due where blade_at.cron <> excluded.cron""",
                    action.name(), action.method().getAnnotation(Write.class).at(), cron.after(journal.now())));
        }
    }

    /** However many times were missed, it runs once. */
    private void runScheduled() {
        for (var due : Sql.list(Due.class, "select action, due from blade_at where due <= now()")) {
            var action = actions.get(due.action);
            if (action == null || action.at().isEmpty()) continue;
            var next = action.at().get().after(journal.now());
            if (action.isJob()) {
                Sql.run("""
                        with mine as (update blade_at set due = ? where action = ? and due = ? returning action)
                        insert into blade_job(action, key, input, state, wake_at) select action, ?, '{}', 'WORKING', now() from mine
                        on conflict do nothing""", next, due.action, due.due, "at " + due.due);
            } else if (runningAt.add(due.action)) {
                Thread.ofVirtual().name("blade-at").start(() -> runNow(action, due, next));
            }
        }
    }

    /** One transaction with its note that it ran. One that fails is told, and runs again at its next time. */
    private void runNow(Action action, Due due, Instant next) {
        var note = "update blade_at set due = ? where action = ? and due = ?";
        try {
            ScopedValue.where(Logs.CONFIG, logsConfig).call(() ->
                    database.write(action.name(), () -> Sql.run(note, next, due.action, due.due) == 1 ? action.run(new Object[0]) : ""));
        } catch (Throwable e) {
            if (Database.wasAway(e)) return; // the next look finds it still due
            Logs.failed(due.action + " at " + due.due, e);
            Alerts.sendAsync(alertUrl.get(), JsonCodec.object("action", due.action, "state", "failed",
                    "text", due.action + " failed at " + due.due + ". It runs again at " + next + "."));
            try {
                database.statement(() -> Sql.run(note, next, due.action, due.due));
            } catch (Exception again) {
                Logs.LOG.log(Level.WARNING, "Could not note that " + due.action + " failed", again);
            }
        } finally {
            runningAt.remove(due.action);
        }
    }

    // ---- Alerts

    /** Sent again every minute until it is taken, so that a job which waits for a person is never silent. */
    private void alert(URI url) {
        var alerts = Sql.list(Alert.class, """
                update blade_job set alert_at = now() + interval '1 minute'
                where id in (select id from blade_job where alert_at <= now() limit 20 for update skip locked)
                returning id, action, state, coalesce(reason, '') as reason""");
        for (var alert : alerts) {
            Thread.ofVirtual().name("blade-alert").start(() -> {
                boolean taken = Alerts.send(url, JsonCodec.object("job", alert.id, "action", alert.action, "state", alert.state.toLowerCase(Locale.ROOT),
                        "text", alert.action + ", job " + alert.id + ": " + alert.reason));
                if (!taken) return;
                try {
                    database.statement(() -> Sql.run("update blade_job set alert_at = null where id = ? and reason = ?", alert.id, alert.reason));
                } catch (Exception e) {
                    Logs.LOG.log(Level.WARNING, "An alert will be sent twice", e);
                }
            });
        }
    }
}
