// Adapted from iqooui-motion (GPL-3.0); see NOTICE.md.
package dev.iqooui.charge;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Uses only the matching stock GameCube sidebar action, including its confirmation. */
final class GameDirectCharge {
    static final String PKG = ChargeSettings.HOST_PACKAGE;
    private static final String TAG = "IqoouiDirectCharge";
    static boolean target(String pkg, String process) {
        return PKG.equals(pkg) && (PKG + ":assistantui").equals(process);
    }

    static void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> manager = Class.forName("com.vivo.gameassistant.r", false, loader);
        Method lifecycle = method(manager, "x1", void.class, boolean.class);
        // U0() returns the stock foreground app on both reviewed controller variants.
        Method foreground = method(manager, "U0", String.class);
        Method getter = manager.getDeclaredMethod("c0");
        Class<?> controller = getter.getReturnType();
        if (controller.isPrimitive() || controller == Void.TYPE) throw new NoSuchMethodException("Stock charge controller unavailable");
        Method current = method(manager, "c0", controller);
        Method open = method(controller, "isOpen", boolean.class);
        Method request = StockReflection.request(controller);
        Field context = chargeContext(manager);
        if (!"if.c".equals(controller.getName()) && !"df.c".equals(controller.getName())
                || !"p0".equals(request.getName())) {
            DiagnosticLog.info("Trying untested GameCube hook: controller=" + controller.getName()
                    + ", request=" + request.getName());
        }
        Handler main = new Handler(Looper.getMainLooper());
        final class Watch extends BroadcastReceiver {
            final GamePowerSession session = new GamePowerSession();
            Object owner;
            String activePackage;
            volatile Object generation;
            Context app;
            Object ownedController;
            boolean moduleAction;
            final Runnable attempt = this::requestIfEligible;

