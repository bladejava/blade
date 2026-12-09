package dev.bladejava.internal.model;

import dev.bladejava.Blade;
import dev.bladejava.Cache;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Json;
import dev.bladejava.Problem;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.Secret;
import dev.bladejava.Settings;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Write;

import java.util.Optional;
import java.util.Set;

/** What the program's code may call outside itself, which depends on where it runs. */
public final class Library {
    /** A job's body runs again after a restart. A transaction may run twice. */
    public enum Place { JOB, TRANSACTION, ANYWHERE_ELSE }

    private static final Set<String> BLADE = Set.of("Job", "Problem", "Json", "User", "Request", "Response", "Secret", "Upload");
    private static final Set<String> COMPUTING = Set.of("java.math", "java.text", "java.nio.charset", "java.util", "java.util.function",
            "java.util.stream", "java.util.regex", "java.time", "java.time.chrono", "java.time.format", "java.time.temporal", "java.time.zone", "java.util.logging", "org.slf4j");
    private static final Set<String> COMPUTING_CLASSES = Set.of("java.net.URI", "java.net.URLEncoder", "java.net.URLDecoder", "java.lang.System$Logger",
            "java.lang.System$Logger$Level");
    private static final Set<String> SECRETS = Set.of("java.security", "java.security.spec", "javax.crypto", "javax.crypto.spec");
    private static final Set<String> LANG = Set.of("Object", "String", "StringBuilder", "StringBuffer", "CharSequence", "Comparable",
            "Iterable", "Appendable", "AutoCloseable", "Runnable", "Math", "StrictMath", "Number", "Integer", "Long", "Short", "Byte", "Double",
            "Float", "Boolean", "Character", "Enum", "Record", "StackTraceElement");
    private static final Set<String> LANG_METHODS = Set.of("System.arraycopy", "System.lineSeparator", "IO.print", "IO.println",
            "System.getLogger", "Class.getName", "Class.getSimpleName", "Class.isInstance", "Class.cast");
    private static final Set<String> NOT_COMPUTING = Set.of("java.lang.Object.wait", "java.lang.Object.notify", "java.lang.Object.notifyAll",
            "java.util.Scanner", "java.util.Formatter", "java.util.Timer", "java.util.TimerTask", "java.util.ServiceLoader", "java.util.ResourceBundle");
    private static final Set<String> PARALLEL = Set.of("parallel", "parallelStream");

    private static final Set<String> CLOCK = Set.of("java.lang.System.currentTimeMillis", "java.lang.System.nanoTime",
            "java.time.Clock", "java.time.InstantSource", "java.util.Calendar", "java.util.GregorianCalendar");
    private static final Set<String> RANDOM = Set.of("java.lang.Math.random", "java.lang.StrictMath.random", "java.util.UUID.randomUUID",
            "java.util.Collections.shuffle", "java.util.Random", "java.util.SplittableRandom", "java.util.concurrent.ThreadLocalRandom",
            "java.security.SecureRandom");
    private static final Set<String> MACHINE = Set.of("java.lang.System.getenv", "java.lang.System.getProperty",
            "java.time.ZoneId.systemDefault", "java.util.TimeZone.getDefault");
    private static final Set<String> ANY_ORDER = Set.of("java.util.Set.of", "java.util.Set.copyOf", "java.util.Map.of", "java.util.Map.ofEntries",
            "java.util.Map.copyOf", "java.util.stream.Collectors.toUnmodifiableSet", "java.util.stream.Collectors.toUnmodifiableMap");

    private Library() {}

    /** Why this method may not be called there and what to do instead, or empty when it may. */
    public static Optional<String> refusal(Place place, Class<?> type, String method, boolean hasArguments) {
        var name = type.getName() + "." + method;
        return switch (place) {
            case ANYWHERE_ELSE -> Optional.empty();
            case TRANSACTION -> inTransaction(type, name, hasArguments);
            case JOB -> inJob(type, name, hasArguments);
        };
    }

    private static Optional<String> inTransaction(Class<?> type, String name, boolean hasArguments) {
        if (type == Db.class || type == Settings.class || type == Cache.class) return Optional.empty();
        if (isClock(type, name, hasArguments)) return Optional.of("The clock is Blade's, so a test can move it. Use Db.now() or SQL now().");
        if (isRandom(type, name) || MACHINE.contains(name) || computes(type, name) || SECRETS.contains(type.getPackageName())) {
            return Optional.empty();
        }
        return Optional.of("A transaction that collides with another is undone and runs again, so it may only compute and use the database. "
                + "Move this to a method called through job.retry, or job.once if it must not happen twice. "
                + "A @Write gets a Job as its first parameter.");
    }

    private static Optional<String> inJob(Class<?> type, String name, boolean hasArguments) {
        if (type == Db.class) return Optional.of("Move this to a method called through job.save, as in job.save(this::method, argument).");
        if (name.equals("dev.bladejava.Upload.delete")) return Optional.of("Move this to a method called through job.save, as in job.save(this::method, argument).");
        if (type == Settings.class) return Optional.of("Settings can change after a restart. Move Settings.get to a method called through job.save or job.retry.");
        if (type == Cache.class) return Optional.of("A Cache is empty after a restart. Move Cache access to a method called through job.save or job.retry.");
        if (isClock(type, name, hasArguments)) return Optional.of("After a restart the time is another one. Use job.now().");
        if (isRandom(type, name)) return Optional.of("After a restart it gives something else. Use job.key() for a unique text, or move this to a method called through job.retry.");
        if (name.equals("java.lang.Thread.sleep")) return Optional.of("Use job.sleep, which goes on after a restart.");
        if (hasArguments && ANY_ORDER.contains(name)) return Optional.of("Its order changes with every start. Use List.of, a LinkedHashSet or a LinkedHashMap.");
        if (!MACHINE.contains(name) && computes(type, name)) return Optional.empty();
        return Optional.of("The body of a job runs again after a restart, so it may only decide. Move this to a method called through "
                + "job.retry, or job.once if it must not happen twice.");
    }

    private static boolean isClock(Class<?> type, String name, boolean hasArguments) {
        return has(CLOCK, type, name) || type.getPackageName().startsWith("java.time") && name.endsWith(".now")
                || name.equals("java.util.Date.<init>") && !hasArguments;
    }

    private static boolean isRandom(Class<?> type, String name) {
        return has(RANDOM, type, name) || type.getPackageName().equals("java.util.random");
    }

    private static boolean computes(Class<?> type, String name) {
        var method = name.substring(type.getName().length() + 1);
        if (type.isArray() || Throwable.class.isAssignableFrom(type)) return true;
        if (has(NOT_COMPUTING, type, name) || PARALLEL.contains(method)) return false;
        if (COMPUTING_CLASSES.contains(type.getName())) return true;
        return switch (type.getPackageName()) {
            case "dev.bladejava" -> BLADE.contains(outermost(type).getSimpleName());
            case "java.lang" -> LANG.contains(outermost(type).getSimpleName()) || LANG_METHODS.contains(type.getSimpleName() + "." + method);
            case "java.io" -> type == java.io.PrintStream.class && !method.equals("<init>"); // System.out
            case "java.util.concurrent" -> type == java.util.concurrent.TimeUnit.class && (method.startsWith("to") || method.equals("convert"));
            default -> COMPUTING.contains(type.getPackageName());
        };
    }

    private static Class<?> outermost(Class<?> type) {
        return type.getNestHost();
    }

    private static boolean has(Set<String> names, Class<?> type, String name) {
        return names.contains(type.getName()) || names.contains(name);
    }
}
