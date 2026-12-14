package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Problems;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.User;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.Call;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * The record of every job and its steps. Each method is one statement, so it is whole without a transaction.
 * The program's own transactions read nothing here but the row of their job: what a serializable transaction reads,
 * others collide with.
 */
public final class Journal {
    public enum State {
        WORKING, ASKING, LISTENING, SLEEPING, UNSET, STUCK, DONE, FAILED;

        public boolean isOver() {
            return this == DONE || this == FAILED;
        }
    }

    /** What lets a stuck job go on. */
    public enum Cure { SAY_IF_IT_HAPPENED, RETRY, FITTING_CODE }

    /** A job that a server runs. The id is 0 until something is recorded. The claim proves that it is still this server's. */
    public record Work(long id, int claim, String action, String key, Optional<String> caller, String input, Optional<String> request) {
        public Optional<User> user() {
            return caller.map(Users::parse);
        }
    }

    public enum Kind { SAVE, RETRY, ONCE, ASK, HEAR, SLEEP, NOW, KEY }

    /** Open means begun: whether it happened is not known. */
    public enum StepState { OPEN, DONE, PROBLEM }

    /** The result is JSON when it is done, the message of a problem, and while an ask is open, when its time is up. */
    public record Step(int position, Kind kind, String name, String input, StepState state, Optional<String> result, int tries, Instant begunAt) {
        public boolean isSameWorkAs(Step other) {
            return kind == other.kind && name.equals(other.name) && input.equals(other.input);
        }

        public Step with(StepState state, Optional<String> result) {
            return new Step(position, kind, name, input, state, result, tries, begunAt);
        }

        public Step ended(StepState state, String result) {
            return with(state, Optional.of(result));
        }

        public Step tried(int tries) {
            return new Step(position, kind, name, input, state, result, tries, begunAt);
        }
    }

    /** How a job stands when its server lets go of it. */
    public record Standing(State state, Optional<String> reason, Optional<String> result, Optional<Instant> wakeAt, OptionalLong asked,
                    Optional<String> askedRole, Optional<String> unsetSetting, Optional<String> hears, Optional<Cure> cure,
                    Optional<String> task, Optional<Instant> notBefore, int position, boolean alertNow) {
        Standing(State state, Optional<String> reason, Optional<String> result, Optional<Instant> wakeAt, OptionalLong asked,
                 Optional<String> askedRole, Optional<String> unsetSetting, Optional<String> hears, Optional<Cure> cure,
                 Optional<String> task, Optional<Instant> notBefore, int position) {
            this(state, reason, result, wakeAt, asked, askedRole, unsetSetting, hears, cure, task, notBefore, position, false);
        }

        private static Standing of(State state, String reason, Optional<Instant> wakeAt, int position) {
            return new Standing(state, Optional.of(reason), Optional.empty(), wakeAt, OptionalLong.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), position, false);
        }

