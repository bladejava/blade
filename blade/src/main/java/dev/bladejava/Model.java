package dev.bladejava;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * For tests: a model that answers every {@code think} with the next turn instead of calling a real one, so a test costs
 * nothing and gives the same answer each time. Give it to {@link Blade#run}. A think with no turn left fails the test.
 */
public final class Model {
    /** Text, or a call of an action with its arguments. */
    record Turn(Optional<String> text, Optional<String> action, List<Object> arguments) {}

    final List<Turn> turns;
    private final AtomicInteger cursor = new AtomicInteger();

    private Model(List<Turn> turns) {
        this.turns = turns;
    }

    Optional<Turn> nextTurn() {
        int idx = cursor.getAndIncrement();
        return idx < turns.size() ? Optional.of(turns.get(idx)) : Optional.empty();
    }

    int usedTurns() {
        return cursor.get();
    }

    /** These turns, in this order. */
    public static Model of(Model... turns) {
        return new Model(Stream.of(turns).flatMap(model -> model.turns.stream()).toList());
    }

    /** A turn in which the model answers this text. */
    public static Model says(String text) {
        return new Model(List.of(new Turn(Optional.of(text), Optional.empty(), List.of())));
    }

    /** A turn in which the model calls one of the actions it was given, by name, with these arguments. */
    public static Model calls(String action, Object... arguments) {
        return new Model(List.of(new Turn(Optional.empty(), Optional.of(action), Arrays.asList(arguments))));
    }
}
