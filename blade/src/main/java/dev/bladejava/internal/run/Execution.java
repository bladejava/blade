package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Blade;
import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.Problem;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Answer;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Problems;
import dev.bladejava.internal.model.Task;
import dev.bladejava.internal.model.Telemetry;
import dev.bladejava.internal.model.Types;
import dev.bladejava.internal.model.Uploads;
import dev.bladejava.internal.spi.JobRecorder;

import dev.bladejava.internal.run.Journal.Cure;
import dev.bladejava.internal.run.Journal.Kind;
import dev.bladejava.internal.run.Journal.Standing;
import dev.bladejava.internal.run.Journal.State;
import dev.bladejava.internal.run.Journal.Step;
import dev.bladejava.internal.run.Journal.StepState;
import dev.bladejava.internal.run.Journal.Work;
import dev.bladejava.internal.run.Journal.Written;
import java.io.Serializable;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The method of a job, called from the top: the record answers every step that has ended, so it gets back to where it
 * was and goes on from there. When the job has to wait, this ends and only its row in the database is left.
 *
 * <p>What needs no promise to the outside, such as a new key or the result of a retry, is written together with
 * whatever comes next. Nothing leaves the server before all that led to it is written.
 */
public final class Execution implements JobRecorder {
    private static final int MAX_STEPS = 10_000;
    private static final int MAX_BYTES = 20_000_000;
    /** A once that takes longer is given up, so that a person can rely on it being over. */
    public static final Duration ONCE_LIMIT = Duration.ofMinutes(2);
    /** Bound while a retry step runs so {@link Job#show(String)} can stream live text. */
    public static final ScopedValue<Consumer<String>> SHOWER = ScopedValue.newInstance();

    public static void show(String text) {
        if (!SHOWER.isBound()) {
            throw new IllegalStateException("Job.show can only be called inside job.retry");
        }
        if (text != null && !text.isEmpty()) SHOWER.get().accept(text);
    }

    /** Why the method was left. */
    private enum Why {
        /** The database has how the job stands now. */
        WRITTEN,
        /** Another server has it, or a person stopped it. */
        LOST,
        /** Someone else started it with the same key. */
        TAKEN,
        /** A step was already recorded, although the answer to that got lost. */
        AGAIN,
        CLOSING
    }

    /**
     * Leaves the method of a job without ending the job. An Error, so that the program's `catch (Exception e)` lets it
     * pass; if it is caught all the same, every further word throws it again.
     */
    private static final class Halt extends Error {
        private final Why why;

        private Halt(Why why) {
            super(why.name(), null, false, false);
            this.why = why;
        }
    }

    /** Someone else started it with the same key. */
    public static final class Taken extends Exception {}

    private final Jobs jobs;
    private final Database database;
    private final Journal journal;
    private final Thread thread;
    private volatile Work work;
    /** Completed when the method was left: with the answer, with what went wrong, or with Taken. */
    public final CompletableFuture<Answer> answer = new CompletableFuture<>();
    /** Completed when the database knows the job. */
    public final CompletableFuture<Long> recorded = new CompletableFuture<>();

    // Used by the thread of the method only.
    private List<Step> steps; // recorded, or about to be
    private final List<Step> unsaved = new ArrayList<>();
    private final List<LlmClient.Message> conversation = new ArrayList<>();
    private Action currentAction;
    private int position; // of the next step
    private long bytes;
    private Halt halt;
    private State left = State.WORKING;

    public Execution(Jobs jobs, Database database, Journal journal, Work work) {
        this.jobs = jobs;
        this.database = database;
        this.journal = journal;
        this.work = work;
        if (work.id() != 0) recorded.complete(work.id());
        thread = Thread.ofVirtual().name("blade-" + work.action()).unstarted(this::run);
    }

    public void start() {
        thread.start();
    }

    public Optional<Long> person() {
        return work.user().map(User::id);
    }

    public boolean isRunBy(Thread other) {
        return thread == other;
    }

    public boolean join(Duration most) throws InterruptedException {
        return thread.join(most);
    }

    // ---- From the top to the end

    private void run() {
        try {
            ScopedValue.where(Logs.CONFIG, jobs.logsConfig())
                    .where(Logs.CONTEXT, Logs.jobContext(() -> work.id(), work.user()))
                    .call(() -> {
                        do callFromTop(); while (halt != null && halt.why == Why.AGAIN);
                        finish();
                        return null;
                    });
        } catch (Throwable e) { // not even the record can be written
            Logs.failed(work.action(), e);
            if ((halt == null || halt.why != Why.CLOSING) && abandon()) answer.complete(new Answer.NotOver(work.id(), Jobs.lower(State.STUCK)));
            else answer.completeExceptionally(e); // when closing, leaving hands it over
        } finally {
            jobs.ended(this);
        }
    }

