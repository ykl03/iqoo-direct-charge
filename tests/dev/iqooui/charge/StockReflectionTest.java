package dev.iqooui.charge;

import java.lang.reflect.Method;

public final class StockReflectionTest {
    interface Callback { }

    static final class Known {
        boolean called;
        void p0(boolean enabled, Callback callback) { called = true; }
    }

    static final class Renamed {
        boolean called;
        void q0(boolean enabled, Callback callback) { called = true; }
        void other(boolean enabled) { }
    }

    static final class Ambiguous {
        void p0(boolean enabled, Callback callback) { }
        void p0(boolean enabled, String callback) { }
    }

    static final class WrongShape {
        static void p0(boolean enabled, Callback callback) { }
        void p0(int enabled, Callback callback) { }
        void p0(boolean enabled) { }
        boolean p0(boolean enabled, Callback callback, int n) { return false; }
    }

    private static void check(boolean ok, String label) throws Exception {
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        Method known = StockReflection.request(Known.class);
        check(known.getName().equals("p0"), "prefer named p0");
        Known instance = new Known();
        known.invoke(instance, true, null);
        check(instance.called, "call known p0");

        Renamed renamed = new Renamed();
        StockReflection.request(Renamed.class).invoke(renamed, false, null);
        check(renamed.called, "discover unique shaped method");

        boolean ambiguous = false;
        try { StockReflection.request(Ambiguous.class); } catch (NoSuchMethodException expected) { ambiguous = true; }
        check(ambiguous, "reject ambiguous p0 overloads");

        boolean wrong = false;
        try { StockReflection.request(WrongShape.class); } catch (NoSuchMethodException expected) { wrong = true; }
        check(wrong, "ignore static and malformed methods");
        System.out.println("PASS: stock request discovery");
    }
}
