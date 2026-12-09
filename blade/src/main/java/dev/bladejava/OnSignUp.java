package dev.bladejava;

/**
 * Hook run inside the same database write transaction whenever a new user completes sign-up
 * (by email/password or first-time external {@link Login}). Blade discovers classes that implement
 * this interface automatically. Runs with transaction rules: {@link Db}, {@link Settings#get}, and
 * {@link Mail#send} are allowed; network calls and threads are forbidden.
 */
@FunctionalInterface
public interface OnSignUp {
    void onSignUp(User user);
}