            void enter(Object managerObject) {
                try {
                    String pkg = (String) foreground.invoke(managerObject);
                    if (owner == managerObject && pkg != null && pkg.equals(activePackage)) return;
                    leave();
                    Context c = (Context) context.get(managerObject);
                    if (!ChargePolicy.validPackage(pkg)) {
                        DiagnosticLog.info(c, "Stock foreground package unavailable; no request sent");
                        return;
                    }
                    if (c == null || !PKG.equals(c.getPackageName())
                            || (c.getApplicationInfo().flags & ApplicationInfo.FLAG_SYSTEM) == 0) return;
                    Context application = c.getApplicationContext();
                    if (application == null) return;
                    if (ConfigProvider.thresholdFor(application, pkg) == ChargePolicy.DENIED) {
                        DiagnosticLog.info(application, "GameCube configuration did not authorize foreground " + pkg);
                        return;
                    }
                    IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                    filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
                    filter.addAction(Intent.ACTION_SCREEN_OFF);
                    Intent battery = Build.VERSION.SDK_INT >= 33
                            ? application.registerReceiver(this, filter, Context.RECEIVER_NOT_EXPORTED)
                            : application.registerReceiver(this, filter);
                    app = application;
                    owner = managerObject;
                    activePackage = pkg;
                    generation = new Object();
                    session.enter();
                    update(battery);
                    DiagnosticLog.info(application, "Watching wired power in game; app=" + pkg);
                } catch (Exception | LinkageError e) { leave(); DiagnosticLog.warn(app, "Watch unavailable", e); }
            }
            void exit(Object managerObject) {
                // GameCube can clear its package before dispatching an exit.
                if (owner == managerObject) leave();
            }
            void leave() {
                generation = null;
                activePackage = null;
                main.removeCallbacks(attempt);
                Object stock = ownedController;
                ownedController = null;
                boolean owned = session.takeOwnedCharge();
                session.leave();
                if (owned && stock != null) {
                    try {
                        if (Boolean.TRUE.equals(open.invoke(stock))) {
                            invokeStock(stock, false);
                            DiagnosticLog.info(app, "Sent stock off request on game exit");
                        }
                    } catch (Exception | LinkageError e) { DiagnosticLog.warn(app, "Stock off request skipped", e); }
                }
                owner = null;
                Context previous = app;
                app = null;
                if (previous != null) try { previous.unregisterReceiver(this); }
                catch (RuntimeException ignored) { }
            }
            void update(Intent battery) {
                boolean connected = wired(battery);
                if (!connected) ownedController = null;
                session.power(connected);
                if (session.pending()) {
                    if (!main.hasCallbacks(attempt)) main.postDelayed(attempt, 250);
                } else main.removeCallbacks(attempt);
            }
            @Override public void onReceive(Context c, Intent event) {
                if (app == null || event == null) return;
                if (Intent.ACTION_SCREEN_OFF.equals(event.getAction())) leave();
                else if (Intent.ACTION_POWER_DISCONNECTED.equals(event.getAction())) update(null);
                else if (Intent.ACTION_BATTERY_CHANGED.equals(event.getAction())) update(event);
            }
            void invokeStock(Object stock, boolean enable) throws ReflectiveOperationException {
                moduleAction = true;
                try { request.invoke(stock, enable, null); }
                finally { moduleAction = false; }
            }
            void requestIfEligible() {
                if (!session.pending() || app == null) return;
                try {
                    Intent battery = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (!wired(battery)) { update(null); return; }
                    // Evaluate only once for this entry or plug-in, even if we decide not to request.
                    // Crossing the configured threshold later is not a new trigger.
                    if (!session.claim()) return;
                    int minPercent = ConfigProvider.thresholdFor(app, activePackage);
                    if (minPercent == ChargePolicy.DENIED) {
                        DiagnosticLog.info(app, "Configuration no longer permits " + activePackage + "; no request sent");
                        leave();
                        return;
                    }
                    PowerManager pm = app.getSystemService(PowerManager.class);
                    KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
                    if (Build.VERSION.SDK_INT < 29 || pm == null || !pm.isInteractive()
                            || keyguard == null || keyguard.isKeyguardLocked()) return;
                    if (!ChargePolicy.eligible(battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                            battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                            battery.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)
                                    && battery.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) == BatteryManager.BATTERY_HEALTH_GOOD,
                            minPercent)) {
                        DiagnosticLog.info(app, "Battery eligibility not met for " + activePackage + " (minimum " + minPercent + "%)");
                        return;
                    }
                    Object stock = current.invoke(owner);
                    if (stock == null || Boolean.TRUE.equals(open.invoke(stock))) return;
                    // The same manager/controller can serve successive foreground apps.
                    if (!ChargePolicy.sameForeground(activePackage, (String) foreground.invoke(owner))) {
                        DiagnosticLog.info(app, "Stock foreground app changed; no request sent");
                        leave();
                        return;
                    }
                    invokeStock(stock, true);
                    boolean opened = Boolean.TRUE.equals(open.invoke(stock));
                    if (opened) {
                        session.enabledByModule();
                        ownedController = stock;
                    }
                    DiagnosticLog.info(app, "Sent stock sidebar request for " + activePackage
                            + (opened ? "; stock reports open" : "; waiting for stock confirmation"));
                } catch (Exception | LinkageError e) { DiagnosticLog.warn(app, "Stock request skipped", e); }
            }
        }
        Watch watch = new Watch();
        module.hook(request).intercept(chain -> {
            if (Looper.myLooper() == main.getLooper() && !watch.moduleAction
                    && watch.ownedController == chain.getThisObject()) {
                watch.ownedController = null;
                watch.session.relinquishCharge();
            }
            return chain.proceed();
        });
        module.hook(lifecycle).intercept(chain -> {
            boolean entering = Boolean.TRUE.equals(chain.getArg(0));
            Object owner = chain.getThisObject();
            boolean onMain = Looper.myLooper() == main.getLooper();
            if (!entering) {
                if (onMain) watch.exit(owner);
                else {
                    Object active = watch.generation;
                    if (active != null) main.post(() -> {
                        if (watch.generation == active) watch.exit(owner);
                    });
                }
            }
            Object result = chain.proceed();
            // Stock game UI lifecycle runs on main. Unknown threading is ignored for enable.
            if (entering && onMain) watch.enter(owner);
            return result;
        });
        DiagnosticLog.info("Stock game lifecycle hook installed (controller=" + controller.getName() + ")");
    }

    private static Method method(Class<?> owner, String name, Class<?> result, Class<?>... args)
            throws ReflectiveOperationException {
        Method m = owner.getDeclaredMethod(name, args);
        if (m.getReturnType() != result || Modifier.isStatic(m.getModifiers())) throw new NoSuchMethodException(name);
        m.setAccessible(true);
        return m;
    }

    private static Field chargeContext(Class<?> manager) throws NoSuchFieldException {
        Field preferred = null;
        try { preferred = manager.getDeclaredField("U"); } catch (NoSuchFieldException ignored) { }
        if (preferred != null && !Modifier.isStatic(preferred.getModifiers())
                && Context.class.isAssignableFrom(preferred.getType())) {
            preferred.setAccessible(true);
            return preferred;
        }
        Field found = null;
        for (Field field : manager.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !Context.class.isAssignableFrom(field.getType())) continue;
            if (found != null) throw new NoSuchFieldException("Ambiguous GameCube charge context");
            found = field;
        }
        if (found == null) throw new NoSuchFieldException("Unsupported GameCube charge context");
        found.setAccessible(true);
        DiagnosticLog.info("Trying untested GameCube context field " + found.getName());
        return found;
    }
    private static boolean wired(Intent intent) {
        int plug = intent == null ? 0 : intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        return plug == BatteryManager.BATTERY_PLUGGED_AC || plug == BatteryManager.BATTERY_PLUGGED_USB;
    }
    private GameDirectCharge() { }
}
