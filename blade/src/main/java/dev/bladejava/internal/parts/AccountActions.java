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
import java.util.stream.Stream;

/** Blade's built-in actions for the signed-in person's account, two-factor login and personal API tokens. */
public final class AccountActions {
    public record RecoveryCodes(List<String> recoveryCodes) {}

    private final String name;
    private final Crypto crypto;
    private final SettingsStore settings;

    public AccountActions(String name, Crypto crypto, SettingsStore settings) {
        this.name = name;
        this.crypto = crypto;
        this.settings = settings;
    }

    /** Returns program actions together with Blade's built-in actions (app may be null for client generation). */
    public static Map<String, Action> withOwn(Map<String, Action> program, BladeApp app) {
        var all = new LinkedHashMap<>(program);
        var account = app == null ? null : new AccountActions(app.name, app.crypto, app.settings);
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
        Users.changePassword((Users.Principal) Sessions.CURRENT.get(), currentPassword.orElse(""), newPassword);
    }

    @InPerson @Write(limit = "5/hour")
    void deleteAccount(User me, Optional<String> password) {
        Users.deleteAccount(me, password);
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
        Users.disable2fa(me, password.orElse(""), code.orElse(""), crypto, settings.twoFactorPolicy());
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
