package dev.bladejava.internal.model;

import dev.bladejava.Blade;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Reads the compiled methods of the program: to follow its calls, and to tell one version from another. */
public final class Code {
    /** A method or constructor by its class, its name, and its types as class files write them. */
    public record Target(Class<?> owner, String name, String types) {
        public boolean hasArguments() {
            return !types.startsWith("()");
        }
    }

    private final List<Class<?>> objects; // the classes of the program's objects, which may override what is called
    private final Set<Path> places;
    private final ClassLoader loader;
    private final Map<Class<?>, byte[]> bytes = new HashMap<>();
    private final Map<Class<?>, ClassModel> files = new HashMap<>();

    public Code(List<Class<?>> objects, Set<Path> places) {
        this.objects = objects;
        this.places = places;
        loader = objects.getFirst().getClassLoader();
    }

    /** The directory or jar that a class comes from. None for the JDK, and for Blade itself. */
    public static Optional<Path> place(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) return Optional.empty();
        if (source.getLocation().equals(Code.class.getProtectionDomain().getCodeSource().getLocation())) return Optional.empty();
        return Optional.of(locationPath(source.getLocation()));
    }

    /** Converts a code-source URL to a normalized local Path safely on all platforms (including Windows drive letters). */
    static Path locationPath(URL location) {
        try {
            return Path.of(location.toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Invalid code source URI: " + location, e);
        }
    }

    /** The program's own code, not a library. */
    public boolean isOwn(Class<?> type) {
        return place(type).filter(places::contains).isPresent();
    }

    public Target target(ClassDesc owner, String name, String types) {
        return new Target(owner.isArray() ? Object[].class : load(owner), name, types);
    }

    public Target target(DirectMethodHandleDesc method) {
        boolean isConstructor = method.kind() == DirectMethodHandleDesc.Kind.CONSTRUCTOR;
        return target(method.owner(), isConstructor ? "<init>" : method.methodName(), method.lookupDescriptor());
    }

    private Class<?> load(ClassDesc type) {
        var descriptor = type.descriptorString();
        var name = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("The program uses " + name + ", which is not on the class path", e);
        }
    }

    /** The methods that a call can end up in: the one that is declared, and those of the program's objects that override it. */
    public Set<Target> reached(Target called) {
        if (!isOwn(called.owner)) return Set.of(called);
        if (called.name.equals("<init>")) return Set.of(called);
        return Stream.concat(Stream.of(called.owner), objects.stream().filter(called.owner::isAssignableFrom))
                .flatMap(type -> declared(type, called).stream()).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Optional<Target> declared(Class<?> type, Target called) {
        if (type == null) return Optional.empty();
        boolean isHere = isOwn(type) ? method(type, called).isPresent()
                : Arrays.stream(type.getMethods()).anyMatch(method -> method.getName().equals(called.name))
                || Arrays.stream(type.getDeclaredMethods()).anyMatch(method -> method.getName().equals(called.name));
        if (isHere) return Optional.of(new Target(type, called.name, called.types));
        return Stream.concat(Stream.ofNullable(type.getSuperclass()), Arrays.stream(type.getInterfaces()))
                .flatMap(parent -> declared(parent, called).stream()).findFirst();
    }

    private Optional<MethodModel> method(Class<?> type, Target called) {
        return file(type).methods().stream().filter(method -> method.methodName().equalsString(called.name)
                && method.methodType().equalsString(called.types)).findFirst();
    }

    public ClassModel file(Class<?> type) {
        return files.computeIfAbsent(type, _ -> ClassFile.of().parse(bytes.computeIfAbsent(type, Code::read)));
    }

    private static byte[] read(Class<?> type) {
        try (var in = type.getResourceAsStream(type.getName().substring(type.getPackageName().isEmpty() ? 0 : type.getPackageName().length() + 1) + ".class")) {
            if (in != null) return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the compiled code of " + type.getName(), e);
        }
        throw new IllegalStateException("Cannot find the compiled code of " + type.getName() + ", which Blade checks.");
    }

    /** Empty for a method of a library, and for one without a body. */
    public List<CodeElement> body(Target target) {
        if (!isOwn(target.owner)) return List.of();
        return method(target.owner, target).flatMap(MethodModel::code).map(code -> code.elementList()).orElse(List.of());
    }

    /** The program's method behind a lambda or a method reference, if this makes one. */
    public static Optional<DirectMethodHandleDesc> implementation(InvokeDynamicInstruction instruction) {
        if (!instruction.bootstrapMethod().owner().displayName().equals("LambdaMetafactory")) return Optional.empty();
        return Optional.of((DirectMethodHandleDesc) instruction.bootstrapArgs().get(1));
    }

    /** Changes when a class that was looked at does. */
    public String fingerprint() {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            bytes.entrySet().stream().sorted(Comparator.comparing(file -> file.getKey().getName())).forEach(file -> hash.update(file.getValue()));
            return HexFormat.of().formatHex(hash.digest(), 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every Java has SHA-256", e);
        }
    }
}
