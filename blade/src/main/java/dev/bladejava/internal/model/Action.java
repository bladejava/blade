package dev.bladejava.internal.model;

import dev.bladejava.internal.spi.Access;

import dev.bladejava.Job;
import dev.bladejava.Paging;
import dev.bladejava.Prefix;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Who;
import dev.bladejava.Write;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * One @Read or @Write method, as HTTP and MCP see it. The name is such as orders.book, for the method book of the class Orders.
 * The fields are the parameters that a caller sends.
 */
public record Action(String name, String about, Who who, String role, boolean write, Route route, Optional<Cron> at, Optional<Limit> limit,
              Object target, Method method, Types.Fields fields, Types.Fields nonPathFields, Types.Kind result, boolean inPerson) {
    private static final Set<Class<?>> GIVEN = Set.of(Job.class, User.class, Request.class);

    /** A target of Blade's own actions with slow work, such as PBKDF2, that runs before the write transaction and holds no connection. */
    public interface BeforeWrite {
        <T> T around(Action action, Object[] arguments, java.util.concurrent.Callable<T> write) throws Exception;
    }
    private static final int MAX_TOOL_NAME = 64; // of the model providers

    /** Fails when the method cannot be an action, so a mistake stops startup and not a later call. */
    public static Action of(Object target, Method method) {
        var label = Types.label(method);
        var read = method.getAnnotation(Read.class);
        var write = method.getAnnotation(Write.class);
        if (read != null && write != null) throw new IllegalStateException(label + " has both @Read and @Write. Keep one.");
        boolean own = method.getDeclaringClass().getPackageName().equals("dev.bladejava.internal.parts");
        var group = own ? "blade" : group(method.getDeclaringClass());
        var name = group + "." + method.getName();
        if (group.equals("blade") && !own) throw new IllegalStateException(label + " is in a class named Blade, which is for Blade's own actions. Rename the class.");
        if (!tool(name).matches("[a-zA-Z0-9_-]{1," + MAX_TOOL_NAME + "}")) {
            throw new IllegalStateException(label + " is the tool " + tool(name) + " for a model, which takes at most " + MAX_TOOL_NAME
                    + " letters, digits, '-' and '_'. Rename the method or the class.");
        }
        var parameters = List.of(method.getParameters());
        if (!parameters.stream().allMatch(Parameter::isNamePresent)) {
            throw new IllegalStateException("The parameter names of " + label + " are missing. Compile with -parameters "
                    + "(Maven: <maven.compiler.parameters>true</maven.compiler.parameters>).");
        }
        var sent = parameters.stream().filter(parameter -> !GIVEN.contains(parameter.getType()) && parameter.getType() != Paging.class).toList();
        var at = write == null || write.at().isEmpty() ? Optional.<Cron>empty() : Optional.of(Cron.of(write.at()));
        var role = read != null ? read.role() : write.role();
        if (!role.isEmpty() && !role.matches("[a-zA-Z0-9_-]{1,64}")) {
            throw new IllegalStateException(label + " has an invalid role '" + role + "'. Use letters, digits, '-' or '_'.");
        }
        var rawWho = read != null ? read.value() : write.value();
        if (!role.isEmpty() && (rawWho == Who.EVERYONE || rawWho == Who.GUEST || rawWho == Who.ADMIN)) {
            throw new IllegalStateException(label + " has role = \"" + role + "\", so it cannot also be " + rawWho + ". Leave value out.");
        }
        var who = !role.isEmpty() ? Who.ANY_USER
                : read != null ? read.value()
                : at.isPresent() && write.value() == Who.USER ? Who.ADMIN : write.value();
        var limitText = read != null ? read.limit() : write.limit();
        Optional<Limit> limit;
        try {
            limit = limitText.isEmpty() ? Optional.empty() : Optional.of(Limit.parse(limitText));
        } catch (IllegalStateException e) {
            throw new IllegalStateException(label + ": " + e.getMessage());
        }
        var others = Types.parameters(name, sent, label);
        var fields = parameters.stream().noneMatch(parameter -> parameter.getType() == Paging.class) ? others : PagingModel.fields(others, method, label);
        var pathText = read != null ? read.path() : write.path();
        boolean takesRequest = parameters.stream().anyMatch(parameter -> parameter.getType() == Request.class);
        boolean webhook = write != null && who == Who.EVERYONE && parameters.size() == 1 && takesRequest;
        var route = Route.of(write != null, name, prefix(method.getDeclaringClass()), pathText, fields, webhook, own, label);
        var nonPathFields = new Types.Fields(name,
                fields.list().stream().filter(field -> !route.paramNames().contains(field.name())).toList());
        if (route.method().equals("GET")) nonPathFields.list().forEach(field -> checkFitsUrl(field, label));
        var action = new Action(name, read != null ? read.about() : write.about(), who, role, write != null, route, at, limit,
                target, method, fields, nonPathFields, Types.result(method, label), method.isAnnotationPresent(InPerson.class));
        action.check(label, parameters);
        method.setAccessible(true);
        return action;
    }

    /** The name of the class with a small start: orders for Orders, apiKeys for APIKeys. One without a name takes that of the class around it. */
    public static String group(Class<?> type) {
        var name = type.getName().substring(type.getPackageName().length()).replaceFirst("^\\.", "").replaceFirst("(\\$\\d+)+$", "").replaceFirst(".*\\$\\d*", "");
        int capitals = 0;
        while (capitals < name.length() && Character.isUpperCase(name.charAt(capitals))) capitals++;
        boolean wordFollows = capitals > 1 && capitals < name.length() && Character.isLetter(name.charAt(capitals));
        int small = wordFollows ? capitals - 1 : capitals;
        return name.substring(0, small).toLowerCase(Locale.ROOT) + name.substring(small);
    }

    private static Optional<String> prefix(Class<?> type) {
        return Optional.ofNullable(type.getAnnotation(Prefix.class)).map(Prefix::value);
    }

    public String group() {
        return name.substring(0, name.indexOf('.'));
    }

    /** The name for a model, which may not have a dot. */
    public String tool() {
        return tool(name);
    }

    private static String tool(String name) {
        return name.replace('.', '_');
    }

    private void check(String label, List<Parameter> parameters) {
        if (takes(Job.class) && !write) throw new IllegalStateException(label + " takes a Job, so it must be a @Write.");
        if (takes(Job.class) && parameters.getFirst().getType() != Job.class) throw new IllegalStateException(label + " must take the Job as its first parameter.");
        if (takes(Job.class) && returnsResponse()) {
            throw new IllegalStateException(label + " takes a Job, so its result is saved as JSON and cannot be a Response.");
        }
        if (at.isPresent() && (who != Who.ADMIN || !role.isEmpty() || parameters.size() > (takes(Job.class) ? 1 : 0))) {
            throw new IllegalStateException(label + " runs at a time, so it takes nothing, or only a Job, and does not say who may call it: an admin can.");
        }
        if (who == Who.GUEST && !takes(User.class)) throw new IllegalStateException(label + " is for a GUEST, so it must take a User. For everyone without one, write EVERYONE.");
        if (who == Who.GUEST && takes(Job.class) && limit.flatMap(Limit::all).isEmpty()) {
            throw new IllegalStateException(label + " lets guests start jobs, and anyone can become a guest. Give it a lid on the whole, as in "
                    + "@Write(value = GUEST, limit = \"3/day, 500/day for all\").");
        }
        if (who == Who.USER && role.isEmpty() && !takes(User.class)) {
            throw new IllegalStateException(label + " does not say who may call it, so it must take a User and use it. If everyone gets "
                    + "the same, write @" + (write ? "Write" : "Read") + "(ANY_USER), or (EVERYONE) when they need not sign in.");
        }
        if (who == Who.EVERYONE && (takes(User.class) || takes(Job.class))) {
            throw new IllegalStateException(label + " is for EVERYONE, so there may be no User, and nobody to own a Job. Use ANY_USER or leave it out.");
        }
    }

    public boolean takes(Class<?> type) {
        return List.of(method.getParameterTypes()).contains(type);
    }

    public boolean isJob() {
        return takes(Job.class);
    }

    public boolean isWebhook() {
        return write && who == Who.EVERYONE && method.getParameterCount() == 1 && method.getParameterTypes()[0] == Request.class;
    }

    public boolean returnsResponse() {
        return result == Types.RESPONSE;
    }

    public boolean returnsUpload() {
        return result instanceof Types.UploadOf;
    }

    public boolean returnsDirectFile() {
        return route.custom() && returnsUpload();
    }

    /**
     * A guest may call only what is for guests or for everyone: the rest needs signing up. Role allows that role and admins.
     * One done in person needs the session of the person, which only HTTP binds: never a token, MCP, a model or the clock.
     */
    public boolean allows(Optional<User> user) {
        if (inPerson && !Sessions.CURRENT.isBound()) return false;
        if (!role.isEmpty()) {
            return user.filter(one -> !Access.get().isGuest(one) && (one.admin() || one.has(role))).isPresent();
        }
        return switch (who) {
            case EVERYONE -> true;
            case GUEST -> user.isPresent();
            case USER, ANY_USER -> user.filter(one -> !Access.get().isGuest(one)).isPresent();
            case ADMIN -> user.filter(User::admin).isPresent();
        };
    }

    private static void checkFitsUrl(Types.Field parameter, String label) {
        var single = switch (parameter.kind()) {
            case Types.OptionalOf optional -> optional.item();
            case Types.ListOf list -> list.item();
            case Types.Scalar<?, ?> scalar -> scalar;
            case Types.RecordOf record -> record;
            case Types.MapOf map -> map;
            case Types.AnyJson any -> any;
            case Types.ResponseOf response -> response;
            case Types.UploadOf upload -> upload;
        };
        if (!(single instanceof Types.Scalar)) {
            throw new IllegalStateException("Parameter '" + parameter.name() + "' of " + label + " does not fit in a URL, "
                    + "which is how a " + (label.isEmpty() ? "@Read" : "GET action") + " is called. Use single values, Optional or List of single values, "
                    + "or make it a POST @Write.");
        }
    }

    /** Runs the method and returns its result as JSON text. Given is the Job, User or Request that it may take. */
    public String run(Object[] sent, Object... given) throws Exception {
        var value = invoke(sent, given);
        return ScopedValue.where(Uploads.SIGN_OUTPUT, Boolean.TRUE).call(() -> JsonCodec.print(Types.toJson(result, value)));
    }

    /** Runs the method returning a {@link Response}. */
    public Response invokeResponse(Object[] sent, Object... given) throws Exception {
        if (invoke(sent, given) instanceof Response response) return response;
        throw new IllegalStateException(name + " returned null instead of a Response");
    }

    /** Runs a custom-path method returning a direct {@link Upload}. */
    public Upload invokeUpload(Object[] sent, Object... given) throws Exception {
        if (invoke(sent, given) instanceof Upload upload) return upload;
        throw new IllegalStateException(name + " returned null instead of an Upload");
    }

    private Object invoke(Object[] sent, Object... given) throws Exception {
        var types = method.getParameterTypes();
        var arguments = new Object[types.length];
        int next = 0;
        for (int i = 0; i < types.length; i++) {
            arguments[i] = GIVEN.contains(types[i]) ? find(types[i], given)
                    : types[i] == Paging.class ? PagingModel.sent(sent[sent.length - 2], sent[sent.length - 1]) : sent[next++];
        }
        return Task.invoke(method, target, arguments);
    }

    private static Object find(Class<?> type, Object[] given) {
        for (var one : given) {
            if (type.isInstance(one)) return one;
        }
        throw new IllegalStateException("There is no " + type.getSimpleName() + " here");
    }
}