    /** Once more on a connection of its own, so that a job this server cannot run is stuck and told, not silently held. */
    private boolean abandon() {
        if (work.id() == 0) return false;
        var standing = Standing.stuck(Cure.RETRY, "Recording a step failed. The log has the details. Try again.");
        try {
            if (!database.statement(() -> journal.abandon(work, standing))) return false;
            jobs.events().state(work.id(), standing);
            return true;
        } catch (Throwable e) {
            Logs.LOG.log(Level.WARNING, "Job " + work.id() + " stays with this server until its loop finds it", e);
            return false;
        }
    }

    public long id() {
        return work.id();
    }

    private void callFromTop() throws Exception {
        halt = null;
        position = 0;
        unsaved.clear();
        conversation.clear();
        try {
            steps = new ArrayList<>(work.id() == 0 ? List.of() : record(() -> journal.steps(work.id())));
            bytes = steps.stream().mapToLong(Execution::size).sum();
            var action = jobs.action(work.action()).orElseThrow(() -> misfit("has no @Write with Job named " + work.action() + " any more"));
            currentAction = action;
            Object[] arguments;
            try {
                arguments = ScopedValue.where(Uploads.STORE, database.service(FilesStore.class)).where(Uploads.CALLER, work.user())
                        .call(() -> action.fields().arguments(JsonCodec.parseObject(work.input())));
            } catch (Problem e) {
                throw misfit("takes other arguments: " + e.getMessage());
            }
            var request = work.request().map(Bridge::deserializeRequest).orElseGet(() -> Bridge.newRequest("", Map.of(), Map.of(), ""));
            var result = ScopedValue.where(Uploads.STORE, database.service(FilesStore.class)).where(Uploads.CALLER, work.user())
                    .call(() -> action.run(arguments, Bridge.newJob(this), work.user().orElse(null), request));
            if (halt == null) end(result);
        } catch (Halt e) {
            halt = e;
        } catch (Throwable e) {
            if (halt == null) failed(e); // otherwise the program caught it and went on
        }
    }

    private void end(String result) {
        if (position < steps.size()) throw misfit("would now end before " + describe(steps.get(position)));
        if (hasRecord()) leave(Standing.over(State.DONE, result));
        answer.complete(new Answer.Done(result));
    }

    private void failed(Throwable e) {
        try {
            if (position < steps.size()) throw misfit("would now fail before " + describe(steps.get(position)) + ": " + e);
            if (!(e instanceof Problem problem)) throw bug("The method", e);
            if (hasRecord()) leave(Standing.over(State.FAILED, Problems.record(problem)));
            answer.completeExceptionally(e);
        } catch (Halt stuck) {
            halt = stuck;
        }
    }

    /** Without one it is as if it was never called, and the key can be used again. */
    private boolean hasRecord() {
        return work.id() != 0 || !unsaved.isEmpty();
    }

    private void finish() throws Exception {
        if (halt == null) return;
        if (halt.why == Why.CLOSING && work.id() != 0) record(() -> {
            journal.release(work);
            return null;
        });
        if (halt.why == Why.TAKEN) answer.completeExceptionally(new Taken());
        else if (work.id() == 0) answer.completeExceptionally(new Database.Busy(halt)); // closing before the first step
        else answer.complete(new Answer.NotOver(work.id(), Jobs.lower(left)));
    }

    // ---- Getting stuck

    private Halt misfit(String what) {
        return stuck(Cure.FITTING_CODE, "The code does not fit the record: it " + what + ". Run code that fits, and it goes on.");
    }

    private Halt bug(String what, Throwable e) {
        if (work.id() == 0) { // nothing is recorded, so the caller is told, which logs it
            answer.completeExceptionally(new IllegalStateException(work.action() + " failed before it did anything", e));
            return new Halt(Why.WRITTEN);
        }
        Logs.failed(work.action() + ": " + what, e);
        return stuck(Cure.RETRY, what + " failed. The log has the details. Fix the code and release it, or try again.");
    }

    private Halt unsure(Step step, Task task, Instant notBefore) {
        return rest(Standing.unsure("Did this happen? " + describe(step), Types.label(task.shape().method()), notBefore, step.position()));
    }

    private Halt stuck(Cure cure, String reason) {
        return rest(Standing.stuck(cure, reason));
    }

