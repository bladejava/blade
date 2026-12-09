package dev.bladejava;

import dev.bladejava.internal.spi.Engine;
import dev.bladejava.internal.spi.JobRecorder;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * One call of a {@code @Write} method that may take days. Take it as the first parameter.
 *
 * <p>After a restart the method runs again from the top, and everything that already finished is answered from the
 * record. So between these calls the method may only decide; whatever it does or looks up goes through one of them.
 * Pass {@code save}, {@code retry} and {@code once} a method and its arguments, as in
 * {@code job.once(this::payBack, payment, cents)}: the record shows the method and the arguments.
 */
public final class Job {

    private final JobRecorder recorder;
    private final Optional<String> modelOverride;

    Job(JobRecorder recorder) {
        this(recorder, Optional.empty());
    }

    private Job(JobRecorder recorder, Optional<String> modelOverride) {
        this.recorder = recorder;
        this.modelOverride = modelOverride;
    }

    /** Waits for an admin's yes or no, for days if needed. */
    public boolean ask(String question) {
        return recorder.ask(OptionalLong.empty(), Optional.empty(), question, Optional.empty());
    }

    /** Waits for an admin's yes or no. No answer in time is a no. */
    public boolean ask(String question, Duration limit) {
        return recorder.ask(OptionalLong.empty(), Optional.empty(), question, Optional.of(limit));
    }

    /** Waits for the yes or no of one user, for days if needed. */
    public boolean ask(long userId, String question) {
        return recorder.ask(OptionalLong.of(userId), Optional.empty(), question, Optional.empty());
    }

    /** Waits for the yes or no of one user. No answer in time is a no. */
    public boolean ask(long userId, String question, Duration limit) {
        return recorder.ask(OptionalLong.of(userId), Optional.empty(), question, Optional.of(limit));
    }

    /** Waits for the yes or no of anyone with this role or an admin, for days if needed. */
    public boolean ask(String role, String question) {
        if (role == null || role.isBlank()) throw new IllegalArgumentException("Role must not be blank");
        return recorder.ask(OptionalLong.empty(), Optional.of(role), question, Optional.empty());
    }

    /** Waits for the yes or no of anyone with this role or an admin. No answer in time is a no. */
    public boolean ask(String role, String question, Duration limit) {
        if (role == null || role.isBlank()) throw new IllegalArgumentException("Role must not be blank");
        return recorder.ask(OptionalLong.empty(), Optional.of(role), question, Optional.of(limit));
    }

    /** Waits for the next message from the user who started this job. Empty when none comes in time. */
    public Optional<String> hear(Duration limit) {
        return recorder.hear(String.class, Optional.empty(), limit);
    }

    /** Waits for a value passed to {@link #say} with this key. Empty when none comes in time. */
    public <T> Optional<T> hear(Class<T> type, String key, Duration limit) {
        return recorder.hear(type, Optional.of(key), limit);
    }

    /** Sends a value to whichever job listens for this key, as part of the transaction that this is called in. */
    public static void say(String key, Object value) {
        Engine.get().jobSay(key, value);
    }

    /** Sends live text to whoever is watching this job's event stream. Works inside {@code retry} and is not recorded. */
    public static void show(String text) {
        Engine.get().jobShow(text);
    }

    public void sleep(Duration duration) {
        recorder.sleep(duration);
    }

    /** The time, and the same time again after a restart. */
    public Instant now() {
        return recorder.now();
    }

    /** A new unique text at each call, and the same one again after a restart. For an API that ignores repeats. */
    public String key() {
        return recorder.key();
    }

    /** Uses another model for the next {@link #think} call, such as {@code job.model("deepseek/deepseek-chat").think(...)}. */
    public Job model(String model) {
        if (model == null || model.isBlank()) throw new IllegalArgumentException("Model name must not be blank");
        return new Job(recorder, Optional.of(model.strip()));
    }

