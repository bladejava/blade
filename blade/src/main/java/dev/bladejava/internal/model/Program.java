package dev.bladejava.internal.model;

import dev.bladejava.Blade;
import dev.bladejava.Login;
import dev.bladejava.Model;
import dev.bladejava.OnSignUp;
import dev.bladejava.Read;
import dev.bladejava.Settings;
import dev.bladejava.Write;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The program: its objects with actions, its Settings types and test overrides, its custom Login providers,
 * its OnSignUp hooks, its changes to the tables by file name, the directories or jars it comes from, and in a test the model.
 */
public record Program(List<Object> objects, Set<Class<?>> settingTypes, Map<Class<?>, Settings> providedSettings,
               Map<String, Login> logins, List<OnSignUp> onSignUps, SortedMap<String, String> changes, Set<Path> places, Optional<Model> model) {
    private static final Pattern CHANGE = Pattern.compile("[0-9]{3}.*\\.sql");
    private static final String SAMPLE = "sample.sql"; // only for a local database that is made new
    private static final Set<String> RESERVED_LOGINS = Set.of("password", "google", "oidc", "2fa");

    /** Each object given is used instead of the one that would be made of its class. */
    public static Program find(Object... instead) {
        var places = classPath();
        var objects = new ArrayList<>(List.of(instead));
        var settingTypes = new LinkedHashSet<Class<?>>();
        var changes = new TreeMap<String, String>();
        for (var place : places) {
            if (place.endsWith("test-classes")) continue; // a false Stripe is the program's own code, but has no actions to find
            try {
                if (Files.isDirectory(place)) look(place, objects, settingTypes, changes);
                else try (var jar = FileSystems.newFileSystem(place)) {
                    look(jar.getPath("/"), objects, settingTypes, changes);
                }
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read " + place + ": " + e, e);
            }
        }
        return of(objects, settingTypes, changes, places);
    }

    public static Program of(List<Object> given, SortedMap<String, String> changes, Set<Path> places) {
        return of(given, Set.of(), changes, places);
    }

    public static Program of(List<Object> given, Set<Class<?>> discoveredSettings, SortedMap<String, String> changes, Set<Path> places) {
        var models = given.stream().filter(Model.class::isInstance).map(Model.class::cast).toList();
        if (models.size() > 1) throw new IllegalStateException("Blade.run takes one Model. Put all turns into one: Model.of(Model.says(...), Model.calls(...)).");
        var providedSettings = new LinkedHashMap<Class<?>, Settings>();
        var settingTypes = new LinkedHashSet<>(discoveredSettings);
        var logins = new LinkedHashMap<String, Login>();
        var onSignUps = new ArrayList<OnSignUp>();
        var objects = new ArrayList<Object>();
        for (var item : given) {
            if (item instanceof Model) continue;
            if (item instanceof Settings setting) {
                providedSettings.put(setting.getClass(), setting);
                settingTypes.add(setting.getClass());
                continue;
            }
            if (item instanceof Class<?> type && Settings.class.isAssignableFrom(type)) {
                settingTypes.add(type);
                continue;
            }
            boolean handledHook = false;
            if (item instanceof Login login) {
                registerLogin(logins, login);
                handledHook = true;
            }
            if (item instanceof OnSignUp hook) {
                onSignUps.add(hook);
                handledHook = true;
            }
            if (handledHook && !hasActions(item.getClass())) continue;
            objects.add(item);
        }
        if (objects.isEmpty()) throw new IllegalStateException("There are no actions. Put @Read or @Write on a method.");
        var all = new HashSet<>(places);
        for (var object : objects) Code.place(object.getClass()).ifPresent(all::add); // a test's own class
        for (var login : logins.values()) Code.place(login.getClass()).ifPresent(all::add);
        for (var hook : onSignUps) Code.place(hook.getClass()).ifPresent(all::add);
        return new Program(List.copyOf(objects), Set.copyOf(settingTypes), Map.copyOf(providedSettings),
                Map.copyOf(logins), List.copyOf(onSignUps), changes, all, models.stream().findFirst());
    }

    private static boolean hasActions(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (var m : c.getDeclaredMethods()) {
                if (m.isAnnotationPresent(Read.class) || m.isAnnotationPresent(Write.class)) return true;
            }
        }
        return false;
    }

    private static void registerLogin(Map<String, Login> logins, Login login) {
        var rawName = login.getClass().getSimpleName();
        if (rawName.isEmpty()) {
            var full = login.getClass().getName();
            rawName = full.substring(full.lastIndexOf('.') + 1).replace('$', '_');
        }
        var name = rawName.toLowerCase(Locale.ROOT);
        if (RESERVED_LOGINS.contains(name)) {
            throw new IllegalStateException(login.getClass().getName() + " cannot use reserved login name '" + name + "'. Rename the class.");
        }
        var previous = logins.put(name, login);
        if (previous != null) {
            throw new IllegalStateException("Two Login providers have the same name '" + name + "': "
                    + previous.getClass().getName() + " and " + login.getClass().getName() + ". Rename one of them.");
        }
    }

    /** Compiled classes are in directories while developing. Online they are in the first jar, and libraries in the others. */
    private static Set<Path> classPath() {
        var blade = Code.locationPath(Code.class.getProtectionDomain().getCodeSource().getLocation());
        var all = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator)).filter(path -> !path.isEmpty())
                .map(path -> Path.of(path).toAbsolutePath().normalize()).filter(Files::exists).filter(path -> !path.equals(blade)).toList();
        var directories = all.stream().filter(Files::isDirectory).toList();
        if (directories.isEmpty()) return Set.copyOf(all.subList(0, Math.min(1, all.size())));
        return Set.copyOf(directories);
    }

    private static void look(Path root, List<Object> objects, Set<Class<?>> settingTypes, Map<String, String> changes) throws IOException {
        try (var files = Files.walk(root)) {
            for (var file : files.filter(path -> path.toString().endsWith(".class")).sorted(Comparator.comparing(Path::toString)).toList()) {
                var text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                boolean mayHaveActions = text.contains("Ldev/bladejava/Read;") || text.contains("Ldev/bladejava/Write;");
                boolean mayBeSettings = text.contains("dev/bladejava/Settings");
                boolean mayBeLogin = text.contains("dev/bladejava/Login");
                boolean mayBeOnSignUp = text.contains("dev/bladejava/OnSignUp");
                if (!mayHaveActions && !mayBeSettings && !mayBeLogin && !mayBeOnSignUp) continue;
                var name = root.relativize(file).toString().replaceAll("[/\\\\]", ".").replaceFirst("\\.class$", "");
                inspectClass(name, objects, settingTypes, mayHaveActions, mayBeSettings, mayBeLogin, mayBeOnSignUp);
            }
        }
        if (!Files.isDirectory(root.resolve("db"))) return;
        try (var files = Files.list(root.resolve("db"))) {
            for (var file : files.toList()) {
                var name = file.getFileName().toString();
                if (name.equals(SAMPLE)) continue;
                if (!CHANGE.matcher(name).matches()) {
                    throw new IllegalStateException("db/" + name + " has no number. Name it like db/002-price.sql, so that the order is clear.");
                }
                changes.put(name, Files.readString(file).strip());
            }
        }
    }

    private static void inspectClass(String name, List<Object> objects, Set<Class<?>> settingTypes,
                                     boolean mayHaveActions, boolean mayBeSettings, boolean mayBeLogin, boolean mayBeOnSignUp) {
        try {
            var type = Class.forName(name, false, Thread.currentThread().getContextClassLoader());
            if (mayBeSettings && !type.isInterface() && Settings.class.isAssignableFrom(type)) {
                settingTypes.add(type);
            }
            if (mayBeLogin && !type.isInterface() && !Modifier.isAbstract(type.getModifiers()) && Login.class.isAssignableFrom(type)
                    && objects.stream().noneMatch(type::isInstance)) {
                objects.add(instantiate(type, name, "implements Login"));
            }
            if (mayBeOnSignUp && !type.isInterface() && !Modifier.isAbstract(type.getModifiers()) && OnSignUp.class.isAssignableFrom(type)
                    && objects.stream().noneMatch(type::isInstance)) {
                objects.add(instantiate(type, name, "implements OnSignUp"));
            }
            if (mayHaveActions) {
                boolean hasActions = Arrays.stream(type.getDeclaredMethods())
                        .anyMatch(method -> method.isAnnotationPresent(Read.class) || method.isAnnotationPresent(Write.class));
                if (hasActions && objects.stream().noneMatch(type::isInstance)) {
                    objects.add(instantiate(type, name, "has actions"));
                }
            }
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            throw new IllegalStateException("Cannot load " + name + ": " + e, e);
        }
    }

    private static Object instantiate(Class<?> type, String name, String why) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (NoSuchMethodException | InstantiationException e) {
            throw new IllegalStateException(name + " " + why + ", so it must be a class that Blade can create, with a constructor "
                    + "without arguments: " + name.substring(name.lastIndexOf('.') + 1) + "() { }", e);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Cannot create " + name + ": " + e.getCause(), e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot load " + name + ": " + e, e);
        }
    }

    /** The package of the program, which is how agents see it. */
    public String name() {
        var name = objects.getLast().getClass().getPackageName();
        return name.isEmpty() ? "app" : name.substring(name.lastIndexOf('.') + 1);
    }

    /** Reads first, then by name: Java does not promise to remember the order in the source file. */
    public Map<String, Action> actions(List<String> mistakes) {
        var found = new ArrayList<Action>();
        for (var object : objects) {
            for (Class<?> c = object.getClass(); c != null; c = c.getSuperclass()) {
                for (var method : c.getDeclaredMethods()) {
                    boolean isAction = method.isAnnotationPresent(Read.class) || method.isAnnotationPresent(Write.class);
                    if (!isAction || method.isBridge()) continue;
                    try {
                        found.add(Action.of(object, method));
                    } catch (IllegalStateException e) {
                        mistakes.add(e.getMessage());
                    }
                }
            }
        }
        found.sort(Comparator.comparing(Action::write).thenComparing(Action::name));
        var actions = new LinkedHashMap<String, Action>();
        for (var action : found) {
            var other = actions.put(action.name(), action);
            if (other != null) {
                mistakes.add("Two actions are named '" + action.name() + "': " + Types.label(other.method()) + " and "
                        + Types.label(action.method()) + ". Rename one of them.");
            }
        }
        var groups = new LinkedHashMap<String, Action>();
        var tools = new LinkedHashMap<String, Action>();
        for (var action : actions.values()) {
            var type = action.method().getDeclaringClass();
            var sameGroup = groups.putIfAbsent(action.group(), action);
            if (sameGroup != null && sameGroup.method().getDeclaringClass() != type) {
                mistakes.add("Two classes with actions are both '" + action.group() + "': " + sameGroup.method().getDeclaringClass().getTypeName()
                        + " and " + type.getTypeName() + ". Rename one of them.");
            }
            var sameTool = tools.putIfAbsent(action.tool(), action);
            if (sameTool != null) {
                mistakes.add("Two actions are both the tool '" + action.tool() + "' for a model: " + Types.label(sameTool.method()) + " and "
                        + Types.label(action.method()) + ". Rename one of them.");
            }
        }
        var routes = new LinkedHashMap<String, Action>();
        for (var action : actions.values()) {
            var conflict = routes.put(action.route().skeleton(), action);
            if (conflict != null) {
                mistakes.add("Two actions use the same route '" + action.route().skeleton() + "': "
                        + Types.label(conflict.method()) + " and " + Types.label(action.method()) + ". Change one path.");
            }
        }
        if (actions.isEmpty() && mistakes.isEmpty()) {
            mistakes.add(objects.getFirst().getClass().getName() + " has no actions. Put @Read or @Write on a method.");
        }
        return actions;
    }
}