    /** Writes how the job stands now, and returns what to throw. */
    private Halt rest(Standing standing, Step... steps) {
        if (standing.state() == State.STUCK) {
            Logs.LOG.log(Level.WARNING, "job {0} of {1} is stuck. {2}", String.valueOf(work.id()), work.action(), standing.reason().orElseThrow());
        }
        leave(standing, steps);
        return new Halt(Why.WRITTEN);
    }

    // ---- The words

    /** Every word goes through here, so that none works after a halt. */
    private <T> T word(Supplier<T> work) {
        if (Thread.currentThread() != thread) {
            throw new IllegalStateException("A Job is used only by its own method, on the thread that runs it");
        }
        if (halt != null) throw halt;
        try {
            checkGoing();
            return work.get();
        } catch (Halt e) {
            halt = e;
            throw e;
        }
    }

    private void checkGoing() {
        if (jobs.isClosing()) throw new Halt(Why.CLOSING);
    }

    @Override
    public Object call(JobRecorder.Kind kind, Serializable method, List<Object> arguments) {
        return word(() -> {
            Task task;
            String input;
            try {
                task = Task.of(method);
                input = task.print(arguments);
            } catch (RuntimeException e) {
                throw bug("Passing the arguments", e);
            }
            var step = next(Journal.Kind.valueOf(kind.name()), task.name(), input);
            boolean isNew = position++ == steps.size();
            if (step.state() == StepState.OPEN) {
                String stepKind = kind.name().toLowerCase(Locale.ROOT);
                long startNanos = System.nanoTime();
                var span = startStepSpan(stepKind, task.name(), step.position());
                String logState = "open";
                boolean err = false;
                try {
                    final Step openStep = step;
                    step = inSpan(span, () -> switch (kind) {
                        case SAVE -> save(openStep, task, arguments);
                        case RETRY -> repeat(openStep, isNew, task, arguments);
                        case ONCE -> once(openStep, isNew, task, arguments);
                    });
                    logState = Jobs.lower(step.state());
                    err = step.state() == StepState.PROBLEM;
                } catch (Halt h) {
                    logState = left != State.WORKING ? Jobs.lower(left) : "halted";
                    throw h;
                } catch (Throwable t) {
                    logState = "error";
                    err = true;
                    throw t;
                } finally {
                    finishStep(span, stepKind, task.name(), step.position(), logState, startNanos, err);
                }
            }
            if (step.state() == StepState.PROBLEM) throw Problems.read(step.result().orElseThrow());
            try {
                return Task.read(task.shape(), step.result().orElseThrow()); // also the first time, so that a restart changes nothing
            } catch (Problem e) {
                throw misfit("gets another type from " + task.name() + ": " + e.getMessage());
            }
        });
    }

    private record Saved(Step step, Written written) {}

    /** A transaction of its own, together with its record. */
    private Step save(Step step, Task task, List<Object> arguments) {
        while (true) {
            try {
                var saved = database.save(task.name(), work.user(), () -> {
                    var ended = run(step, task, arguments);
                    return new Saved(ended, write(Optional.empty(), ended));
                });
                written(saved.written, saved.step);
                return saved.step;
            } catch (Halt e) {
                throw e;
            } catch (SettingsStore.Unset e) {
                throw rest(Standing.unset(e.setting, e.getMessage()), step);
            } catch (Database.Busy e) { // a job can wait
                pause();
            } catch (Throwable e) {
                if (!Database.wasAway(e) || work.id() == 0) throw bug(task.name(), e);
                pause(); // if it was committed all the same, the next try finds its record
            }
        }
    }

    /** A Problem is recorded in the same transaction, because what it was based on must be as true as what a result is. */
    private static Step run(Step step, Task task, List<Object> arguments) throws Exception {
        try {
            var result = task.run(arguments);
            if (Database.CURRENT.get().failure != null) throw Database.CURRENT.get().failure;
            return step.ended(StepState.DONE, result);
        } catch (Problem e) {
            Database.undo(e);
            return step.ended(StepState.PROBLEM, Problems.record(e));
        }
    }

    private Step repeat(Step step, boolean isNew, Task task, List<Object> arguments) {
        jobs.enterOutside(this::checkGoing);
        try {
            if (isNew) record(Optional.empty(), step);
            else if (work.id() != 0 && step.tries() > 0) jobs.events().retry(work.id());
            var result = ScopedValue.where(SHOWER, text -> emitShow(text)).call(() -> outside(task, arguments));
            return later(step.ended(StepState.DONE, result));
        } catch (Halt e) {
            throw e;
        } catch (SettingsStore.Unset e) {
            throw rest(Standing.unset(e.setting, e.getMessage()));
        } catch (Problem e) {
            return later(step.ended(StepState.PROBLEM, Problems.record(e)));
        } catch (Throwable e) {
            if (work.id() != 0) jobs.events().retry(work.id());
            return tryLater(step.tried(step.tries() + 1), task, e);
        } finally {
            jobs.leaveOutside();
        }
    }

