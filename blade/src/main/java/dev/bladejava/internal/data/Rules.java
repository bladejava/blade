package dev.bladejava.internal.data;

import dev.bladejava.Cache;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Mail;
import dev.bladejava.Paging;
import dev.bladejava.Pure;
import dev.bladejava.Read;
import dev.bladejava.Secret;
import dev.bladejava.Settings;
import dev.bladejava.User;
import dev.bladejava.Who;
import dev.bladejava.Write;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.Calls;
import dev.bladejava.internal.model.Code;
import dev.bladejava.internal.model.Library;
import dev.bladejava.internal.model.Program;
import dev.bladejava.internal.model.SettingsNaming;
import dev.bladejava.internal.model.Task;
import dev.bladejava.internal.model.ToolLookup;
import dev.bladejava.internal.model.Types;

import dev.bladejava.internal.model.Code.Target;
import dev.bladejava.internal.model.Library.Place;
import java.lang.classfile.Attributes;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.random.RandomGenerator;

/** What the program's code must keep to, so that a restart loses nothing and a job can be continued. */
public final class Rules {
    private static final List<Class<?>> CHANGING = List.of(Collection.class, Map.class, StringBuilder.class, StringBuffer.class,
            RandomGenerator.class, Date.class, Calendar.class);
    /** Where each word runs the method it is given. */
    private static final Map<String, Place> WORDS =
            Map.of("save", Place.TRANSACTION, "retry", Place.ANYWHERE_ELSE, "once", Place.ANYWHERE_ELSE, "start", Place.JOB);
    private static final List<Class<?>> IMMUTABLE = List.of(List.of().getClass(), List.of(1).getClass(), Map.of().getClass(),
            Map.of(1, 1).getClass(), Set.of().getClass(), Set.of(1).getClass());

    /** A method that was looked at, and where it runs; for the body of a job also of which class, because think finds its tools there. */
    private record Visit(Target target, Place place, boolean inInit, String group) {}

    /** A statement, and where it is written. */
    public record Found(String where, Query query) {}

    private final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Path> places;
    private final List<Class<?>> objects; // the classes of the program's objects
    private final Code code;
    private final Set<Visit> visited = new HashSet<>();
    private final Set<String> mistakes = new LinkedHashSet<>();
    private final Map<String, Task.Shape> tasks = new HashMap<>();
    private final Set<Found> queries = new LinkedHashSet<>();
    private final Set<Class<?>> settingTypes = new LinkedHashSet<>();
    private final Set<String> roles = new TreeSet<>();
    private final Map<String, Action> actionsByName = new HashMap<>();
    private String group = ""; // of the action that is looked at

    /** Looks at everything the actions use. */
    public Rules(Collection<Action> actions, Program program) {
        places = program.places();
        settingTypes.addAll(program.settingTypes());
        for (var action : actions) actionsByName.put(action.name(), action);
        for (var object : program.objects()) checkObject(object);
        for (var login : program.logins().values()) checkObject(login);
        for (var hook : program.onSignUps()) checkObject(hook);
        objects = seen.stream().<Class<?>>map(Object::getClass).filter(type -> !type.isHidden()).distinct().sorted(Comparator.comparing(Class::getName)).toList();
        code = new Code(objects, places);
        // Check constructors and static initializers of all program objects for Settings.get / System.getenv.
        for (var type : objects) {
            checkInitializers(type);
        }
        for (var login : program.logins().values()) {
            for (var method : login.getClass().getDeclaredMethods()) {
                if (!method.isSynthetic() && !method.isBridge()) {
                    checkCode(new Target(login.getClass(), method.getName(), Types.descriptor(method)), Place.ANYWHERE_ELSE, false);
                }
            }
        }
        for (var hook : program.onSignUps()) {
            if (hook.getClass().isHidden()) {
                mistakes.add("OnSignUp must be a class (not a lambda), so Blade can check its SQL and transaction rules at startup.");
                continue;
            }
            checkCode(new Target(hook.getClass(), "onSignUp", "(Ldev/bladejava/User;)V"), Place.TRANSACTION, false);
        }
        for (var action : actions) {
            group = action.group();
            if (!action.role().isEmpty()) roles.add(action.role());
            var method = action.method();
            var target = new Target(method.getDeclaringClass(), method.getName(), Types.descriptor(method));
            if (action.who() == Who.USER && action.role().isEmpty() && !usesUser(method, target)) {
                mistakes.add(Types.label(method) + " takes a User and does not use it, so every user would get the same. Use it, or write @"
                        + (action.write() ? "Write" : "Read") + "(ANY_USER).");
            }
            checkCode(target, action.isJob() ? Place.JOB : action.write() ? Place.TRANSACTION : Place.ANYWHERE_ELSE, false);
        }
    }

