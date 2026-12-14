package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.Problem;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Answer;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.Calls;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Problems;
import dev.bladejava.internal.model.Task;
import dev.bladejava.internal.model.Telemetry;
import dev.bladejava.internal.model.Types;

import dev.bladejava.internal.run.Journal.Cure;
import dev.bladejava.internal.run.Journal.Entry;
import dev.bladejava.internal.run.Journal.State;
import dev.bladejava.internal.run.Journal.Step;
import dev.bladejava.internal.run.Journal.StepState;
import dev.bladejava.internal.run.Journal.Work;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/** Starts jobs, shows them and takes people's answers. The server's loop goes on with those that wait. */
public final class Jobs {
    public static final List<Duration> PAUSES =
            List.of(Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(25), Duration.ofSeconds(125));
    public static final int DEFAULT_MAX_OUTSIDE = 64;
    public static final int DEFAULT_MAX_RUNNING_FOR_USER = 4;
    public static final int MAX_OUTSIDE_LIMIT = 4096;
    public static final int MAX_RUNNING_FOR_USER_LIMIT = 1000;
    private static final int MAX_OPEN_FOR_USER = 100;
    private static final Duration CALLER_WAITS = Duration.ofSeconds(1);
    private static final int LISTED = 100;

    public static int parseLimit(Map<String, String> env, String name, int fallback, int min, int max) {
        var raw = env.get(name);
        if (raw == null || raw.isBlank()) return fallback;
        try {
            int value = Integer.parseInt(raw.strip());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {}
        throw new IllegalStateException(name + " is '" + raw + "'. It must be a number from " + min + " to " + max + ".");
    }

    private static Problem unknown(long id) {
        return Problem.notFound("There is no job " + id);
    }

    /** The same call was already made. */
    private static final class Repeated extends Exception {}

    private final Database database;
    private final Journal journal;
    private final JobEvents events;
    private final SettingsStore settings;
    private final Optional<Model> fakeModel;
    private final Map<String, Action> actions;
    private final Map<String, Task.Shape> tasks;
    private final List<Duration> pauses; // between the tries of a retry
    private final Telemetry telemetry;
    private final Logs.Config logsConfig;
    private final int maxRunningForUser;
    private final int maxOutside;
    private final Set<Execution> running = ConcurrentHashMap.newKeySet();
    private final Semaphore outside;
    private Loop loop; // set once, before anything starts
    private volatile boolean closing;

    Jobs(Database database, Journal journal, JobEvents events, SettingsStore settings, Optional<Model> fakeModel,
         Map<String, Action> actions, Map<String, Task.Shape> tasks, List<Duration> pauses,
         Telemetry telemetry, Logs.Config logsConfig, int maxRunningForUser, int maxOutside) {
        this.database = database;
        this.journal = journal;
        this.events = events;
        this.settings = settings;
        this.fakeModel = fakeModel;
        this.actions = actions;
        this.tasks = tasks;
        this.pauses = pauses;
        this.telemetry = telemetry;
        this.logsConfig = logsConfig;
        this.maxRunningForUser = maxRunningForUser;
        this.maxOutside = maxOutside;
        this.outside = new Semaphore(maxOutside);
    }

    public int maxRunningForUser() {
        return maxRunningForUser;
    }

    public int maxOutside() {
        return maxOutside;
    }

    public void setLoop(Loop loop) {
        this.loop = loop;
    }

    public Journal journal() {
        return journal;
    }

    public JobEvents events() {
        return events;
    }

    public SettingsStore settings() {
        return settings;
    }

    public Optional<Model> fakeModel() {
        return fakeModel;
    }

    public Telemetry telemetry() {
        return telemetry;
    }

    public Logs.Config logsConfig() {
        return logsConfig;
    }

    // ---- For the executions

    public Optional<Action> action(String name) {
        return Optional.ofNullable(actions.get(name)).filter(Action::isJob);
    }

    /** What a job of this group gives to think: search of its own class, or orders.search of another one. */
    public static Optional<Action> tool(Map<String, Action> actions, String group, String name) {
        return Optional.ofNullable(actions.get(name.contains(".") ? name : group + "." + name)).filter(action -> !action.isWebhook());
    }

    public Optional<Action> tool(String group, String name) {
        return tool(actions, group, name);
    }

    public List<Duration> pauses() {
        return pauses;
    }

    public boolean isClosing() {
        return closing;
    }

    public boolean isFresh() {
        return loop.isFresh();
    }

    public void wake() {
        loop.wake();
    }

    public void wakeSoon(Instant time) {
        loop.wakeSoon(time);
    }

    public void enterOutside(Runnable checkGoing) {
        boolean entered = false;
        while (!entered) {
            checkGoing.run();
            try {
                entered = outside.tryAcquire(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    public void leaveOutside() {
        outside.release();
    }

    public void ended(Execution execution) {
        running.remove(execution);
    }

    public int running() {
        return running.size();
    }

    /** Jobs with a record that run here. One that is just being recorded the first time is not among them yet. */
    public Set<Long> runningIds() {
        return running.stream().map(Execution::id).filter(id -> id != 0).collect(Collectors.toSet());
    }

    public boolean isRunning(Thread thread) {
        return running.stream().anyMatch(execution -> execution.isRunBy(thread));
    }

    public Execution execute(Work work) {
        var execution = new Execution(this, database, journal, work);
        running.add(execution);
        execution.start();
        return execution;
    }

    /** Starts no new step, and lets running ones finish until the deadline. */
    public void close(Instant deadline) throws InterruptedException {
        closing = true;
        for (var execution : running) execution.join(Duration.between(Instant.now(), deadline));
    }

    // ---- Calls

    /** A write without Job. With a key, it and its record are one transaction, so one that fails leaves nothing. */
    public Answer write(Action action, Call call, Object... given) throws Exception {
        var arguments = action.fields().arguments(call.arguments());
        if (call.key().isEmpty()) {
            if (action.returnsResponse()) {
                return new Answer.Responded(database.write(action.name(), call.user(), () -> action.invokeResponse(arguments, given)));
            }
            if (action.returnsDirectFile()) {
                return new Answer.FileReply(database.write(action.name(), call.user(), () -> action.invokeUpload(arguments, given)));
            }
            return new Answer.Done(database.write(action.name(), call.user(), () -> action.run(arguments, given)));
        }
        var input = JsonCodec.print(action.fields().toJson(arguments));
        var before = before(action, call, input);
        if (before.isPresent()) return before.get();
        try {
            var stored = database.write(action.name(), call.user(), () -> {
                var result = action.returnsResponse()
                        ? encodeResponse(action.invokeResponse(arguments, given))
                        : action.returnsDirectFile()
                        ? JsonCodec.print(database.service(FilesStore.class).ensureStored(action.invokeUpload(arguments, given), call.user()).toString())
                        : action.run(arguments, given);
                if (!journal.addCall(call, action.name(), input, result)) throw new Repeated();
                return result;
            });
            if (action.returnsResponse()) return new Answer.Responded(decodeResponse(stored));
            if (action.returnsDirectFile()) return new Answer.FileReply(database.service(FilesStore.class).loadMetadata(java.util.UUID.fromString((String) JsonCodec.parse(stored))));
            return new Answer.Done(stored);
        } catch (Exception e) { // perhaps because the same call was made at the same moment
            return before(action, call, input).orElseThrow(() -> e);
        }
    }

    /** Looked up outside the transaction, or all calls with a key would collide with each other. */
    private Optional<Answer> before(Action action, Call call, String input) throws Exception {
        return database.statement(() -> journal.call(call, action.name())).map(before -> {
            checkSame(call.key().orElseThrow(), before.input(), input);
            if (action.returnsResponse()) return new Answer.Responded(decodeResponse(before.result()));
            if (action.returnsDirectFile()) return new Answer.FileReply(database.service(FilesStore.class).loadMetadata(java.util.UUID.fromString((String) JsonCodec.parse(before.result()))));
            return new Answer.Done(before.result());
        });
    }

    private static String encodeResponse(Response response) {
        return JsonCodec.print(JsonCodec.object(
                "status", Bridge.responseStatus(response),
                "contentType", Bridge.responseContentType(response),
                "headers", Bridge.responseHeaders(response),
                "body", Base64.getEncoder().encodeToString(Bridge.responseBody(response))));
    }

    private static Response decodeResponse(String stored) {
        var map = JsonCodec.parseObject(stored);
        var bytes = Base64.getDecoder().decode((String) map.get("body"));
        var contentType = (String) map.get("contentType");
        var response = contentType.isEmpty() && map.get("headers") instanceof Map<?, ?> h && h.containsKey("Location")
                ? Response.redirect((String) h.get("Location"))
                : Response.of(contentType.isEmpty() ? "application/octet-stream" : contentType, bytes);
        response = response.status(((Number) map.get("status")).intValue());
        if (map.get("headers") instanceof Map<?, ?> headers) {
            for (var entry : headers.entrySet()) {
                response = response.header((String) entry.getKey(), (String) entry.getValue());
            }
        }
        return response;
    }

    private static void checkSame(String key, String before, String now) {
        if (!before.equals(now)) throw new Problem("The key '" + key + "' was used with other arguments. Use a new one for new work.");
    }

    public Answer start(Action action, Call call, Object... given) throws Exception {
        var key = call.key().orElseThrow(() -> new Problem("'" + action.name() + "' may take days, so send a key with it: the header "
                + "Idempotency-Key, or idempotency_key over MCP. Use a new text for new work, and the same one to ask again after a timeout."));
        var input = JsonCodec.print(action.fields().toJson(action.fields().arguments(call.arguments())));
        Optional<String> request = Optional.empty();
        if (action.takes(Request.class)) {
            Request req = null;
            for (var one : given) {
                if (one instanceof Request r) { req = r; break; }
            }
            if (req == null) req = Bridge.newRequest("", Map.of(), Map.of(), call.ip());
            request = Optional.of(Bridge.serializeRequest(req));
        }
        var work = new Work(0, 0, action.name(), key, call.user().map(Users::print), input, request);
        while (true) {
            var before = database.statement(() -> journal.find(call.user(), action.name(), key));
            if (before.isPresent()) {
                if (!before.get().isForgotten()) checkSame(key, before.get().input(), input);
                return await(before.get());
            }
            if (!mayRunHere(call.user())) {
                database.statement(() -> Journal.add(work));
                loop.wake();
                continue;
            }
            try {
                return await(execute(work));
            } catch (Execution.Taken e) {
                // The next look finds it.
            }
        }
    }

    /** For Job.say. Part of the transaction it is called in. */
    public static void sayInTransaction(String key, Object value) {
        if (!Database.CURRENT.isBound()) throw new IllegalStateException("Job.say works in a @Write without Job, and in a method called through job.save");
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Job.say needs a non-empty key");
        if (value == null) throw new IllegalArgumentException("Job.say needs a value");
        Journal.sayToKey(key, JsonCodec.print(Types.toJson(value)));
        Database.CURRENT.get().saidKeys.add(key);
    }

    /** For Job.start. Runs as the given userId, or the User among the arguments, or the caller of this transaction, or nobody. */
    public static void startInTransaction(String key, OptionalLong userId, Serializable reference, List<Object> arguments) {
        if (!Database.CURRENT.isBound()) throw new IllegalStateException("Job.start works in a @Write without Job, and in a method called through job.save");
        var method = Task.method(reference);
        if (!method.isAnnotationPresent(Write.class) || method.getParameterCount() == 0 || method.getParameterTypes()[0] != Job.class) {
            throw new IllegalStateException(Types.label(method) + " cannot be started as a job. It must be a @Write that takes a Job first.");
        }
        var action = Action.of(null, method);
        Optional<User> user;
        if (userId.isPresent()) {
            user = Optional.of(Users.byId(userId.getAsLong())
                    .orElseThrow(() -> new IllegalStateException("There is no user " + userId.getAsLong())));
        } else {
            user = arguments.stream().filter(User.class::isInstance).map(User.class::cast).findFirst()
                    .or(() -> Database.CURRENT.get().caller);
        }
        if (action.takes(User.class) && user.isEmpty()) {
            throw new IllegalStateException(action.name() + " takes a User. Pass a userId to Job.start(key, userId, ...).");
        }
        var request = arguments.stream().filter(Request.class::isInstance).map(Request.class::cast).findFirst().map(Bridge::serializeRequest);
        var values = arguments.stream().filter(value -> !(value instanceof User) && !(value instanceof Request)).toArray();
        var input = JsonCodec.print(action.fields().toJson(values));
        if (Journal.add(new Work(0, 0, action.name(), key, user.map(Users::print), input, request))) Database.CURRENT.get().wakeAfterCommit = true;
    }

    /**
     * Not when newer code is running, nor when this user has enough going on.
     * shortcut: two servers that look at the same moment both say yes, so a user can get a few more than the limit.
     */
    private boolean mayRunHere(Optional<User> user) throws Exception {
        if (loop.isSuperseded()) return false;
        if (user.isEmpty() || user.get().admin()) return true;
        var load = database.statement(() -> journal.load(user.get()));
        int maxOpen = Math.max(MAX_OPEN_FOR_USER, maxRunningForUser);
        if (load.open() >= maxOpen) throw new Problem("You have " + load.open() + " jobs that are not over. Wait until some are.");
        long here = running.stream().filter(execution -> execution.person().equals(user.map(User::id))).count();
        return Math.max(load.running(), here) < maxRunningForUser;
    }

    /** Until it is over, or waits for something, or took too long for a caller. */
    private static Answer await(Execution execution) throws Exception {
        try {
            return execution.answer.get(CALLER_WAITS.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            CompletableFuture.anyOf(execution.recorded, execution.answer).exceptionally(_ -> null).join();
            if (!execution.answer.isDone()) return new Answer.NotOver(execution.recorded.join(), lower(State.WORKING));
            return await(execution);
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case Exception cause -> throw cause;
                case Error cause -> throw cause;
                default -> throw e;
            }
        }
    }

    /** Another call or another server runs it, so this looks at its row. */
    private Answer await(Entry entry) throws Exception {
        var job = entry;
        for (long end = System.nanoTime() + CALLER_WAITS.toNanos(); job.state() == State.WORKING && System.nanoTime() < end; ) {
            Thread.sleep(20);
            job = find(entry.id());
        }
        if (job.isForgotten()) throw new Problem("Job " + job.id() + " is over, and what it answered was deleted since. Use a new key for new work.");
        return switch (job.state()) {
            case DONE -> new Answer.Done(job.result().orElseThrow());
            case FAILED -> throw Problems.read(job.result().orElseThrow());
            case WORKING, ASKING, LISTENING, SLEEPING, UNSET, STUCK -> new Answer.NotOver(job.id(), lower(job.state()));
        };
    }

    // ---- What people see

    private Entry find(long id) throws Exception {
        return database.statement(() -> journal.find(id)).orElseThrow(() -> unknown(id));
    }

    /** Those the user started, and all for an admin. */
    public List<Map<String, Object>> list(User user) throws Exception {
        var person = user.admin() ? Optional.<Long>empty() : Optional.of(user.id());
        return database.statement(() -> journal.newest(person, LISTED)).stream().map(Jobs::describe).toList();
    }

    public List<Map<String, Object>> questions(User user) throws Exception {
        return database.statement(() -> journal.questions(user)).stream()
                .map(job -> {
                    var q = JsonCodec.object("job", job.id(), "action", job.action(), "question", job.reason().orElseThrow());
                    job.askedRole().ifPresent(r -> q.put("role", r));
                    return q;
                }).toList();
    }

    /** One job with its steps. */
    public Map<String, Object> show(long id, User user) throws Exception {
        var job = findForUser(id, user);
        var json = describe(job);
        json.put("steps", steps(id).stream().map(Jobs::describe).toList());
        return json;
    }

    public record JobSnapshot(Entry entry, List<Step> steps) {}

    public Entry findForUser(long id, User user) throws Exception {
        var job = find(id);
        if (!user.admin() && !job.person().equals(Optional.of(user.id()))) throw unknown(id);
        return job;
    }

    /** Permission check, job state, and recorded steps in one read-only database transaction. */
    public JobSnapshot snapshotForUser(long id, User user) throws Exception {
        return database.read(() -> {
            var job = journal.find(id).orElseThrow(() -> unknown(id));
            if (!user.admin() && !job.person().equals(Optional.of(user.id()))) throw unknown(id);
            return new JobSnapshot(job, journal.steps(id));
        });
    }

    /** Batched snapshot of all currently watched jobs in a single read-only transaction, for SSE fan-out. */
    public JobEvents.PollBatch pollWatched(List<Long> ids) throws Exception {
        if (ids.isEmpty()) return new JobEvents.PollBatch(List.of(), Map.of());
        return database.read(() -> {
            var entries = journal.findAll(ids);
            var byJob = new java.util.HashMap<Long, java.util.List<Step>>();
            for (var s : journal.stepsAll(ids)) {
                byJob.computeIfAbsent(s.job(), _ -> new java.util.ArrayList<>()).add(s.toStep());
            }
            return new JobEvents.PollBatch(entries, byJob);
        });
    }

    public List<Step> steps(long id) throws Exception {
        return database.statement(() -> journal.steps(id));
    }

    private static Map<String, Object> describe(Entry job) {
        var json = JsonCodec.object("job", job.id(), "state", lower(job.state()), "action", job.action(), "input", job.isForgotten() ? null : JsonCodec.parse(job.input()),
                "started", job.startedAt().toString());
        job.caller().ifPresent(caller -> json.put("caller", Users.parse(caller).name()));
        job.endedAt().ifPresent(time -> json.put("ended", time.toString()));
        job.reason().ifPresent(reason -> json.put(job.state() == State.ASKING ? "question" : "reason", reason));
        job.result().ifPresent(result -> {
            if (job.state() == State.DONE) json.put("result", JsonCodec.parse(result));
            else json.putAll(Problems.shown(result));
        });
        job.cure().ifPresent(cure -> json.put("answers", switch (cure) {
            case SAY_IF_IT_HAPPENED -> job.notYet() ? List.of("happened", "stop") : List.of("happened", "not happened", "stop");
            case RETRY -> List.of("retry", "stop");
            case FITTING_CODE -> List.of("stop");
        }));
        job.notBefore().filter(_ -> job.cure().isPresent() && job.notYet()).ifPresent(time -> json.put("notHappenedFrom", time.toString()));
        return json;
    }

    private static Map<String, Object> describe(Step step) {
        var json = JsonCodec.object("index", step.position(), "kind", lower(step.kind()), "name", step.name(), "input", JsonCodec.parse(step.input()), "state", lower(step.state()));
        if (step.state() != StepState.OPEN) {
            step.result().ifPresent(result -> json.put("result", step.state() == StepState.PROBLEM ? Problems.shown(result) : JsonCodec.parse(result)));
        }
        return json;
    }

    public static String lower(Enum<?> constant) {
        return constant.name().toLowerCase(Locale.ROOT);
    }

    // ---- What people answer

    /** Takes one of {"answer":true}, {"say":"text"}, {"happened":false}, {"happened":true,"result":...}, {"retry":true} and {"stop":true}. */
    public void settle(long id, User user, Map<String, ?> json, Optional<String> key) throws Exception {
        var job = find(id);
        var names = json.keySet();
        boolean isAnswer = names.equals(Set.of("answer")) && json.get("answer") instanceof Boolean;
        boolean isSay = names.equals(Set.of("say")) && json.get("say") instanceof String;
        if (isSay) {
            if (!job.person().equals(Optional.of(user.id()))) throw unknown(id);
            if (job.state().isOver()) throw Problem.conflict("Job " + id + " is over");
            var text = (String) json.get("say");
            database.statement(() -> {
                journal.sayToJob(id, JsonCodec.print(text), key);
                return null;
            });
            loop.wake();
            return;
        }
        boolean isStop = json.equals(Map.of("stop", true));
        boolean isOwn = isStop && !user.admin() && job.person().equals(Optional.of(user.id()));
        if (!isOwn && !mayAnswer(job, user, isAnswer)) throw unknown(id);
        boolean won;
        if (isAnswer) won = job.state() == State.ASKING && database.statement(() -> journal.answer(job, (Boolean) json.get("answer")));
        else if (json.equals(Map.of("happened", false))) won = didNotHappen(job);
        else if (Set.of("happened", "result").containsAll(names) && Boolean.TRUE.equals(json.get("happened"))) won = happened(job, json);
        else if (json.equals(Map.of("retry", true))) won = database.statement(() -> journal.retry(id));
        else if (isStop) won = database.statement(() -> journal.stop(id, !isOwn));
        else throw new Problem("Send one of {\"answer\":true}, {\"answer\":false}, {\"say\":\"...\"}, {\"happened\":false}, "
                    + "{\"happened\":true,\"result\":...}, {\"retry\":true} or {\"stop\":true}");
        if (!won) {
            throw Problem.conflict("Job " + id + (find(id).state().isOver() ? " is over"
                    : isStop ? " is in the middle of a step that must not be cut off. Try again later, or ask an admin." : " is not waiting for this answer"));
        }
        events.state(id, find(id));
        loop.wake();
    }

    /** A question for one user is theirs alone; for a role is that role or admins. Everything else is for admins, and users can stop their own jobs. */
    private static boolean mayAnswer(Entry job, User user, boolean isAnswer) {
        if (!isAnswer) return user.admin();
        if (job.asked().isPresent()) return job.asked().get() == user.id();
        if (job.askedRole().isPresent()) return user.admin() || user.has(job.askedRole().get());
        return user.admin();
    }

    private boolean didNotHappen(Entry job) throws Exception {
        if (!isUnsure(job)) return false;
        if (job.notYet()) {
            throw Problem.conflict("The server that did this may still be at it. From " + job.notBefore().orElseThrow() + " on you can say that it did not happen.");
        }
        return database.statement(() -> journal.didNotHappen(job));
    }

    private boolean happened(Entry job, Map<String, ?> json) throws Exception {
        if (!isUnsure(job)) return false;
        var task = tasks.get(job.task().orElseThrow());
        if (task == null) throw Problem.conflict("This version has no " + job.task().get() + " any more, so it cannot check the result");
        if (!json.containsKey("result") && task.result() != Types.NOTHING) throw new Problem("Send what it returned too, as \"result\"");
        var result = JsonCodec.print(json.get("result"));
        Task.read(task, result); // a Problem when the type is wrong
        return database.statement(() -> journal.happened(job, result));
    }

    private static boolean isUnsure(Entry job) {
        return job.cure().equals(Optional.of(Cure.SAY_IF_IT_HAPPENED));
    }
}