    public void emitShow(String text) {
        if (work.id() != 0) jobs.events().show(work.id(), text);
    }

    private Step tryLater(Step step, String taskName, Throwable e) {
        if (step.tries() > jobs.pauses().size()) {
            unsaved.add(step.tried(0));
            throw bug(taskName, e);
        }
        Logs.LOG.log(Level.WARNING, work.action() + ": " + taskName + " failed and is tried again", e);
        throw rest(Standing.sleeping(taskName + " failed and is tried again", now(jobs.pauses().get(step.tries() - 1))), step);
    }

    private Step tryLater(Step step, Task task, Throwable e) {
        return tryLater(step, task.name(), e);
    }

    private Step once(Step step, boolean isNew, Task task, List<Object> arguments) {
        if (!isNew) throw unsure(step, task, step.begunAt().plus(ONCE_LIMIT));
        jobs.enterOutside(this::checkGoing);
        try {
            begin(step);
            String result;
            try {
                result = limited(() -> outside(task, arguments));
            } catch (Throwable e) {
                Logs.failed(work.action() + ": " + task.name(), e);
                throw unsure(step, task, now(Duration.ZERO));
            }
            return record(Optional.empty(), step.ended(StepState.DONE, result));
        } finally {
            jobs.leaveOutside();
        }
    }

    /**
     * A server that stood still for a while may already count as dead, with its job in other hands. So the last look
     * before something leaves the server is at the time of its own last report.
     */
    private void begin(Step step) {
        while (true) {
            while (!jobs.isFresh()) pause();
            record(Optional.empty(), step);
            if (jobs.isFresh()) return;
            if (!record(() -> journal.forget(work, step.position()))) throw new Halt(Why.LOST);
            steps.removeLast();
        }
    }

