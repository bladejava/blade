package dev.bladejava.internal.parts;

import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.InPerson;
import dev.bladejava.internal.model.Sessions;
import dev.bladejava.internal.run.BladeApp;
import dev.bladejava.internal.run.SettingsStore;
import dev.bladejava.internal.run.Users;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/** Blade's built-in actions for the signed-in person's account, two-factor login and personal API tokens. */
public final class AccountActions implements Action.BeforeWrite {
    public record RecoveryCodes(List<String> recoveryCodes) {}

    private static final ScopedValue<Users.CheckedPassword> CHECKED = ScopedValue.newInstance();
    /** Their first parameter is the password. */
    private static final Set<String> PASSWORD_FIRST = Set.of("changePassword", "deleteAccount", "disable2fa");

    private final BladeApp app;
    private final String name;
    private final Crypto crypto;
    private final SettingsStore settings;

    public AccountActions(BladeApp app) {
        this.app = app;
        this.name = app.name;
        this.crypto = app.crypto;
        this.settings = app.settings;
    }

    /** Checks the password, and hashes a new one, before the transaction: PBKDF2 must not hold a connection. */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T around(Action action, Object[] arguments, Callable<T> write) throws Exception {
        var method = action.method().getName();
        if (!PASSWORD_FIRST.contains(method)) return write.call();
        var me = ((Users.Principal) Sessions.CURRENT.get()).user();
        var password = ((Optional<String>) arguments[0]).orElse("");
        var newPassword = method.equals("changePassword") ? Optional.of((String) arguments[1]) : Optional.<String>empty();
        return ScopedValue.where(CHECKED, Users.checkPassword(app, me, password, newPassword)).call(write::call);
    }

    /** Returns program actions together with Blade's built-in actions (app may be null for client generation). */
    public static Map<String, Action> withOwn(Map<String, Action> program, BladeApp app) {
        var all = new LinkedHashMap<>(program);
        var account = app == null ? null : new AccountActions(app);
        var admin = app == null ? null : new AdminActions(app);
        Stream.concat(
                        Arrays.stream(AccountActions.class.getDeclaredMethods())
                                .filter(method -> method.isAnnotationPresent(Read.class) || method.isAnnotationPresent(Write.class))
                                .map(method -> Action.of(account, method)),
                        AdminActions.actionsOf(admin))
                .sorted(Comparator.comparing(Action::write).thenComparing(Action::name))
                .forEach(action -> all.put(action.name(), action));
        return all;
    }

    @InPerson @Write
    String changeName(User me, String name) {
        return Users.updateName(me, name).name();
    }

    @InPerson @Write(limit = "5/hour")
    void changePassword(User me, Optional<String> currentPassword, String newPassword) {
        Users.changePassword((Users.Principal) Sessions.CURRENT.get(), CHECKED.get());
    }

    @InPerson @Write(limit = "5/hour")
    void deleteAccount(User me, Optional<String> password) {
        Users.deleteAccount(me, CHECKED.get());
    }

    @InPerson @Write
    Users.TotpSetup setup2fa(User me) {
        return Users.setup2fa(me, name, crypto);
    }

    @InPerson @Write
    RecoveryCodes enable2fa(User me, String code) {
        return new RecoveryCodes(Users.enable2fa(me, code, crypto));
    }

    @InPerson @Write(limit = "5/hour")
    void disable2fa(User me, Optional<String> password, Optional<String> code) {
        Users.disable2fa(me, CHECKED.get(), code.orElse(""), crypto, settings.twoFactorPolicy());
    }

    @InPerson @Read
    List<Users.ApiToken> tokens(User me) {
        return Users.listTokens(me);
    }

    /** Before two-factor login that the server requires, a person may set it up and see to the account, but not hand out a token. */
    @InPerson @Write
    Users.CreatedToken createToken(User me, String name) {
        if (Users.requires2faSetup(me, ((Users.Principal) Sessions.CURRENT.get()).totpEnabled(), settings.twoFactorPolicy())) {
            throw Problem.forbidden("Two-factor authentication is required. Set it up first.");
        }
        return Users.createToken(me, name);
    }

    @InPerson @Write
    void deleteToken(User me, long id) {
        if (!Users.deleteToken(me, id)) throw Problem.notFound("There is no token " + id);
    }
}