    private void checkInitializers(Class<?> type) {
        for (Class<?> c = type; c != null && code.isOwn(c); c = c.getSuperclass()) {
            var model = code.file(c);
            for (var m : model.methods()) {
                var mName = m.methodName().stringValue();
                if (mName.equals("<init>") || mName.equals("<clinit>")) {
                    checkCode(new Target(c, mName, m.methodType().stringValue()), Place.ANYWHERE_ELSE, true);
                }
            }
        }
    }

    private boolean usesUser(Method method, Target target) {
        int slot = Modifier.isStatic(method.getModifiers()) ? 0 : 1;
        for (var type : method.getParameterTypes()) {
            if (type == User.class) break;
            slot += type == long.class || type == double.class ? 2 : 1;
        }
        int user = slot;
        return code.body(target).stream().anyMatch(element -> element instanceof LoadInstruction load && load.slot() == user);
    }

    public Set<String> mistakes() {
        return mistakes;
    }

    public Set<Found> queries() {
        return queries;
    }

    public Set<Class<?>> settingTypes() {
        return settingTypes;
    }

    public Set<String> roles() {
        return roles;
    }

    /** Every method given to once, by its label, to check a result that a person sends. */
    public Map<String, Task.Shape> tasks() {
        return tasks;
    }

    /** The same for every server that runs this code. */
    public String build() {
        return code.fingerprint();
    }

    // ---- Fields

    /**
     * Fields must be final and hold nothing that changes: what changes belongs in the database.
     * Fields may not hold a Secret or a Settings record: they would be stale after a change.
     * Objects of libraries, such as an HttpClient, are tools and not looked into.
     */
    private void checkObject(Object object) {
        if (!seen.add(object)) return;
        for (Class<?> c = object.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (var field : c.getDeclaredFields()) {
                if (!field.isSynthetic()) checkField(field, object);
            }
        }
    }

    private void checkField(Field field, Object owner) {
        var label = field.getDeclaringClass().getTypeName() + "." + field.getName();
        if (field.getType() == Secret.class) {
            mistakes.add(label + " holds a Secret. Read it with Settings.get(...) when needed instead of keeping it in a field, or it would be old after a change.");
            return;
        }
        if (Settings.class.isAssignableFrom(field.getType())) {
            mistakes.add(label + " holds a Settings record. Read it with Settings.get(...) when needed, or it would be old after a change.");
            return;
        }
        if (!Modifier.isFinal(field.getModifiers())) {
            mistakes.add(label + " is not final. What changes belongs in the database, or it is lost at a restart.");
            return;
        }
        switch (value(field, owner)) {
            case null -> { }
            case Secret _ -> mistakes.add(label + " holds a Secret. Read it with Settings.get(...) when needed instead of keeping it in a field, or it would be old after a change.");
            case Settings _ -> mistakes.add(label + " holds a Settings record. Read it with Settings.get(...) when needed, or it would be old after a change.");
            case Cache<?, ?> _ -> { }
            case Object value when isChanging(value) -> mistakes.add(label + " holds a "
                    + value.getClass().getSimpleName() + ", which can change. What changes belongs in the database, or it is lost "
                    + "at a restart. For a fixed list use List.of.");
            case Object value when !(value instanceof Enum) && Code.place(value.getClass()).filter(places::contains).isPresent() -> checkObject(value);
            default -> { }
        }
    }

    private static Object value(Field field, Object owner) {
        try {
            field.setAccessible(true);
            return field.get(owner);
        } catch (IllegalAccessException e) {
            throw new AssertionError("The field is accessible", e);
        }
    }

    private static boolean isChanging(Object value) {
        return value.getClass().isArray() || value.getClass().getPackageName().startsWith("java.util.concurrent")
                || CHANGING.stream().anyMatch(type -> type.isInstance(value)) && !IMMUTABLE.contains(value.getClass());
    }