    private static <T> T limited(Callable<T> work) throws Throwable {
        var logCtx = Logs.current();
        var logCfg = Logs.config();
        var spanCtx = Telemetry.currentSpan();
        Callable<T> wrapped = () -> {
            var carrier = ScopedValue.where(Logs.CONFIG, logCfg).where(Logs.CONTEXT, logCtx);
            if (spanCtx != null) carrier = carrier.where(Telemetry.SPAN, spanCtx);
            return carrier.call(work::call);
        };
        var task = new FutureTask<>(wrapped);
        Thread.ofVirtual().name("blade-once").start(task);
        try {
            return task.get(ONCE_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw e.getCause();
        } finally {
            task.cancel(true);
        }
    }

    private String outside(Task task, List<Object> arguments) throws Exception {
        return ScopedValue.where(Database.READABLE, database).call(() -> task.run(arguments));
    }

    @Override
    public boolean ask(OptionalLong user, Optional<String> role, String question, Optional<Duration> limit) {
        return word(() -> {
            var input = new ArrayList<>();
            input.add(user.isPresent() ? user.getAsLong() : role.orElse(null));
            input.add(limit.map(Duration::toString).orElse(null));
            var step = next(Journal.Kind.ASK, question, JsonCodec.print(input));
            boolean isNew = position++ == steps.size();
            if (step.state() == StepState.DONE) return Boolean.valueOf(step.result().orElseThrow());
            long startNanos = System.nanoTime();
            var span = startStepSpan("ask", question, step.position());
            String logState = "asking";
            try {
                var until = isNew ? limit.map(this::now) : step.result().map(Instant::parse);
                if (!isNew && until.isPresent() && !now(Duration.ZERO).isBefore(until.get())) {
                    boolean ans = Boolean.valueOf(record(Optional.empty(), step.ended(StepState.DONE, "false")).result().orElseThrow());
                    logState = "done";
                    return ans;
                }
                throw rest(Standing.asking(user, role, question, until, step.position()), step.with(StepState.OPEN, until.map(Instant::toString)));
            } finally {
                finishStep(span, "ask", question, step.position(), logState, startNanos, false);
            }
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> Optional<T> hear(Class<T> type, Optional<String> key, Duration limit) {
        return word(() -> {
            if (type == null || limit == null) throw bug("hear", new IllegalArgumentException("hear needs a type and a duration"));
            if (key.isPresent() && key.get().isEmpty()) throw bug("hear", new IllegalArgumentException("hear needs a non-empty key"));
            var kind = Types.kindOf(type);
            var step = next(Journal.Kind.HEAR, key.orElse(""), JsonCodec.print(List.of(type.getName(), limit.toString())));
            boolean isNew = position++ == steps.size();
            if (step.state() == StepState.DONE) {
                return step.result().map(json -> (T) readHeard(kind, key, json));
            }
            long startNanos = System.nanoTime();
            var span = startStepSpan("hear", key.orElse(""), step.position());
            String logState = "listening";
            try {
                var until = isNew ? now(limit) : Instant.parse(step.result().orElseThrow());
                var open = isNew ? record(Optional.empty(), step.with(StepState.OPEN, Optional.of(until.toString()))) : step;
                var taken = record(() -> journal.takeMessage(work, open.position(), key));
                if (!taken.owned()) throw new Halt(Why.LOST);
                if (taken.value().isPresent()) {
                    remember(open.with(StepState.DONE, taken.value()));
                    logState = "done";
                    return Optional.of((T) readHeard(kind, key, taken.value().get()));
                }
                if (!now(Duration.ZERO).isBefore(until)) {
                    record(Optional.empty(), open.with(StepState.DONE, Optional.empty()));
                    logState = "done";
                    return Optional.empty();
                }
                leave(Standing.listening(key, until, open.position()));
                if (record(() -> journal.wakeIfMessageWaiting(work.id(), key))) jobs.wake();
                throw new Halt(Why.WRITTEN);
            } finally {
                finishStep(span, "hear", key.orElse(""), step.position(), logState, startNanos, false);
            }
        });
    }

    private Object readHeard(Types.Kind kind, Optional<String> key, String json) {
        try {
            return Types.fromRecord(kind, JsonCodec.parse(json), "message");
        } catch (Problem e) {
            throw misfit("gets another type from hear" + key.map(k -> " \"" + k + "\"").orElse("") + ": " + e.getMessage());
        }
    }

    /** Not waited for again when something is recorded after it. */
    @Override
    public void sleep(Duration duration) {
        word(() -> {
            var wake = Instant.parse(value(Journal.Kind.SLEEP, duration.toString(), () -> now(duration)));
            if (position == steps.size() && now(Duration.ZERO).isBefore(wake)) throw rest(Standing.sleeping("Sleeps until " + wake, wake));
            return null;
        });
    }

    @Override
    public Instant now() {
        return word(() -> Instant.parse(value(Journal.Kind.NOW, "now", () -> now(Duration.ZERO))));
    }

    @Override
    public String key() {
        return word(() -> value(Journal.Kind.KEY, "key", UUID::randomUUID));
    }

    @Override
    public <T> T think(Class<T> type, Optional<String> modelOverride, String question, List<String> toolNames) {
        return word(() -> {
            if (type == null || question == null) throw bug("think", new IllegalArgumentException("think needs a type and a question"));
            Types.kindOf(type);
            var tools = toolNames.stream().map(name -> jobs.tool(currentAction.group(), name)).flatMap(Optional::stream).toList();
            conversation.add(LlmClient.Message.user(question));
            String systemPrompt = Think.loadSystemPrompt(currentAction, type);
            String modelLabel = modelOverride.orElse("");

            for (int round = 0; round < Think.MAX_CALLS; round++) {
                String stepInput = JsonCodec.print(List.of(modelLabel, question, round));
                var step = next(Journal.Kind.RETRY, "think", stepInput);
                boolean isNew = position++ == steps.size();
                if (step.state() == StepState.OPEN) {
                    long startNanos = System.nanoTime();
                    var span = startStepSpan("retry", "think", step.position());
                    String logState = "open";
                    boolean err = false;
                    try {
                        final Step openStep = step;
                        step = inSpan(span, () -> executeModelTurn(openStep, isNew, modelOverride, systemPrompt, tools));
                        logState = Jobs.lower(step.state());
                        err = step.state() == StepState.PROBLEM;
                    } catch (Halt h) {
                        logState = left != State.WORKING ? Jobs.lower(left) : "halted";
                        throw h;
                    } catch (Throwable t) {
                        logState = "error";
                        err = true;
                        throw t;
                    } finally {
                        finishStep(span, "retry", "think", step.position(), logState, startNanos, err);
                    }
                }
                if (step.state() == StepState.PROBLEM) throw Problems.read(step.result().orElseThrow());
                var result = Think.decodeResult(step.result().orElseThrow());
                conversation.add(LlmClient.Message.assistant(result.text(), result.toolCalls()));

                if (result.toolCalls().isEmpty()) {
                    try {
                        return Think.parseAnswer(type, result.text());
                    } catch (Problem e) {
                        throw new Problem("Model answer does not fit " + type.getSimpleName() + ": " + e.getMessage());
                    }
                }

                for (var tc : result.toolCalls()) {
                    String toolOutput = executeTool(tc, tools);
                    conversation.add(LlmClient.Message.tool(tc.id(), tc.name(), toolOutput));
                }
            }
            throw new Problem("The model did not finish within " + Think.MAX_CALLS + " calls.");
        });
    }

    private Step executeModelTurn(Step step, boolean isNew, Optional<String> modelOverride, String systemPrompt, List<Action> tools) {
        Optional<Instant> waitUntil;
        try {
            waitUntil = Think.checkDailyLimit(database, jobs.settings(), work.user());
        } catch (Exception e) {
            throw bug("Checking model token limit", e);
        }
        if (waitUntil.isPresent()) {
            throw rest(Standing.sleepingWithAlert("Daily model token limit reached. Resumes at " + waitUntil.get(), waitUntil.get()), step);
        }

        jobs.enterOutside(this::checkGoing);
        try {
            if (isNew) record(Optional.empty(), step);
            else if (work.id() != 0 && step.tries() > 0) jobs.events().retry(work.id());

            long modelStartEpoch = Telemetry.epochNanosNow();
            var result = ScopedValue.where(SHOWER, this::emitShow).call(() -> {
                if (jobs.fakeModel().isPresent()) {
                    return Think.runFakeModel(jobs.fakeModel().get(), jobs, currentAction.group(), conversation);
                }
                var endpoint = LlmClient.resolve(jobs.settings(), modelOverride);
                var specs = Think.toolSpecs(tools, work.user());
                return LlmClient.call(endpoint, systemPrompt, conversation, specs);
            });
            recordModelSpan(modelStartEpoch, result);
            Think.recordModelCall(database, work.id(), step.position(), work.user(), result);
            return record(Optional.empty(), step.ended(StepState.DONE, Think.encodeResult(result)));
        } catch (Halt e) {
            throw e;
        } catch (SettingsStore.Unset e) {
            throw rest(Standing.unset(e.setting, e.getMessage()));
        } catch (Problem e) {
            return record(Optional.empty(), step.ended(StepState.PROBLEM, Problems.record(e)));
        } catch (Throwable e) {
            if (e instanceof LlmClient.StreamException se && (se.inputTokens() > 0 || se.outputTokens() > 0)) {
                Think.recordModelCall(database, work.id(), step.position(), work.user(),
                        new LlmClient.Result("", List.of(), se.model(), se.inputTokens(), se.outputTokens(), se.durationMs()));
            }
            if (work.id() != 0) jobs.events().retry(work.id());
            return tryLater(step.tried(step.tries() + 1), "think", e);
        } finally {
            jobs.leaveOutside();
        }
    }

    private String executeTool(LlmClient.ToolCall tc, List<Action> tools) {
        var found = tools.stream().filter(tool -> tool.tool().equals(tc.name())).findFirst();
        if (found.isEmpty()) return "Error: tool '" + tc.name() + "' is not allowed here.";
        var toolAction = found.get();
        if (!toolAction.allows(work.user())) {
            return "Error: you are not allowed to call " + toolAction.tool() + ".";
        }
        Object[] parsedArgs;
        try {
            parsedArgs = ScopedValue.where(Uploads.STORE, database.service(FilesStore.class)).where(Uploads.CALLER, work.user())
                    .call(() -> toolAction.fields().arguments(tc.arguments()));
        } catch (Problem e) {
            return "Error: " + e.getMessage();
        } catch (Exception e) {
            throw bug(toolAction.name(), e);
        }
        if (toolAction.isJob()) {
            var caller = currentAction;
            currentAction = toolAction; // its think has its own tools and prompt
            var request = work.request().map(Bridge::deserializeRequest).orElseGet(() -> Bridge.newRequest("", Map.of(), Map.of(), ""));
            try {
                return ScopedValue.where(Uploads.STORE, database.service(FilesStore.class)).where(Uploads.CALLER, work.user())
                        .call(() -> toolAction.run(parsedArgs, Bridge.newJob(this), work.user().orElse(null), request));
            } catch (Problem e) {
                return "Error: " + e.getMessage();
            } catch (Halt e) {
                throw e;
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw bug(toolAction.name(), e);
            } finally {
                currentAction = caller;
            }
        }
        String input = JsonCodec.print(tc.arguments());
        var step = next(Journal.Kind.SAVE, toolAction.name(), input);
        position++;
        if (step.state() == StepState.OPEN) {
            var givenList = new ArrayList<Object>();
            work.user().ifPresent(givenList::add);
            if (toolAction.takes(dev.bladejava.Request.class)) {
                givenList.add(work.request().map(Bridge::deserializeRequest).orElseGet(() -> Bridge.newRequest("", Map.of(), Map.of(), "")));
            }
            Object[] given = givenList.toArray();
            long startNanos = System.nanoTime();
            var span = startStepSpan("save", toolAction.name(), step.position());
            String logState = "open";
            boolean err = false;
            try {
                final Step openStep = step;
                step = inSpan(span, () -> saveTool(openStep, toolAction, parsedArgs, given));
                logState = Jobs.lower(step.state());
                err = step.state() == StepState.PROBLEM;
            } catch (Halt h) {
                logState = left != State.WORKING ? Jobs.lower(left) : "halted";
                throw h;
            } catch (Throwable t) {
                logState = "error";
                err = true;
                throw t;
            } finally {
                finishStep(span, "save", toolAction.name(), step.position(), logState, startNanos, err);
            }
        }
        if (step.state() == StepState.PROBLEM) return "Error: " + Problems.read(step.result().orElseThrow()).getMessage();
        return step.result().orElse("null");
    }

    private Step saveTool(Step step, Action toolAction, Object[] parsedArgs, Object[] given) {
        while (true) {
            try {
                var saved = database.save(toolAction.name(), work.user(), () -> {
                    Step ended;
                    try {
                        var result = toolAction.run(parsedArgs, given);
                        if (Database.CURRENT.get().failure != null) throw Database.CURRENT.get().failure;
                        ended = step.ended(StepState.DONE, result);
                    } catch (Problem e) {
                        Database.undo(e);
                        ended = step.ended(StepState.PROBLEM, Problems.record(e));
                    }
                    return new Saved(ended, write(Optional.empty(), ended));
                });
                written(saved.written, saved.step);
                return saved.step;
            } catch (Halt e) {
                throw e;
            } catch (SettingsStore.Unset e) {
                throw rest(Standing.unset(e.setting, e.getMessage()), step);
            } catch (Database.Busy e) {
                pause();
            } catch (Throwable e) {
                if (!Database.wasAway(e) || work.id() == 0) throw bug(toolAction.name(), e);
                pause();
            }
        }
    }

    /** The text of something that is made once and recorded. */
    private String value(Journal.Kind kind, String name, Supplier<?> make) {
        var step = next(kind, name, "[]");
        if (position++ == steps.size()) {
            String stepKind = kind.name().toLowerCase(Locale.ROOT);
            long startNanos = System.nanoTime();
            var span = startStepSpan(stepKind, name, step.position());
            final Step openStep = step;
            step = inSpan(span, () -> later(openStep.ended(StepState.DONE, JsonCodec.print(make.get().toString()))));
            finishStep(span, stepKind, name, step.position(), "done", startNanos, false);
        }
        return (String) JsonCodec.parse(step.result().orElseThrow());
    }

    private Telemetry.ActiveSpan startStepSpan(String stepKind, String stepName, int pos) {
        var telemetry = jobs.telemetry();
        if (telemetry == null) return null;
        var attrs = new ArrayList<Map<String, Object>>(5);
        attrs.add(Telemetry.strAttr("blade.job.action", work.action()));
        attrs.add(Telemetry.strAttr("blade.step.kind", stepKind));
        attrs.add(Telemetry.strAttr("blade.step.name", stepName));
        attrs.add(Telemetry.intAttr("blade.step.position", pos));
        if (work.id() > 0) attrs.add(Telemetry.intAttr("blade.job.id", work.id()));
        return telemetry.startSpan("step " + stepKind + " " + stepName, Telemetry.KIND_INTERNAL, Telemetry.currentSpan(), attrs);
    }

    private void finishStep(Telemetry.ActiveSpan span, String stepKind, String stepName, int pos, String state, long startNanos, boolean error) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        Logs.step(work.action(), stepName, stepKind, pos, state, elapsedMs);
        if (span != null) {
            span.attr("blade.step.state", state);
            if (work.id() > 0) span.attr("blade.job.id", work.id());
            if (error) span.error();
            span.end();
        }
    }

    private <T> T inSpan(Telemetry.ActiveSpan span, Supplier<T> body) {
        return span == null ? body.get() : ScopedValue.where(Telemetry.SPAN, span.context).call(body::get);
    }

    private void recordModelSpan(long startEpochNanos, LlmClient.Result result) {
        var telemetry = jobs.telemetry();
        if (telemetry == null) return;
        var attrs = new ArrayList<Map<String, Object>>(4);
        attrs.add(Telemetry.strAttr("gen_ai.request.model", result.model()));
        attrs.add(Telemetry.intAttr("gen_ai.usage.input_tokens", result.inputTokens()));
        attrs.add(Telemetry.intAttr("gen_ai.usage.output_tokens", result.outputTokens()));
        if (work.id() > 0) attrs.add(Telemetry.intAttr("blade.job.id", work.id()));
        telemetry.recordSpan("gen_ai.chat " + result.model(), Telemetry.KIND_CLIENT, Telemetry.currentSpan(),
                startEpochNanos, result.durationMs(), attrs, true);
    }

    /** By the clock of the database, which all servers share. */
    private Instant now(Duration later) {
        return record(journal::now).plus(later);
    }

    // ---- The record

    /** The recorded step at this position, or a new one that has not begun. */
    private Step next(Journal.Kind kind, String name, String input) {
        var step = new Step(position, kind, name, input, StepState.OPEN, Optional.empty(), 0, Instant.now());
        if (position == MAX_STEPS) throw misfit("takes more than " + MAX_STEPS + " steps");
        if (bytes > MAX_BYTES) throw misfit("has more than 20 MB of results. Keep large ones in a table and return their id");
        if (position == steps.size()) return step;
        var recorded = steps.get(position);
        if (recorded.isSameWorkAs(step)) return recorded;
        throw misfit("did " + describe(recorded) + ", would now do " + describe(step));
    }

    /** Written together with whatever comes next. */
    private Step later(Step step) {
        unsaved.add(step);
        remember(step);
        return step;
    }

    private Step record(Optional<Standing> leave, Step step) {
        written(record(() -> write(leave, step)), step);
        return step;
    }

    private void leave(Standing standing, Step... steps) {
        written(record(() -> write(Optional.of(standing), steps)), steps);
        left = standing.state();
        if (work.id() != 0) jobs.events().state(work.id(), standing);
        if (standing.alertNow()) jobs.wake();
        else if (standing.wakeAt().isPresent()) jobs.wakeSoon(standing.wakeAt().get());
    }

    private Written write(Optional<Standing> leave, Step... steps) {
        var all = new ArrayList<>(unsaved);
        all.addAll(List.of(steps));
        var written = journal.write(work, all, leave).orElseThrow(() -> new Halt(work.id() == 0 ? Why.TAKEN : Why.LOST));
        if (leave.isEmpty() && written.steps() < all.size()) throw new Halt(Why.AGAIN);
        return written;
    }

    private void written(Written written, Step... steps) {
        var flushed = new ArrayList<>(unsaved);
        flushed.addAll(List.of(steps));
        unsaved.clear();
        for (var step : steps) remember(step);
        if (work.id() == 0) work = new Work(written.id(), 0, work.action(), work.key(), work.caller(), work.input(), work.request());
        recorded.complete(work.id());
        if (work.id() != 0) {
            for (var step : flushed) jobs.events().step(work.id(), step);
        }
    }

    private void remember(Step step) {
        if (step.position() < steps.size()) steps.set(step.position(), step);
        else steps.add(step);
        bytes += size(step);
    }

    private static int size(Step step) {
        return step.result().map(String::length).orElse(0);
    }

    /** A statement of Blade's own. While the database is away, a job waits: what it did outside must not be forgotten. */
    private <T> T record(Callable<T> statement) {
        while (true) {
            try {
                return database.statement(statement);
            } catch (Halt e) {
                throw e;
            } catch (Exception e) {
                if (!Database.wasAway(e) || work.id() == 0) throw new IllegalStateException("Recording a step failed", e);
                Logs.LOG.log(Level.WARNING, "The database is away. Job {0} waits for it.", String.valueOf(work.id()));
                pause();
            }
        }
    }

    private void pause() {
        checkGoing();
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            throw new Halt(Why.CLOSING);
        }
    }

    private static String describe(Step step) {
        if (step.kind() == Journal.Kind.HEAR) return step.name().isEmpty() ? "hear" : "hear \"" + step.name() + '"';
        var arguments = step.kind() == Journal.Kind.ASK ? "" : step.input().substring(1, step.input().length() - 1);
        return Jobs.lower(step.kind()) + " " + (step.kind() == Journal.Kind.ASK ? '"' + step.name() + '"' : step.name()) + (arguments.isEmpty() ? "" : " (" + arguments + ")");
    }
}