        public static Standing over(State state, String result) {
            return new Standing(state, Optional.empty(), Optional.of(result), Optional.empty(), OptionalLong.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), 0, false);
        }

        public static Standing sleeping(String reason, Instant until) {
            return of(State.SLEEPING, reason, Optional.of(until), 0);
        }

        public static Standing sleepingWithAlert(String reason, Instant until) {
            return new Standing(State.SLEEPING, Optional.of(reason), Optional.empty(), Optional.of(until), OptionalLong.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), 0, true);
        }

        public static Standing unset(String setting, String reason) {
            return new Standing(State.UNSET, Optional.of(reason), Optional.empty(), Optional.empty(), OptionalLong.empty(), Optional.empty(),
                    Optional.of(setting), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), 0);
        }

        public static Standing asking(OptionalLong asked, Optional<String> askedRole, String question, Optional<Instant> until, int position) {
            return new Standing(State.ASKING, Optional.of(question), Optional.empty(), until, asked, askedRole, Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), position);
        }

        public static Standing listening(Optional<String> hears, Instant until, int position) {
            return new Standing(State.LISTENING, Optional.empty(), Optional.empty(), Optional.of(until), OptionalLong.empty(), Optional.empty(),
                    Optional.empty(), hears, Optional.empty(), Optional.empty(), Optional.empty(), position);
        }

        public static Standing stuck(Cure cure, String reason) {
            return new Standing(State.STUCK, Optional.of(reason), Optional.empty(), Optional.empty(), OptionalLong.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.of(cure), Optional.empty(), Optional.empty(), 0);
        }

        public static Standing unsure(String reason, String task, Instant notBefore, int position) {
            return new Standing(State.STUCK, Optional.of(reason), Optional.empty(), Optional.empty(), OptionalLong.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.of(Cure.SAY_IF_IT_HAPPENED), Optional.of(task), Optional.of(notBefore), position);
        }
    }

    /** What write did: how many of the steps it wrote, and the id of the job. */
    public record Written(long id, int steps) {}

    /** Result of trying to take a waiting message for a HEAR step. */
    public record Taken(boolean owned, Optional<String> value) {}

    private static final String STEPS = """
            , steps as (
                insert into blade_step(job, position, kind, name, input, state, result, tries)
                select mine.id, s.* from mine, unnest(?::int[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::int[]) s
                on conflict (job, position) do update set state = excluded.state, result = excluded.result, tries = excluded.tries
                    where blade_step.state = 'OPEN'
                returning 1)
            select id, (select count(*) from steps) as steps from mine""";

    private static final String INSERT = """
            with mine as (
                insert into blade_job(action, key, person, caller, input, request, owner, state, reason, result, wake_at, asked, asked_role, unset_setting, hears, cure, task, not_before,
                    position, tried, alert_at, ended_at)
                values(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now() + ?::interval, case when ? then now() end)
                on conflict do nothing returning id)""";

    private static final String KEEP = """
            with mine as (select id from blade_job where id = ? and claim = ? and state = 'WORKING' for share)""";

    private static final String STANDING = """
            update blade_job set owner = null, state = ?, reason = ?, result = ?, wake_at = ?, asked = ?, asked_role = ?, unset_setting = ?, hears = ?, cure = ?, task = ?, not_before = ?,
                position = ?, tried = tried || ?::text[], alert_at = now() + ?::interval, ended_at = case when ? then now() end
            where id = ? and claim = ? and state = 'WORKING'""";

    private static final String LEAVE = "with mine as (" + STANDING + " returning id)";

    private final UUID server;
    private final String build;

    public Journal(UUID server, String build) {
        this.server = server;
        this.build = build;
    }

    // ---- For the server that runs a job

    /**
     * Writes these steps, and how the job stands if the server lets go of it.
     * Empty when the job is no longer this server's, or when a new one with the same key is already there.
     */
    public Optional<Written> write(Work work, List<Step> steps, Optional<Standing> leave) {
        var values = new ArrayList<>();
        String sql;
        if (work.id == 0) {
            sql = INSERT;
            values.addAll(Arrays.asList(work.action, work.key, work.user().map(User::id), work.caller, work.input, work.request, leave.isPresent() ? null : server));
            values.addAll(values(leave));
        } else if (leave.isPresent()) {
            sql = LEAVE;
            values.addAll(values(leave));
            values.addAll(List.of(work.id, work.claim));
        } else {
            sql = KEEP;
            values.addAll(List.of(work.id, work.claim));
        }
        values.add(steps.stream().map(Step::position).toList());
        values.add(steps.stream().map(Step::kind).toList());
        values.add(steps.stream().map(Step::name).toList());
        values.add(steps.stream().map(Step::input).toList());
        values.add(steps.stream().map(Step::state).toList());
        values.add(steps.stream().map(Step::result).toList());
        values.add(steps.stream().map(Step::tries).toList());
        return Sql.list(Written.class, sql + STEPS, values.toArray()).stream().findFirst();
    }

    /** A question or unset setting is told at once. A job that other code may still go on with gets ten seconds to find it. */
    private List<Object> values(Optional<Standing> leave) {
        var standing = leave.orElse(new Standing(State.WORKING, Optional.empty(), Optional.empty(), Optional.empty(), OptionalLong.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), 0));
        boolean codeFailed = standing.cure.filter(cure -> cure != Cure.SAY_IF_IT_HAPPENED).isPresent();
        var alert = switch (standing.state) {
            case ASKING, UNSET -> "0 s";
            case STUCK -> codeFailed ? "10 s" : "0 s";
            case SLEEPING -> standing.alertNow ? "0 s" : null;
            case WORKING, LISTENING, DONE, FAILED -> null;
        };
        return Arrays.asList(standing.state, standing.reason, standing.result, standing.wakeAt,
                standing.asked.isPresent() ? standing.asked.getAsLong() : null, standing.askedRole, standing.unsetSetting, standing.hears,
                standing.cure, standing.task, standing.notBefore,
                standing.position, codeFailed ? List.of(build) : List.of(), alert, standing.state.isOver());
    }

    /** Takes back an open step that was not begun after all. False when the job is no longer this server's. */
    public boolean forget(Work work, int position) {
        return Sql.run("""
                delete from blade_step using blade_job j where job = j.id and position = ? and j.id = ? and j.claim = ? and j.state = 'WORKING'""",
                position, work.id, work.claim) == 1;
    }

    /** Leaves a job that this server holds but can no longer run, without its unsaved steps. False when it is not ours here any more. */
    public boolean abandon(Work work, Standing standing) {
        var values = new ArrayList<>(values(Optional.of(standing)));
        values.addAll(List.of(work.id, work.claim, server));
        return Sql.run(STANDING + " and owner = ?", values.toArray()) == 1;
    }

    /** Jobs that the database says this server runs. */
    public List<Work> held() {
        return Sql.list(Work.class, "select id, claim, action, key, caller, input, request from blade_job where owner = ? and state = 'WORKING'", server);
    }

    /** Lets go of a job in the middle, so that another server goes on at once. */
    public void release(Work work) {
        Sql.run("update blade_job set owner = null, wake_at = now() where id = ? and claim = ? and state = 'WORKING'", work.id, work.claim);
    }

    public record JobStep(long job, int position, Kind kind, String name, String input, StepState state, Optional<String> result, int tries, Instant begunAt) {
        public Step toStep() {
            return new Step(position, kind, name, input, state, result, tries, begunAt);
        }
    }

    public List<Step> steps(long job) {
        return Sql.list(Step.class, """
                select position, kind, name, input, state, result, tries, begun_at from blade_step where job = ? order by position""", job);
    }

    public List<JobStep> stepsAll(List<Long> jobs) {
        if (jobs.isEmpty()) return List.of();
        return Sql.list(JobStep.class, """
                select job, position, kind, name, input, state, result, tries, begun_at
                from blade_step where job = any(?::bigint[]) order by job, position""", jobs);
    }

    public Instant now() {
        return Sql.list(Instant.class, "select now()").getFirst();
    }

    /** Atomically takes the oldest waiting message for this HEAR step and marks the step DONE. */
    public Taken takeMessage(Work work, int position, Optional<String> key) {
        if (key.isEmpty()) {
            return Sql.list(Taken.class, """
                    with mine as (select id from blade_job where id = ? and claim = ? and state = 'WORKING' for share),
                    msg as (
                        update blade_message set taken = true
                        where id = (select id from blade_message where job = ? and not taken order by id limit 1 for update skip locked)
                        and exists (select from mine)
                        returning value),
                    step as (
                        update blade_step set state = 'DONE', result = msg.value
                        from mine, msg
                        where blade_step.job = mine.id and blade_step.position = ? and blade_step.state = 'OPEN'
                        returning blade_step.result)
                    select exists (select from mine) as owned, (select result from step) as value""",
                    work.id, work.claim, work.id, position).getFirst();
        }
        return Sql.list(Taken.class, """
                with mine as (select id from blade_job where id = ? and claim = ? and state = 'WORKING' for share),
                msg as (
                    update blade_message set taken = true
                    where id = (select id from blade_message where key = ? and not taken and said_at > now() - interval '30 days' order by id limit 1 for update skip locked)
                    and exists (select from mine)
                    returning value),
                step as (
                    update blade_step set state = 'DONE', result = msg.value
                    from mine, msg
                    where blade_step.job = mine.id and blade_step.position = ? and blade_step.state = 'OPEN'
                    returning blade_step.result)
                select exists (select from mine) as owned, (select result from step) as value""",
                work.id, work.claim, key.get(), position).getFirst();
    }

    /** Wakes this listening job if a message arrived while it was entering LISTENING. */
    public boolean wakeIfMessageWaiting(long jobId, Optional<String> key) {
        if (key.isEmpty()) {
            return Sql.run("""
                    update blade_job set state = 'WORKING', wake_at = now(), hears = null
                    where id = ? and state = 'LISTENING' and hears is null
                    and exists (select from blade_message where job = ? and not taken)""", jobId, jobId) == 1;
        }
        return Sql.run("""
                update blade_job set state = 'WORKING', wake_at = now(), hears = null
                where id = ? and state = 'LISTENING' and hears = ?
                and exists (select from blade_message where key = ? and not taken and said_at > now() - interval '30 days')""",
                jobId, key.get(), key.get()) == 1;
    }

    /** Backstop for a server killed between committing Job.say and waking listeners. */
    public int wakeListening() {
        return Sql.run("""
                update blade_job j set state = 'WORKING', wake_at = now(), hears = null
                where j.state = 'LISTENING' and (
                    j.hears is null and exists (select from blade_message m where m.job = j.id and not m.taken)
                    or j.hears is not null and exists (select from blade_message m where m.key = j.hears and not m.taken and m.said_at > now() - interval '30 days')
                )""");
    }

    /** Records a keyed message in the caller's transaction. */
    public static void sayToKey(String key, String json) {
        Sql.run("insert into blade_message(key, value) values(?, ?)", key, json);
    }

    /** Records a message from a user to their job (idempotent by idem) and wakes the job if it is listening for the user. */
    public void sayToJob(long jobId, String json, Optional<String> idem) {
        int inserted = Sql.run("insert into blade_message(job, value, idem) values(?, ?, ?) on conflict (job, idem) do nothing",
                jobId, json, idem);
        if (inserted == 0 && idem.isPresent()) {
            var before = Sql.list(String.class, "select value from blade_message where job = ? and idem = ?", jobId, idem.get());
            if (!before.isEmpty() && !before.getFirst().equals(json)) {
                throw new Problem("The key '" + idem.get() + "' was used with another message. Use a new one.");
            }
            return;
        }
        Sql.run("update blade_job set state = 'WORKING', wake_at = now(), hears = null where id = ? and state = 'LISTENING' and hears is null", jobId);
    }

    /** Adds a job for whichever server takes it. False when one with this key is already there. */
    public static boolean add(Work work) {
        return Sql.run("""
                insert into blade_job(action, key, person, caller, input, request, state, wake_at) values(?, ?, ?, ?, ?, ?, 'WORKING', now())
                on conflict do nothing""", work.action, work.key, work.user().map(User::id), work.caller, work.input, work.request) == 1;
    }

    // ---- For the server's loop

    /** Jobs that are due, or that other code got stuck. One user who is no admin gets at most maxPerUser at a time. */
    public List<Work> claim(int most, int maxPerUser) {
        return Sql.list(Work.class, """
                with due as (
                    select id, person from blade_job
                    where (wake_at <= now() or state = 'STUCK' and cure <> 'SAY_IF_IT_HAPPENED') and not (tried @> array[?::text])
                    order by wake_at limit ? for update skip locked),
                turn as (
                    select due.id, person is null or u.admin or row_number() over (partition by person order by due.id)
                        + (select count(*) from blade_job r where r.person = due.person and r.owner is not null) <= ? as ok
                    from due left join blade_user u on u.id = due.person),
                later as (
                    update blade_job set wake_at = now() + interval '1 second' from turn where blade_job.id = turn.id and not ok is true)
                update blade_job set owner = ?, claim = claim + 1, state = 'WORKING', wake_at = null, reason = null, hears = null, cure = null, alert_at = null
                from turn where blade_job.id = turn.id and ok
                returning blade_job.id, claim, action, key, caller, input, request""", build, most, maxPerUser, server);
    }

    // ---- For people

    public record Entry(long id, String action, Optional<Long> person, Optional<String> caller, String input, State state, Optional<String> reason,
                 Optional<Long> asked, Optional<String> askedRole, Optional<String> unsetSetting, Optional<Cure> cure, Optional<String> task,
                 Optional<Integer> position, Optional<Instant> notBefore,
                 boolean notYet, Optional<String> result, Instant startedAt, Optional<Instant> endedAt) {
        /** Only its key and its end are left. */
        public boolean isForgotten() {
            return input.isEmpty();
        }
    }

    private static final String ENTRY = """
            select id, action, person, caller, input, state, reason, asked, asked_role, unset_setting, cure, task, position, not_before,
                coalesce(not_before > now(), false) as not_yet, result, started_at, ended_at from blade_job""";

    public Optional<Entry> find(long id) {
        return Sql.list(Entry.class, ENTRY + " where id = ?", id).stream().findFirst();
    }

    public List<Entry> findAll(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return Sql.list(Entry.class, ENTRY + " where id = any(?::bigint[])", ids);
    }

    public Optional<Entry> find(Optional<User> user, String action, String key) {
        return Sql.list(Entry.class, ENTRY + " where person is not distinct from ?::bigint and action = ? and key = ?",
                user.map(User::id), action, key).stream().findFirst();
    }

    /** Open ones first, then the newest. Without a user, those of everyone. */
    public List<Entry> newest(Optional<Long> person, int limit) {
        return Sql.list(Entry.class, ENTRY + " where (?::bigint is null or person = ?) order by state in ('DONE', 'FAILED'), id desc limit ?",
                person, person, limit);
    }

    /** What this user is asked, by user id, by one of their roles, or for an admin also any admin/role question. */
    public List<Entry> questions(User user) {
        return Sql.list(Entry.class, ENTRY + """
                 where state = 'ASKING' and (
                    asked = ?
                    or (asked is null and asked_role is null and ?)
                    or (asked_role is not null and (? or asked_role = any(?)))
                ) order by id""", user.id(), user.admin(), user.admin(), List.copyOf(Bridge.userRoles(user)));
    }

    public record Load(int running, int open) {}

    public Load load(User user) {
        return Sql.list(Load.class, """
                select count(*) filter (where owner is not null) as running, count(*) as open from blade_job
                where person = ? and state not in ('DONE', 'FAILED')""", user.id()).getFirst();
    }

    // Of two people who answer, the condition lets one win.

    public boolean answer(Entry job, boolean yes) {
        return goOn(job, "state = 'ASKING'", "update blade_step set state = 'DONE', result = '" + yes + "'");
    }

    public boolean happened(Entry job, String result) {
        return goOn(job, "cure = 'SAY_IF_IT_HAPPENED'", "update blade_step set state = 'DONE', result = ?", result);
    }

    public boolean didNotHappen(Entry job) {
        return goOn(job, "cure = 'SAY_IF_IT_HAPPENED' and not_before <= now()", "delete from blade_step");
    }

    /** The step must still be open, and the same one that the person saw. */
    private static boolean goOn(Entry job, String condition, String change, Object... values) {
        var all = new ArrayList<Object>(List.of(job.id, job.position.orElseThrow()));
        all.addAll(List.of(values));
        return Sql.run("""
                with mine as (select id, position from blade_job where id = ? and position = ? and %s for update),
                step as (%s where (job, position) in (select id, position from mine) and state = 'OPEN' returning job)
                update blade_job set state = 'WORKING', cure = null, reason = null, alert_at = null, wake_at = now() from step where id = step.job"""
                .formatted(condition, change), all.toArray()) == 1;
    }

    public boolean retry(long id) {
        return Sql.run("""
                update blade_job set state = 'WORKING', cure = null, reason = null, alert_at = null, wake_at = now(), tried = '{}'
                where id = ? and cure = 'RETRY'""", id) == 1;
    }

    /**
     * Only an admin may stop it in a once, after which somebody must find out whether that happened.
     * shortcut: a once that begins at this very moment is still cut off, and lock the job in both if that ever matters.
     */
    private static final String STOPPED = Problems.record(Problem.conflict("Stopped by a person").code("stopped"));

    public boolean stop(long id, boolean alsoInOnce) {
        return Sql.run("""
                update blade_job set state = 'FAILED', result = ?, hears = null, cure = null, reason = null, alert_at = null, wake_at = null,
                    owner = null, ended_at = now()
                where id = ? and state not in ('DONE', 'FAILED')
                    and (? or not exists (select from blade_step where job = blade_job.id and kind = 'ONCE' and state = 'OPEN'))""", STOPPED, id, alsoInOnce) == 1;
    }

    /** Deletes finished DONE jobs older than retentionDays together with their steps. Never deletes any other state. */
    public static int purgeDone(int retentionDays) {
        if (retentionDays <= 0) return 0;
        return Sql.list(Integer.class, """
                with old as (
                    delete from blade_job
                    where id in (
                        select id from blade_job
                        where state = 'DONE' and coalesce(ended_at, started_at) < now() - make_interval(days => ?)
                        limit 1000
                    )
                    returning id),
                steps as (delete from blade_step using old where blade_step.job = old.id)
                select count(*)::int from old""", retentionDays).getFirst();
    }

    /** What jobs that ended so long ago got, did and answered. Their keys stay, so that nothing is done a second time. */
    public static void forgetOld(long days) {
        Sql.run("""
                with old as (
                    update blade_job set input = '', result = null, caller = null, reason = null, request = null
                    where id in (select id from blade_job where input <> '' and ended_at < now() - make_interval(days => ?) limit 1000)
                    returning id)
                delete from blade_step using old where job = old.id""", Math.toIntExact(days));
    }

    // ---- Writes without a Job that came with a key

    public record Before(String input, String result) {}

    public Optional<Before> call(Call call, String action) {
        return Sql.list(Before.class, "select input, result from blade_call where person is not distinct from ?::bigint and action = ? and key = ?",
                call.user().map(User::id), action, call.key()).stream().findFirst();
    }

    /** False when the same call was already made. */
    public boolean addCall(Call call, String action, String input, String result) {
        return Sql.run("insert into blade_call(person, action, key, input, result) values(?, ?, ?, ?, ?) on conflict do nothing",
                call.user().map(User::id), action, call.key(), input, result) == 1;
    }
}
