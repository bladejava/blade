package dev.bladejava;

import java.util.Objects;
import java.util.Optional;

/**
 * Another way to sign in, such as GitHub, WeChat, or an SMS code. Blade discovers classes that implement this
 * interface, creates and checks the {@code state}, links or creates the user, and sets the session cookie.
 */
public interface Login {
    /** Whoever came back from the external login service. Accounts are identified by service and {@code id}, never by email. */
    record Person(String id, String name) {
        public Person {
            if (id == null || id.isBlank()) throw new Problem("Login person id must not be blank");
            Objects.requireNonNull(name, "Login person name must not be null");
        }
    }

    /**
     * The external authorization URL to send the browser to, or empty for a direct {@code POST /api/blade/login/{name}}
     * flow such as an SMS code or mini program.
     */
    default Optional<String> page(String back, String state) {
        return Optional.empty();
    }

    /** Turns the callback or POST request into the authenticated person, or throws a {@link Problem}. */
    Person person(Request request) throws Exception;
}
