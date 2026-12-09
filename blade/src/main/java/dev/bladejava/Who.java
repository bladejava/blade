package dev.bladejava;

/** Who may call an action. */
public enum Who {
    /** Whoever is signed in. The method takes a {@link User} and uses it, so that nobody gets what belongs to others. */
    USER,
    /** Whoever is signed in, for what is the same for all of them. */
    ANY_USER,
    /** Also without signing in, and still with a {@link User} of their own, who can start jobs and sign up later. */
    GUEST,
    ADMIN,
    /** Also without signing in. */
    EVERYONE
}
