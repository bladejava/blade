package dev.bladejava.internal.model;

import dev.bladejava.Page;
import dev.bladejava.Paging;
import dev.bladejava.Slice;
import dev.bladejava.internal.spi.Access;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Model-layer helpers for {@link Paging} parameters and wire representations. */
public final class PagingModel {
    public static final int SIZE = 20;
    public static final int MAX_SIZE = 100;

    private PagingModel() {}

    public static Types.Fields fields(Types.Fields others, Method method, String label) {
        if (List.of(method.getParameterTypes()).stream().filter(Paging.class::equals).count() > 1) {
            throw new IllegalStateException(label + " takes more than one Paging. A list has one way through it.");
        }
        var slice = method.getReturnType() == Slice.class;
        if (!slice && method.getReturnType() != Page.class) {
            throw new IllegalStateException(label + " takes a Paging, so it returns the Page of Db.page or the Slice of Db.after.");
        }
        var list = new ArrayList<>(others.list());
        list.add(new Types.Field(slice ? "after" : "page", new Types.OptionalOf(Types.kindOf(slice ? String.class : Integer.class)), null));
        list.add(new Types.Field("size", new Types.OptionalOf(Types.kindOf(Integer.class)), null));
        for (var field : list.subList(list.size() - 2, list.size())) {
            if (others.list().stream().anyMatch(other -> other.name().equals(field.name()))) {
                throw new IllegalStateException(label + " takes a Paging, which the caller sends as " + field.name() + ". Rename the parameter '" + field.name() + "'.");
            }
        }
        return new Types.Fields(others.owner(), List.copyOf(list));
    }

    public static Paging sent(Object first, Object size) {
        int rows = ((Optional<?>) size).map(Integer.class::cast).orElse(SIZE);
        var value = ((Optional<?>) first).orElse(null);
        return (Paging) (value instanceof String next
                ? Access.get().newPaging(1, rows, Optional.of(next))
                : Access.get().newPaging(value == null ? 1 : (Integer) value, rows, Optional.empty()));
    }

    public static List<Object> sent(Paging paging, boolean slice) {
        var access = Access.get();
        var after = access.pagingAfter(paging);
        if (!slice && after.isPresent()) {
            throw new IllegalArgumentException("This action returns a Page, which goes by Paging.page(page, size), not by a cursor");
        }
        return List.of(slice ? after : Optional.of(access.pagingPage(paging)), Optional.of(access.pagingSize(paging)));
    }
}
