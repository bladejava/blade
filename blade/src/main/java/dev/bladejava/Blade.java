package dev.bladejava;

import dev.bladejava.internal.spi.Engine;
import java.io.Serializable;
import java.time.Duration;

/**
 * Finds the actions of the program and serves them over HTTP and MCP. {@code java -cp ... dev.bladejava.Blade} runs the program.
 */
public final class Blade implements AutoCloseable {
    final Engine.Handle handle;

    Blade(Engine.Handle handle) {
        this.handle = handle;
    }

    /**
     * Runs the program that is on the class path. {@code --check} only starts it, with a new database that is deleted again, and
     * {@code --client <outPath>} writes {@code blade.ts}.
     */
    public static void main(String... arguments) {
        Engine.get().main(arguments);
    }

    /**
     * Runs the program on a free port, with a new database on the server of DATABASE_URL that close deletes.
     * Each object given replaces the one Blade would create of its class; a {@link Model} answers the model's turns.
     * Each read for a USER is made again by a stranger, and close fails if the stranger got the same answer.
     */
    public static Blade run(Object... instead) {
        return new Blade(Engine.get().run(instead));
    }

    /** Signs in a user with this name, and makes one if there is none. The first is an admin. Send the result as Authorization: Bearer. */
    public String signIn(String name) {
        return handle.signIn(name);
    }

    /** Calls actions as the user of this token, which {@link #signIn} gave, as in {@code blade.as(ann).call(Bookings::book, slot)}. */
    public Caller as(String token) {
        return new Caller(this, (User) handle.userForToken(token));
    }

    /** Answers the question that has waited longest, and returns when its job waits again or is over. */
    public void answer(boolean yes) {
        handle.answer(yes);
    }

    /** Moves the clock of the database, and returns when everything that became due has run. */
    public void advance(Duration time) {
        handle.advance(time);
    }

    public int port() {
        return handle.port();
    }

    @Override
    public void close() {
        handle.close();
    }

    /**
     * Calls actions through Blade as one user, with Job and User filled in, as HTTP would. Answers the result, or null
     * when it is a job that waits: for an answer, the clock or a message. Then {@link #answer} and {@link #advance} go on.
     */
    public static final class Caller {
        private final Blade blade;
        private final User user;

        private Caller(Blade blade, User user) {
            this.blade = blade;
            this.user = user;
        }

        public <R> R call(Job.Returns0<R> action, Object... arguments) {
            return invoke(action, arguments);
        }

        public <A, R> R call(Job.Returns1<A, R> action, Object... arguments) {
            return invoke(action, arguments);
        }

        public <A, B, R> R call(Job.Returns2<A, B, R> action, Object... arguments) {
            return invoke(action, arguments);
        }

        public <A, B, C, R> R call(Job.Returns3<A, B, C, R> action, Object... arguments) {
            return invoke(action, arguments);
        }

        public <A, B, C, D, R> R call(Job.Returns4<A, B, C, D, R> action, Object... arguments) {
            return invoke(action, arguments);
        }

        public <A, B, C, D, E, R> R call(Job.Returns5<A, B, C, D, E, R> action, Object... arguments) {
            return invoke(action, arguments);
        }

        public void call(Job.Does0 action, Object... arguments) {
            invoke(action, arguments);
        }

        public <A> void call(Job.Does1<A> action, Object... arguments) {
            invoke(action, arguments);
        }

        public <A, B> void call(Job.Does2<A, B> action, Object... arguments) {
            invoke(action, arguments);
        }

        public <A, B, C> void call(Job.Does3<A, B, C> action, Object... arguments) {
            invoke(action, arguments);
        }

        public <A, B, C, D> void call(Job.Does4<A, B, C, D> action, Object... arguments) {
            invoke(action, arguments);
        }

        public <A, B, C, D, E> void call(Job.Does5<A, B, C, D, E> action, Object... arguments) {
            invoke(action, arguments);
        }

        @SuppressWarnings("unchecked")
        private <R> R invoke(Serializable reference, Object[] arguments) {
            return (R) blade.handle.callAction(user, reference, arguments);
        }
    }
}
