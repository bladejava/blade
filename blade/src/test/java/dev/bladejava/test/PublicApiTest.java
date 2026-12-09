package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Job;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Everything a program can reach. A longer list is a decision: change the contract first. */
class PublicApiTest {

    @Test
    void nothingElseIsPublic() throws Exception {
        assertEquals("""
                10 public Job.once
                10 public Job.retry
                10 public Job.save
                12 public Blade$Caller.call
                36 public Job.start
                public <T> T dev.bladejava.Job.think(java.lang.Class<T>,java.lang.String,java.lang.String...)
                public <T> java.util.Optional<T> dev.bladejava.Job.hear(java.lang.Class<T>,java.lang.String,java.time.Duration)
                public V dev.bladejava.Cache.get(K,java.util.function.Supplier<V>)
                public abstract @interface dev.bladejava.Prefix
                public abstract @interface dev.bladejava.Pure
                public abstract @interface dev.bladejava.Read
                public abstract @interface dev.bladejava.Write
                public abstract dev.bladejava.Login$Person dev.bladejava.Login.person(dev.bladejava.Request) throws java.lang.Exception
                public abstract dev.bladejava.Who dev.bladejava.Read.value()
                public abstract dev.bladejava.Who dev.bladejava.Write.value()
                public abstract interface dev.bladejava.Login
                public abstract interface dev.bladejava.OnSignUp
                public abstract interface dev.bladejava.Settings
                public abstract java.lang.String dev.bladejava.Prefix.value()
                public abstract java.lang.String dev.bladejava.Read.about()
                public abstract java.lang.String dev.bladejava.Read.limit()
                public abstract java.lang.String dev.bladejava.Read.path()
                public abstract java.lang.String dev.bladejava.Read.role()
                public abstract java.lang.String dev.bladejava.Write.about()
                public abstract java.lang.String dev.bladejava.Write.at()
                public abstract java.lang.String dev.bladejava.Write.limit()
                public abstract java.lang.String dev.bladejava.Write.path()
                public abstract java.lang.String dev.bladejava.Write.role()
                public abstract void dev.bladejava.OnSignUp.onSignUp(dev.bladejava.User)
                public boolean dev.bladejava.Job.ask(java.lang.String)
                public boolean dev.bladejava.Job.ask(java.lang.String,java.lang.String)
                public boolean dev.bladejava.Job.ask(java.lang.String,java.lang.String,java.time.Duration)
                public boolean dev.bladejava.Job.ask(java.lang.String,java.time.Duration)
                public boolean dev.bladejava.Job.ask(long,java.lang.String)
                public boolean dev.bladejava.Job.ask(long,java.lang.String,java.time.Duration)
                public boolean dev.bladejava.Json.equals(java.lang.Object)
                public boolean dev.bladejava.Secret.equals(java.lang.Object)
                public boolean dev.bladejava.Upload.equals(java.lang.Object)
                public boolean dev.bladejava.Upload.isPublic()
                public boolean dev.bladejava.User.admin()
                public boolean dev.bladejava.User.has(java.lang.String)
                public byte[] dev.bladejava.Upload.bytes()
                public class dev.bladejava.Problem
                public default java.util.Optional<java.lang.String> dev.bladejava.Login.page(java.lang.String,java.lang.String)
                public dev.bladejava.Blade$Caller dev.bladejava.Blade.as(java.lang.String)
                public dev.bladejava.Job dev.bladejava.Job.model(java.lang.String)
                public dev.bladejava.Login$Person(java.lang.String,java.lang.String)
                public dev.bladejava.Page(java.util.List<T>,long,int,int)
                public dev.bladejava.Problem dev.bladejava.Problem.code(java.lang.String)
                public dev.bladejava.Problem(java.lang.String)
                public dev.bladejava.Response dev.bladejava.Response.header(java.lang.String,java.lang.String)
                public dev.bladejava.Response dev.bladejava.Response.status(int)
                public dev.bladejava.Secret(java.lang.String)
                public dev.bladejava.Slice(java.util.List<T>,java.util.Optional<java.lang.String>)
                public dev.bladejava.Upload dev.bladejava.Upload.publicly()
                public final boolean dev.bladejava.Login$Person.equals(java.lang.Object)
                public final boolean dev.bladejava.Page.equals(java.lang.Object)
                public final boolean dev.bladejava.Slice.equals(java.lang.Object)
                public final class dev.bladejava.Blade
                public final class dev.bladejava.Cache<K,V>
                public final class dev.bladejava.Db
                public final class dev.bladejava.Job
                public final class dev.bladejava.Json
                public final class dev.bladejava.Mail
                public final class dev.bladejava.Model
                public final class dev.bladejava.Paging
                public final class dev.bladejava.Request
                public final class dev.bladejava.Response
                public final class dev.bladejava.Secret
                public final class dev.bladejava.Upload
                public final class dev.bladejava.User
                public final enum dev.bladejava.Who
                public final int dev.bladejava.Login$Person.hashCode()
                public final int dev.bladejava.Page.hashCode()
                public final int dev.bladejava.Slice.hashCode()
                public final java.lang.String dev.bladejava.Login$Person.toString()
                public final java.lang.String dev.bladejava.Page.toString()
                public final java.lang.String dev.bladejava.Slice.toString()
                public final record dev.bladejava.Page<T>
                public final record dev.bladejava.Slice<T>
                public int dev.bladejava.Blade.port()
                public int dev.bladejava.Json.hashCode()
                public int dev.bladejava.Page.page()
                public int dev.bladejava.Page.size()
                public int dev.bladejava.Secret.hashCode()
                public int dev.bladejava.Upload.hashCode()
                public java.lang.String dev.bladejava.Blade.signIn(java.lang.String)
                public java.lang.String dev.bladejava.Job.key()
                public java.lang.String dev.bladejava.Job.think(java.lang.String,java.lang.String...)
                public java.lang.String dev.bladejava.Json.toString()
                public java.lang.String dev.bladejava.Login$Person.id()
                public java.lang.String dev.bladejava.Login$Person.name()
                public java.lang.String dev.bladejava.Request.body()
                public java.lang.String dev.bladejava.Request.header(java.lang.String)
                public java.lang.String dev.bladejava.Request.hmac(dev.bladejava.Secret,java.lang.String)
                public java.lang.String dev.bladejava.Request.ip()
                public java.lang.String dev.bladejava.Request.query(java.lang.String)
                public java.lang.String dev.bladejava.Secret.toString()
                public java.lang.String dev.bladejava.Secret.value()
                public java.lang.String dev.bladejava.Upload.name()
                public java.lang.String dev.bladejava.Upload.toString()
                public java.lang.String dev.bladejava.Upload.type()
                public java.lang.String dev.bladejava.User.email()
                public java.lang.String dev.bladejava.User.name()
                public java.time.Instant dev.bladejava.Job.now()
                public java.util.List<T> dev.bladejava.Page.items()
                public java.util.List<T> dev.bladejava.Slice.items()
                public java.util.Optional<V> dev.bladejava.Cache.getIfPresent(K)
                public java.util.Optional<java.lang.String> dev.bladejava.Job.hear(java.time.Duration)
                public java.util.Optional<java.lang.String> dev.bladejava.Slice.next()
                public long dev.bladejava.Page.total()
                public long dev.bladejava.Upload.size()
                public long dev.bladejava.User.id()
                public static <K,V> dev.bladejava.Cache<K, V> dev.bladejava.Cache.of(int,java.time.Duration)
                public static <T extends dev.bladejava.Settings> T dev.bladejava.Settings.get(java.lang.Class<T>)
                public static <T> T dev.bladejava.Db.one(java.lang.Class<T>,java.lang.String,java.lang.Object...)
                public static <T> T dev.bladejava.Json.read(java.lang.String,java.lang.Class<T>)
                public static <T> dev.bladejava.Page<T> dev.bladejava.Db.page(java.lang.Class<T>,dev.bladejava.Paging,java.lang.String,java.lang.Object...)
                public static <T> dev.bladejava.Slice<T> dev.bladejava.Db.after(java.lang.Class<T>,dev.bladejava.Paging,java.lang.String,java.lang.Object...)
                public static <T> java.util.List<T> dev.bladejava.Db.list(java.lang.Class<T>,java.lang.String,java.lang.Object...)
                public static dev.bladejava.Blade dev.bladejava.Blade.run(java.lang.Object...)
                public static dev.bladejava.Model dev.bladejava.Model.calls(java.lang.String,java.lang.Object...)
                public static dev.bladejava.Model dev.bladejava.Model.of(dev.bladejava.Model...)
                public static dev.bladejava.Model dev.bladejava.Model.says(java.lang.String)
                public static dev.bladejava.Paging dev.bladejava.Paging.after(java.lang.String,int)
                public static dev.bladejava.Paging dev.bladejava.Paging.page(int,int)
                public static dev.bladejava.Problem dev.bladejava.Problem.at(java.lang.String,java.lang.String)
                public static dev.bladejava.Problem dev.bladejava.Problem.conflict(java.lang.String)
                public static dev.bladejava.Problem dev.bladejava.Problem.forbidden(java.lang.String)
                public static dev.bladejava.Problem dev.bladejava.Problem.notFound(java.lang.String)
                public static dev.bladejava.Request dev.bladejava.Request.of(java.lang.String,java.lang.String...)
                public static dev.bladejava.Response dev.bladejava.Response.of(java.lang.String,byte[])
                public static dev.bladejava.Response dev.bladejava.Response.of(java.lang.String,java.lang.String)
                public static dev.bladejava.Response dev.bladejava.Response.redirect(java.lang.String)
                public static dev.bladejava.Upload dev.bladejava.Upload.of(java.lang.String,java.lang.String,byte[])
                public static dev.bladejava.Who dev.bladejava.Who.valueOf(java.lang.String)
                public static dev.bladejava.Who[] dev.bladejava.Who.values()
                public static final class dev.bladejava.Blade$Caller
                public static final dev.bladejava.Who dev.bladejava.Who.ADMIN
                public static final dev.bladejava.Who dev.bladejava.Who.ANY_USER
                public static final dev.bladejava.Who dev.bladejava.Who.EVERYONE
                public static final dev.bladejava.Who dev.bladejava.Who.GUEST
                public static final dev.bladejava.Who dev.bladejava.Who.USER
                public static final record dev.bladejava.Login$Person
                public static int dev.bladejava.Db.run(java.lang.String,java.lang.Object...)
                public static java.lang.String dev.bladejava.Json.write(java.lang.Object)
                public static java.time.Instant dev.bladejava.Db.now()
                public static void dev.bladejava.Blade.main(java.lang.String...)
                public static void dev.bladejava.Job.say(java.lang.String,java.lang.Object)
                public static void dev.bladejava.Job.show(java.lang.String)
                public static void dev.bladejava.Mail.send(java.lang.String,java.lang.String,java.lang.String,java.lang.Object...)
                public void dev.bladejava.Blade.advance(java.time.Duration)
                public void dev.bladejava.Blade.answer(boolean)
                public void dev.bladejava.Blade.close()
                public void dev.bladejava.Cache.clear()
                public void dev.bladejava.Cache.invalidate(K)
                public void dev.bladejava.Cache.put(K,V)
                public void dev.bladejava.Job.sleep(java.time.Duration)
                public void dev.bladejava.Upload.delete()""", String.join("\n", reachable()));
    }

