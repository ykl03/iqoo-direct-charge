package dev.iqooui.charge;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Best-effort discovery of the obfuscated stock charge request method. */
final class StockReflection {
    static Method request(Class<?> controller) throws NoSuchMethodException {
        for (Class<?> type = controller; type != null && type != Object.class; type = type.getSuperclass()) {
            Method named = null;
            for (Method method : type.getDeclaredMethods()) {
                if (!shape(method, false) || !"p0".equals(method.getName())) continue;
                if (named != null) throw new NoSuchMethodException("Ambiguous stock charge request p0");
                named = method;
            }
            if (named != null) return accessible(named);
        }

        Method candidate = null;
        int count = 0;
        for (Class<?> type = controller; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!shape(method, true)) continue;
                candidate = method;
                count++;
            }
        }
        if (count != 1) throw new NoSuchMethodException(count == 0
                ? "Stock charge request not found" : "Ambiguous stock charge request");
        return accessible(candidate);
    }

    private static Method accessible(Method method) {
        method.setAccessible(true);
        return method;
    }

    private static boolean shape(Method method, boolean callbackInterface) {
        if (Modifier.isStatic(method.getModifiers()) || method.isSynthetic() || method.isBridge()
                || method.getReturnType() != void.class || method.getParameterCount() != 2) return false;
        Class<?>[] params = method.getParameterTypes();
        if (params[0] != boolean.class || params[1].isPrimitive()) return false;
        return !callbackInterface || params[1].isInterface();
    }

    private StockReflection() { }
}