    // ---- Code

    /** Follows the calls of the program's own methods. A lambda counts as called where it is made. */
    private void checkCode(Target called, Place place, boolean inInit) {
        for (var target : code.reached(called)) {
            if (code.isOwn(target.owner()) && visited.add(new Visit(target, place, inInit, place == Place.JOB ? group : "")) && !isPure(target)) {
                new Body(target, place, inInit).check();
            }
        }
    }

    private static boolean isPure(Target target) {
        return Task.find(target).filter(method -> method.isAnnotationPresent(Pure.class)).isPresent();
    }

    /** One method of the program, read from top to bottom. */
    private final class Body {
        private final Target target;
        private final Place place;
        private final boolean inInit;
        private final Deque<DirectMethodHandleDesc> references = new ArrayDeque<>(); // made, and not yet given to a word of Job
        private final Calls calls = new Calls();
        private final Deque<Object> recentConstants = new ArrayDeque<>();
        private int line;
        private boolean madeTask; // by the last instruction

        public Body(Target target, Place place, boolean inInit) {
            this.target = target;
            this.place = place;
            this.inInit = inInit;
        }

        public void check() {
            for (var element : code.body(target)) {
                if (element instanceof Instruction instruction) calls.see(instruction);
                if (element instanceof ConstantInstruction ci) {
                    recentConstants.addLast(ci.constantValue());
                    if (recentConstants.size() > 4) recentConstants.removeFirst();
                }
                switch (element) {
                    case LineNumber number -> line = number.line();
                    case InvokeDynamicInstruction dynamic -> Code.implementation(dynamic).ifPresent(method -> {
                        if (isTask(dynamic.typeSymbol().returnType())) references.push(method);
                        else call(code.target(method));
                    });
                    case InvokeInstruction call -> {
                        if (call.owner().asInternalName().startsWith("dev/bladejava/internal/")) {
                            mistake("uses internal Blade class " + call.owner().asInternalName().replace('/', '.') + ". Use only types in dev.bladejava.");
                            recentConstants.clear();
                            break;
                        }
                        var called = code.target(call.owner().asSymbol(), call.name().stringValue(), call.type().stringValue());
                        if (called.owner() == System.class && called.name().equals("getenv")) {
                            getenvMistake();
                        } else if (called.owner() == Settings.class && called.name().equals("get")) {
                            settingsGet(called);
                        } else if (called.owner() == Job.class && WORDS.containsKey(called.name())) {
                            word(called.name());
                        } else if (called.owner() == Job.class && called.name().equals("ask")
                                && (called.types().equals("(Ljava/lang/String;Ljava/lang/String;)Z")
                                || called.types().equals("(Ljava/lang/String;Ljava/lang/String;Ljava/time/Duration;)Z"))) {
                            discoverAskRole();
                        } else if (called.owner() == Job.class && called.name().equals("say") && place == Place.JOB) {
                            mistake("calls Job.say. Move this to a method called through job.save, so that it happens once.");
                        } else if (called.owner() == Job.class && called.name().equals("show") && place != Place.ANYWHERE_ELSE) {
                            mistake("calls Job.show. Job.show only works inside job.retry, for live text that is not recorded.");
                        } else if (called.owner() == Job.class && called.name().equals("think")) {
                            think(called);
                        } else if (called.owner() == Mail.class && called.name().equals("send")) {
                            mailSend();
                        } else {
                            call(called);
                        }
                        if (called.owner() == Db.class && !called.name().equals("now")) query(called.name());
                        recentConstants.clear();
                    }
                    case FieldInstruction field when field.opcode() == Opcode.GETSTATIC || field.opcode() == Opcode.PUTSTATIC -> {
                        if (field.owner().asInternalName().startsWith("dev/bladejava/internal/")) {
                            mistake("uses internal Blade class " + field.owner().asInternalName().replace('/', '.') + ". Use only types in dev.bladejava.");
                        } else {
                            staticField(field);
                        }
                    }
                    case StoreInstruction _ when madeTask -> indirect();
                    default -> { }
                }
                if (element instanceof Instruction) {
                    madeTask = element instanceof InvokeDynamicInstruction dynamic && isTask(dynamic.typeSymbol().returnType());
                }
            }
            if (!references.isEmpty()) indirect();
        }