    /** Lets a model answer using the named {@code @Read}/{@code @Write} actions as tools, continuing this job's conversation. */
    public String think(String question, String... tools) {
        return recorder.think(String.class, modelOverride, question, tools == null ? List.of() : List.of(tools));
    }

    /** Lets a model answer with a typed value (such as a record), using the named actions as tools. */
    public <T> T think(Class<T> type, String question, String... tools) {
        return recorder.think(type, modelOverride, question, tools == null ? List.of() : List.of(tools));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    @SuppressWarnings("unchecked")
    public <R> R save(Returns0<R> method) {
        return (R) recorder.call(JobRecorder.Kind.SAVE, method, List.of());
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    public void save(Does0 method) {
        recorder.call(JobRecorder.Kind.SAVE, method, List.of());
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    @SuppressWarnings("unchecked")
    public <A, R> R save(Returns1<A, R> method, A a) {
        return (R) recorder.call(JobRecorder.Kind.SAVE, method, arguments(a));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    public <A> void save(Does1<A> method, A a) {
        recorder.call(JobRecorder.Kind.SAVE, method, arguments(a));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    @SuppressWarnings("unchecked")
    public <A, B, R> R save(Returns2<A, B, R> method, A a, B b) {
        return (R) recorder.call(JobRecorder.Kind.SAVE, method, arguments(a, b));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    public <A, B> void save(Does2<A, B> method, A a, B b) {
        recorder.call(JobRecorder.Kind.SAVE, method, arguments(a, b));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    @SuppressWarnings("unchecked")
    public <A, B, C, R> R save(Returns3<A, B, C, R> method, A a, B b, C c) {
        return (R) recorder.call(JobRecorder.Kind.SAVE, method, arguments(a, b, c));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    public <A, B, C> void save(Does3<A, B, C> method, A a, B b, C c) {
        recorder.call(JobRecorder.Kind.SAVE, method, arguments(a, b, c));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    @SuppressWarnings("unchecked")
    public <A, B, C, D, R> R save(Returns4<A, B, C, D, R> method, A a, B b, C c, D d) {
        return (R) recorder.call(JobRecorder.Kind.SAVE, method, arguments(a, b, c, d));
    }

    /** Changes or reads the program's own database. The method and its record are one transaction, so it happens exactly once. */
    public <A, B, C, D> void save(Does4<A, B, C, D> method, A a, B b, C c, D d) {
        recorder.call(JobRecorder.Kind.SAVE, method, arguments(a, b, c, d));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    @SuppressWarnings("unchecked")
    public <R> R retry(Returns0<R> method) {
        return (R) recorder.call(JobRecorder.Kind.RETRY, method, List.of());
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    public void retry(Does0 method) {
        recorder.call(JobRecorder.Kind.RETRY, method, List.of());
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    @SuppressWarnings("unchecked")
    public <A, R> R retry(Returns1<A, R> method, A a) {
        return (R) recorder.call(JobRecorder.Kind.RETRY, method, arguments(a));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    public <A> void retry(Does1<A> method, A a) {
        recorder.call(JobRecorder.Kind.RETRY, method, arguments(a));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    @SuppressWarnings("unchecked")
    public <A, B, R> R retry(Returns2<A, B, R> method, A a, B b) {
        return (R) recorder.call(JobRecorder.Kind.RETRY, method, arguments(a, b));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    public <A, B> void retry(Does2<A, B> method, A a, B b) {
        recorder.call(JobRecorder.Kind.RETRY, method, arguments(a, b));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    @SuppressWarnings("unchecked")
    public <A, B, C, R> R retry(Returns3<A, B, C, R> method, A a, B b, C c) {
        return (R) recorder.call(JobRecorder.Kind.RETRY, method, arguments(a, b, c));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    public <A, B, C> void retry(Does3<A, B, C> method, A a, B b, C c) {
        recorder.call(JobRecorder.Kind.RETRY, method, arguments(a, b, c));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    @SuppressWarnings("unchecked")
    public <A, B, C, D, R> R retry(Returns4<A, B, C, D, R> method, A a, B b, C c, D d) {
        return (R) recorder.call(JobRecorder.Kind.RETRY, method, arguments(a, b, c, d));
    }

    /** Does something outside that may be repeated: after a crash or an error it is done again with the same arguments. */
    public <A, B, C, D> void retry(Does4<A, B, C, D> method, A a, B b, C c, D d) {
        recorder.call(JobRecorder.Kind.RETRY, method, arguments(a, b, c, d));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    @SuppressWarnings("unchecked")
    public <R> R once(Returns0<R> method) {
        return (R) recorder.call(JobRecorder.Kind.ONCE, method, List.of());
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    public void once(Does0 method) {
        recorder.call(JobRecorder.Kind.ONCE, method, List.of());
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    @SuppressWarnings("unchecked")
    public <A, R> R once(Returns1<A, R> method, A a) {
        return (R) recorder.call(JobRecorder.Kind.ONCE, method, arguments(a));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    public <A> void once(Does1<A> method, A a) {
        recorder.call(JobRecorder.Kind.ONCE, method, arguments(a));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    @SuppressWarnings("unchecked")
    public <A, B, R> R once(Returns2<A, B, R> method, A a, B b) {
        return (R) recorder.call(JobRecorder.Kind.ONCE, method, arguments(a, b));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    public <A, B> void once(Does2<A, B> method, A a, B b) {
        recorder.call(JobRecorder.Kind.ONCE, method, arguments(a, b));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    @SuppressWarnings("unchecked")
    public <A, B, C, R> R once(Returns3<A, B, C, R> method, A a, B b, C c) {
        return (R) recorder.call(JobRecorder.Kind.ONCE, method, arguments(a, b, c));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    public <A, B, C> void once(Does3<A, B, C> method, A a, B b, C c) {
        recorder.call(JobRecorder.Kind.ONCE, method, arguments(a, b, c));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    @SuppressWarnings("unchecked")
    public <A, B, C, D, R> R once(Returns4<A, B, C, D, R> method, A a, B b, C c, D d) {
        return (R) recorder.call(JobRecorder.Kind.ONCE, method, arguments(a, b, c, d));
    }

    /** Does something outside that must not happen twice. If it may have happened, the job stops until a person says so. */
    public <A, B, C, D> void once(Does4<A, B, C, D> method, A a, B b, C c, D d) {
        recorder.call(JobRecorder.Kind.ONCE, method, arguments(a, b, c, d));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <R> void start(String key, Returns1<Job, R> method) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, List.of());
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static void start(String key, Does1<Job> method) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, List.of());
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <R> void start(String key, Returns2<Job, User, R> method) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, List.of());
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static void start(String key, Does2<Job, User> method) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, List.of());
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, R> void start(String key, Returns2<Job, A, R> method, A a) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A> void start(String key, Does2<Job, A> method, A a) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a));
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, R> void start(String key, Returns3<Job, User, A, R> method, A a) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a));
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <A> void start(String key, Does3<Job, User, A> method, A a) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, B, R> void start(String key, Returns3<Job, A, B, R> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, B> void start(String key, Does3<Job, A, B> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b));
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, R> void start(String key, Returns4<Job, User, A, B, R> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b));
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B> void start(String key, Does4<Job, User, A, B> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, B, C, R> void start(String key, Returns4<Job, A, B, C, R> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b, c));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, B, C> void start(String key, Does4<Job, A, B, C> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b, c));
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C, R> void start(String key, Returns5<Job, User, A, B, C, R> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b, c));
    }

    /** Starts a job as the caller, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C> void start(String key, Does5<Job, User, A, B, C> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b, c));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, B, C, D, R> void start(String key, Returns5<Job, A, B, C, D, R> method, A a, B b, C c, D d) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b, c, d));
    }

    /** Starts a job, as part of the transaction that this is called in. The same key starts it once. The method is a {@code @Write} with a Job. */
    public static <A, B, C, D> void start(String key, Does5<Job, A, B, C, D> method, A a, B b, C c, D d) {
        Engine.get().jobStart(key, OptionalLong.empty(), method, arguments(a, b, c, d));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <R> void start(String key, long userId, Returns1<Job, R> method) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, List.of());
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static void start(String key, long userId, Does1<Job> method) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, List.of());
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <R> void start(String key, long userId, Returns2<Job, User, R> method) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, List.of());
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static void start(String key, long userId, Does2<Job, User> method) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, List.of());
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, R> void start(String key, long userId, Returns2<Job, A, R> method, A a) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A> void start(String key, long userId, Does2<Job, A> method, A a) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, R> void start(String key, long userId, Returns3<Job, User, A, R> method, A a) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A> void start(String key, long userId, Does3<Job, User, A> method, A a) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, R> void start(String key, long userId, Returns3<Job, A, B, R> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B> void start(String key, long userId, Does3<Job, A, B> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, R> void start(String key, long userId, Returns4<Job, User, A, B, R> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B> void start(String key, long userId, Does4<Job, User, A, B> method, A a, B b) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C, R> void start(String key, long userId, Returns4<Job, A, B, C, R> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b, c));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C> void start(String key, long userId, Does4<Job, A, B, C> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b, c));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C, R> void start(String key, long userId, Returns5<Job, User, A, B, C, R> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b, c));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C> void start(String key, long userId, Does5<Job, User, A, B, C> method, A a, B b, C c) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b, c));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C, D, R> void start(String key, long userId, Returns5<Job, A, B, C, D, R> method, A a, B b, C c, D d) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b, c, d));
    }

    /** Starts a job as this user, as part of the transaction that this is called in. The same key starts it once. */
    public static <A, B, C, D> void start(String key, long userId, Does5<Job, A, B, C, D> method, A a, B b, C c, D d) {
        Engine.get().jobStart(key, OptionalLong.of(userId), method, arguments(a, b, c, d));
    }

    /** Unlike List.of, takes null, so that the error can name the argument. */
    private static List<Object> arguments(Object... values) {
        return Arrays.asList(values);
    }

    @FunctionalInterface
    public interface Returns0<R> extends Serializable {
        R call() throws Exception;
    }

    @FunctionalInterface
    public interface Does0 extends Serializable {
        void call() throws Exception;
    }

    @FunctionalInterface
    public interface Returns1<A, R> extends Serializable {
        R call(A a) throws Exception;
    }

    @FunctionalInterface
    public interface Does1<A> extends Serializable {
        void call(A a) throws Exception;
    }

    @FunctionalInterface
    public interface Returns2<A, B, R> extends Serializable {
        R call(A a, B b) throws Exception;
    }

    @FunctionalInterface
    public interface Does2<A, B> extends Serializable {
        void call(A a, B b) throws Exception;
    }

    @FunctionalInterface
    public interface Returns3<A, B, C, R> extends Serializable {
        R call(A a, B b, C c) throws Exception;
    }

    @FunctionalInterface
    public interface Does3<A, B, C> extends Serializable {
        void call(A a, B b, C c) throws Exception;
    }

    @FunctionalInterface
    public interface Returns4<A, B, C, D, R> extends Serializable {
        R call(A a, B b, C c, D d) throws Exception;
    }

    @FunctionalInterface
    public interface Does4<A, B, C, D> extends Serializable {
        void call(A a, B b, C c, D d) throws Exception;
    }

    @FunctionalInterface
    public interface Returns5<A, B, C, D, E, R> extends Serializable {
        R call(A a, B b, C c, D d, E e) throws Exception;
    }

    @FunctionalInterface
    public interface Does5<A, B, C, D, E> extends Serializable {
        void call(A a, B b, C c, D d, E e) throws Exception;
    }
}
