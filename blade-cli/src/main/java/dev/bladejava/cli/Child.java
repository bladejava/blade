package dev.bladejava.cli;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Runs the program in the child process, and ends it when blade run stops or is killed. */
final class Child {
    private Child() {}

    static void main(String[] args) throws Throwable {
        Thread.ofPlatform().daemon().name("blade-parent").start(Child::exitWithParent);
        var type = Class.forName(args[0]);
        var main = findMain(type);
        main.setAccessible(true);
        Object target = null;
        try {
            if (!Modifier.isStatic(main.getModifiers())) {
                var constructor = type.getDeclaredConstructor();
                constructor.setAccessible(true);
                target = constructor.newInstance();
            }
            main.invoke(target, main.getParameterCount() == 0 ? new Object[0] : new Object[] {new String[0]});
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** Like the java command, main(String[]) comes before main(). */
    private static Method findMain(Class<?> type) throws NoSuchMethodException {
        try {
            return type.getDeclaredMethod("main", String[].class);
        } catch (NoSuchMethodException e) {
            return type.getDeclaredMethod("main");
        }
    }

    private static void exitWithParent() {
        try {
            System.in.transferTo(OutputStream.nullOutputStream());
        } catch (IOException e) {
            // A broken pipe means the same as a closed one.
        }
        System.exit(0);
    }
}
