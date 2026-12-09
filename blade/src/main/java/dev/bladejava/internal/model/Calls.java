package dev.bladejava.internal.model;

import dev.bladejava.Db;
import dev.bladejava.Paging;

import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * Finds what a call such as Db.list(Slot.class, "select ...", a, b) is given, while a method is read from top to bottom.
 * javac writes the type, the text and the array for the values next to each other, then fills the array: each value
 * starts with dup and ends with aastore. So the array is complete at the first of those that no dup follows.
 */
public final class Calls {
    /** The three instructions before the array was made, and its size. Db.page has its Paging between the type and the text. */
    public record Given(Instruction earlier, Instruction type, Instruction text, int values) {
        public Optional<String> constantText() {
            return text instanceof ConstantInstruction constant && constant.constantValue() instanceof String sql ? Optional.of(sql) : Optional.empty();
        }
    }

    private static final class StringArray {
        public final String[] items;
        public boolean constant;

        public StringArray(int size) {
            this.items = size >= 0 ? new String[size] : new String[0];
            this.constant = size >= 0;
        }

        public Optional<List<String>> result() {
            if (!constant) return Optional.empty();
            for (var item : items) {
                if (item == null) return Optional.empty();
            }
            return Optional.of(List.of(items));
        }
    }

    private final Deque<Given> open = new ArrayDeque<>(); // the innermost array first
    private final Deque<StringArray> openStrings = new ArrayDeque<>();
    private final List<Instruction> last = new ArrayList<>(List.of());
    private Optional<Given> complete = Optional.empty();
    private Optional<List<String>> completeStrings = Optional.empty();

    public void see(Instruction instruction) {
        if (instruction.opcode() == Opcode.AASTORE && !openStrings.isEmpty()) {
            var arr = openStrings.peek();
            if (before(1) instanceof ConstantInstruction val && val.constantValue() instanceof String text
                    && before(2) instanceof ConstantInstruction idx && idx.constantValue() instanceof Integer i
                    && i >= 0 && i < arr.items.length) {
                arr.items[i] = text;
            } else {
                arr.constant = false;
            }
        }
        boolean ends = !last.isEmpty() && List.of(Opcode.AASTORE, Opcode.ANEWARRAY).contains(last.getLast().opcode()) && instruction.opcode() != Opcode.DUP;
        complete = ends ? Optional.ofNullable(open.poll()) : Optional.empty();
        if (ends && !openStrings.isEmpty()) {
            completeStrings = openStrings.pop().result();
        } else {
            completeStrings = Optional.empty();
        }
        if (instruction.opcode() == Opcode.ANEWARRAY) {
            int size = before(1) instanceof ConstantInstruction constant && constant.constantValue() instanceof Integer number ? number : -1;
            open.push(new Given(before(4), before(3), before(2), size));
            if (instruction instanceof NewReferenceArrayInstruction arr && arr.componentType().asInternalName().equals("java/lang/String")) {
                openStrings.push(new StringArray(size));
            }
        }
        last.add(instruction);
        if (last.size() > 4) last.removeFirst();
    }

    private Instruction before(int distance) {
        return last.size() < distance ? null : last.get(last.size() - distance);
    }

    /** What the call seen last is given, when its values were written one by one. */
    public Optional<Given> given() {
        return complete;
    }

    /** Constant String varargs array passed to the call seen last, such as {@code job.think(q, "search", "refund")}. */
    public Optional<List<String>> constantStrings() {
        return completeStrings;
    }

    /** The primitive behind Integer.TYPE, which is how int.class is compiled. */
    public static Optional<Class<?>> primitive(Instruction instruction) {
        if (!(instruction instanceof FieldInstruction field) || !field.name().equalsString("TYPE")) return Optional.empty();
        return switch (field.owner().asInternalName()) {
            case "java/lang/Integer" -> Optional.of(int.class);
            case "java/lang/Long" -> Optional.of(long.class);
            case "java/lang/Double" -> Optional.of(double.class);
            case "java/lang/Boolean" -> Optional.of(boolean.class);
            default -> Optional.empty();
        };
    }
}