        private void getenvMistake() {
            String envName = recentConstants.peekLast() instanceof String s ? s : null;
            String suggestion = SettingsNaming.suggestRecord(envName);
            if (place == Place.JOB) {
                mistake("calls System.getenv" + (envName != null ? "(\"" + envName + "\")" : "")
                        + ". The body of a job may only decide. Use a Settings record instead (the environment variable can stay): "
                        + suggestion + " and call Settings.get(...) inside job.save or job.retry.");
            } else {
                mistake("calls System.getenv" + (envName != null ? "(\"" + envName + "\")" : "")
                        + ". Use a Settings record instead (the environment variable can stay): "
                        + suggestion + " and read it with Settings.get(...).");
            }
        }

        private void settingsGet(Target called) {
            if (recentConstants.peekLast() instanceof ClassDesc desc) {
                var settingClass = code.target(desc, "", "").owner();
                settingTypes.add(settingClass);
            }
            if (inInit) {
                mistake("calls Settings.get in a constructor or static initializer. Read Settings.get(...) inside the method that needs it, "
                        + "or the value would be old after a change.");
                return;
            }
            call(called);
        }

        private void think(Target called) {
            if (place != Place.JOB) {
                mistake("calls job.think outside a job body. Call job.think directly in a @Write method that takes a Job.");
                return;
            }
            var tools = calls.constantStrings();
            if (tools.isEmpty()) {
                mistake("gives job.think tool names that are not constants. Write each action name as a literal string inside the call, as in job.think(question, \"search\", \"refund\").");
                return;
            }
            for (var tool : tools.get()) {
                if (ToolLookup.find(actionsByName, group, tool).isEmpty()) {
                    mistake("gives job.think an unknown tool '" + tool + "'. Name a @Read or @Write method of the class " + group
                            + ", or one of another class with the class in front, as in \"orders.search\".");
                }
            }
        }

        private void mailSend() {
            if (place == Place.JOB) {
                mistake("calls Mail.send. Move this to a method called through job.save, so that the mail is stored in the same transaction.");
                return;
            }
            if (place != Place.TRANSACTION) {
                mistake("calls Mail.send. Mail.send only works in a @Write without Job or inside job.save, so that it shares the database transaction.");
                return;
            }
            var given = calls.given();
            var text = given.flatMap(Calls.Given::constantText);
            if (text.isEmpty() || given.get().values() < 0) {
                mistake("gives Mail.send text that is not a constant, or passes arguments as an array. Write the mail template as a constant string inside the call, with %s placeholders for dynamic arguments.");
            }
        }

        private void discoverAskRole() {
            // In job.ask("finance", question), the first pushed String constant is the role.
            for (var c : recentConstants) {
                if (c instanceof String role && !role.isEmpty() && role.matches("[a-zA-Z0-9_-]{1,64}")) {
                    roles.add(role);
                    break;
                }
            }
        }

        private static boolean isTask(ClassDesc type) {
            return type.descriptorString().startsWith("Ldev/bladejava/Job$");
        }

        private void call(Target called) {
            if (!inInit) {
                for (var reached : code.reached(called)) {
                    if (code.isOwn(reached.owner())) continue;
                    Library.refusal(place, reached.owner(), reached.name(), reached.hasArguments())
                            .ifPresent(fix -> mistake("calls " + name(reached) + ". " + fix));
                }
            }
            checkCode(called, place, inInit);
            if (called.name().equals("<init>") && code.isOwn(called.owner())) checkOverrides(called.owner());
        }

        /** Who uses an object that is made here may know it only by a type of a library, so all its methods count as called. */
        private void checkOverrides(Class<?> made) {
            if (made.getInterfaces().length == 0 && List.of(Object.class, Record.class).contains(made.getSuperclass())) return;
            for (var method : made.getDeclaredMethods()) {
                if (!method.isSynthetic()) checkCode(new Target(made, method.getName(), Types.descriptor(method)), place, inInit);
            }
        }

