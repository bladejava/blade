package dev.bladejava;

import java.util.Set;

/** Whoever is signed in and calls the action. A job keeps the one who started it as they were then. A guest has an empty name and email. */
public final class User {
    private final long id;
    private final String name;
    private final String email;
    private final boolean admin;
    private final boolean guest;
    private final Set<String> roles;

    /** Not a record: a program could take one as an argument, and then a caller could say who they are. */
    User(long id, String name, String email, boolean admin, boolean guest) {
        this(id, name, email, admin, guest, Set.of());
    }

    User(long id, String name, String email, boolean admin, boolean guest, Set<String> roles) {
        this.id = id;
        this.name = name;
        this.email = email;
        this.admin = admin;
        this.guest = guest;
        this.roles = Set.copyOf(roles);
    }

    public long id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String email() {
        return email;
    }

    public boolean admin() {
        return admin;
    }

    /** Whether this user has been granted the given role. */
    public boolean has(String role) {
        return role != null && roles.contains(role);
    }

    Set<String> roles() {
        return roles;
    }

    /** Kept by a cookie, and not signed up yet. */
    boolean isGuest() {
        return guest;
    }
}