    /** The methods of Job that take a step differ only in how many arguments it has, so they are counted. */
    private static TreeSet<String> reachable() throws Exception {
        var found = new TreeSet<String>();
        var steps = new TreeMap<String, Integer>();
        var classes = Path.of(Blade.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (var files = Files.list(classes.resolve("dev/bladejava"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                var type = Class.forName("dev.bladejava." + file.getFileName().toString().replace(".class", ""));
                if (!isReachable(type) || type.getEnclosingClass() == Job.class) continue;
                found.add(type.toGenericString());
                Stream.of(type.getDeclaredFields(), type.getDeclaredConstructors(), type.getDeclaredMethods())
                        .flatMap(Stream::of)
                        .filter(member -> isOpen(((Member) member).getModifiers()) && !((Member) member).isSynthetic())
                        .map(PublicApiTest::describe)
                        .forEach(member -> {
                            if (member.contains("dev.bladejava.Job$")) steps.merge(member.replaceAll(".*dev\\.bladejava\\.((?:Job|Blade\\$Caller)\\.\\w+)\\(.*", "$1"), 1, Integer::sum);
                            else found.add(member);
                        });
            }
        }
        steps.forEach((name, count) -> found.add(count + " public " + name));
        return found;
    }

    /** A public class inside a package-private one cannot be named from outside. */
    private static boolean isReachable(Class<?> type) {
        for (var c = type; c != null; c = c.getEnclosingClass()) {
            if (!isOpen(c.getModifiers())) return false;
        }
        return true;
    }

    private static boolean isOpen(int modifiers) {
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
    }

    private static String describe(Object member) {
        return switch (member) {
            case Field field -> field.toGenericString();
            case Executable executable -> executable.toGenericString();
            default -> throw new AssertionError(member);
        };
    }
}