        private void staticField(FieldInstruction instruction) {
            var owner = code.target(instruction.owner().asSymbol(), "", "").owner();
            if (!code.isOwn(owner)) return;
            for (Class<?> c = owner; c != null && code.isOwn(c); c = c.getSuperclass()) {
                for (var field : c.getDeclaredFields()) {
                    if (field.getName().equals(instruction.name().stringValue()) && !field.isSynthetic()) checkField(field, null);
                }
            }
        }

        // ---- save, retry and once

        private void word(String word) {
            if (references.isEmpty()) indirect();
            else if (word.equals("start")) start(code.target(references.pop()));
            else task(code.target(references.pop()), WORDS.get(word));
        }

        private void task(Target given, Place runs) {
            var method = code.isOwn(given.owner()) ? Task.find(given) : Optional.<Method>empty();
            if (method.isEmpty() || method.get().isSynthetic()) {
                mistake("gives job a lambda or a method of a library. Write a method of your own and give it with its arguments, as in "
                        + "job.save(this::method, argument): the record shows the arguments.");
            } else if (!Modifier.isStatic(method.get().getModifiers()) && objects.stream().noneMatch(given.owner()::isAssignableFrom)) {
                mistake("gives job a method of a " + given.owner().getSimpleName() + ", which is gone after a restart. Use a method of this "
                        + "program or of an object in one of its fields, and give it what it needs as arguments.");
            } else {
                try {
                    tasks.put(Types.label(method.get()), Task.shape(method.get()));
                } catch (IllegalStateException e) {
                    mistake("gives job a method that does not fit the record. " + e.getMessage());
                }
                checkCode(given, runs, false);
            }
        }

        /** Its code is looked at as an action. */
        private void start(Target given) {
            var method = Task.find(given);
            if (method.filter(found -> found.isAnnotationPresent(Write.class) && List.of(found.getParameterTypes()).contains(Job.class)).isEmpty()) {
                mistake("starts something that is no job. Give Job.start a @Write method that takes a Job.");
            } else if (place == Place.JOB) {
                mistake("calls Job.start. Move this to a method called through job.save, so that it happens once.");
            }
        }

        // ---- SQL

        private void query(String word) {
            var given = calls.given();
            var sql = given.flatMap(Calls.Given::constantText);
            if (sql.isEmpty() || given.get().values() < 0) {
                mistake("gives Db." + word + " SQL that is not a constant text, or its values as an array. Write the text inside the call or in a "
                        + "static final String, and the values one by one. A filter that may be missing is written in SQL: (?::text is null or city = ?)");
                return;
            }
            try {
                var type = word.equals("run") ? Optional.<Class<?>>empty()
                        : Optional.of(type(List.of("page", "after").contains(word) ? given.get().earlier() : given.get().type()));
                var query = new Query(word, sql.get(), given.get().values(), type.map(Types::columns));
                query.refusal(place).ifPresentOrElse(refusal -> mistake("gives Db." + word + " this SQL: " + sql.get() + "\n    " + refusal + "."),
                        () -> queries.add(new Found(where(), query)));
            } catch (IllegalStateException e) {
                mistake("cannot read rows. " + e.getMessage());
            }
        }

        private Class<?> type(Instruction given) {
            if (given instanceof ConstantInstruction constant && constant.constantValue() instanceof ClassDesc type) return code.target(type, "", "").owner();
            return Calls.primitive(given).orElseThrow(() -> new IllegalStateException(
                    "Write the type inside the call, as in Db.list(Slot.class, ...), and give Db.page or Db.after the Paging the action got, as in Db.page(Item.class, paging, ...)."));
        }

        private void indirect() {
            mistake("keeps or passes on a method for job. Write it inside the call, as in job.save(this::method, argument).");
            references.clear();
        }

        // ---- Mistakes

        private void mistake(String text) {
            mistakes.add(where() + " " + text);
        }

        /** Such as Bookings.java:31: book */
        private String where() {
            var file = code.file(target.owner()).findAttribute(Attributes.sourceFile()).map(source -> source.sourceFile().stringValue());
            return file.orElse(target.owner().getName()) + ":" + line + ": " + target.name().replaceAll("^lambda\\$(.*)\\$\\d+$", "$1");
        }

        private static String name(Target called) {
            var type = called.owner().getSimpleName();
            return called.name().equals("<init>") ? "new " + type : type + "." + called.name();
        }
    }
}
