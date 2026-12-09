package dev.bladejava.internal.model;

import dev.bladejava.Problem;
import dev.bladejava.internal.data.Rules;

import java.io.Serializable;
import java.lang.invoke.SerializedLambda;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** The method given to save, retry or once. Found through the method reference, because the record needs its name and types. */
public record Task(Object target, Shape shape) {
    public record Shape(Method method, List<Types.Kind> parameters, Types.Kind result) {}

    /** The JDK makes one class for each place in the code that has a method reference. */
    private static final Map<Class<?>, Shape> SHAPES = new ConcurrentHashMap<>();

    /** Rules has checked at startup that this is a method of the program. */
    public static Task of(Serializable reference) {
        var lambda = describe(reference);
        return new Task(lambda.getCapturedArgCount() == 0 ? null : lambda.getCapturedArg(0),
                SHAPES.computeIfAbsent(reference.getClass(), type -> shape(method(lambda, type.getClassLoader()))));
    }

    public static Method method(Serializable reference) {
        return method(describe(reference), reference.getClass().getClassLoader());
    }

    private static Method method(SerializedLambda lambda, ClassLoader loader) {
        return find(new Code.Target(implementer(lambda, loader), lambda.getImplMethodName(), lambda.getImplMethodSignature())).orElseThrow();
    }

    /** Fails when the record cannot hold its arguments or result. */
    public static Shape shape(Method method) {
        method.setAccessible(true);
        return new Shape(method, Arrays.stream(method.getParameters()).map(parameter -> Types.parameter(parameter, Types.label(method))).toList(),
                Types.result(method, Types.label(method)));
    }

    public String name() {
        return shape.method.getName();
    }

    /** The JDK adds writeReplace to every serializable lambda. */
    private static SerializedLambda describe(Serializable reference) {
        try {
            var method = reference.getClass().getDeclaredMethod("writeReplace");
            method.setAccessible(true);
            return (SerializedLambda) method.invoke(reference);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("save, retry and once take a method reference such as this::method", e);
        }
    }

    private static Class<?> implementer(SerializedLambda lambda, ClassLoader loader) {
        try {
            return Class.forName(lambda.getImplClass().replace('/', '.'), false, loader);
        } catch (ClassNotFoundException e) {
            throw new AssertionError("The class of a method reference is loaded", e);
        }
    }

    /** In this class or the nearest one above it. */
    public static Optional<Method> find(Code.Target target) {
        return Stream.<Class<?>>iterate(target.owner(), Objects::nonNull, Class::getSuperclass)
                .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
                .filter(method -> method.getName().equals(target.name()) && Types.descriptor(method).equals(target.types())).findFirst();
    }

    /** The arguments as a JSON list, for the record. */
    public String print(List<Object> arguments) {
        var json = new ArrayList<>();
        for (int i = 0; i < arguments.size(); i++) json.add(Types.toJson(shape.parameters.get(i), arguments.get(i)));
        return JsonCodec.print(json);
    }

    /** Runs it and returns its result as JSON text. */
    public String run(List<Object> arguments) throws Exception {
        return JsonCodec.print(Types.toJson(shape.result, invoke(shape.method, target, arguments.toArray())));
    }

    /** The value that the record stands for. A Problem when the method returns another type. */
    public static Object read(Shape shape, String json) {
        var value = Types.fromRecord(shape.result, JsonCodec.parse(json), "result");
        if (value == null && shape.method.getReturnType().isPrimitive() && shape.result != Types.NOTHING) throw new Problem("'result' must not be null");
        return value;
    }

    /** Throws what the method throws, not a wrapper around it. */
    public static Object invoke(Method method, Object target, Object... arguments) throws Exception {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            switch (e.getCause()) {
                case Exception cause -> throw cause;
                case Error cause -> throw cause;
                default -> throw e;
            }
        }
    }
}
