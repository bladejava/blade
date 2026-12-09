package dev.bladejava.internal.model;

import dev.bladejava.User;

import java.util.Map;
import java.util.Optional;

/** What a caller sent, and from where. The key makes a repeated call return the first one's result. */
public record Call(Map<String, ?> arguments, Optional<String> key, Optional<User> user, String ip) {}
