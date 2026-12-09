package dev.bladejava.internal.model;

import java.util.Map;
import java.util.Optional;

/** Resolves a tool name inside a group or across groups, excluding webhooks. */
public final class ToolLookup {
    private ToolLookup() {}

    public static Optional<Action> find(Map<String, Action> actions, String group, String name) {
        return Optional.ofNullable(actions.get(name.contains(".") ? name : group + "." + name)).filter(action -> !action.isWebhook());
    }
}
