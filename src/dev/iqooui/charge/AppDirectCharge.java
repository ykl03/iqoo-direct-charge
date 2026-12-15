package dev.iqooui.charge;

import android.app.ActivityManager;
import android.app.Application;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.database.ContentObserver;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Independent app sessions; only the reviewed stock global controller changes power mode. */
final class AppDirectCharge {
    private static final String TAG = "IqoouiDirectCharge";
    private static final String HOST = ChargeSettings.HOST_PACKAGE;
    private static final long POLL_MS = 650;

    static boolean target(String pkg, String process) {
        return HOST.equals(pkg) && (HOST + ":daemon").equals(process);
    }

    static void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> appType = Class.forName("com.vivo.gamecube.GameCubeApplication", false, loader);
        Class<?> manager = Class.forName("com.vivo.gameassistant.r", false, loader);
        Class<?> stock = Class.forName("df.c", false, loader);
        Class<?> callback = Class.forName("ai.e", false, loader);
        method(manager, "c0", stock, false);
        Method appCreate = method(appType, "onCreate", void.class, false);
        Method request = method(stock, "p0", void.class, false, boolean.class, callback);
        Method open = method(stock, "isOpen", boolean.class, false);
        Constructor<?> construct = stock.getConstructor(Context.class);
        Class<?> features = Class.forName("com.vivo.common.a", false, loader);
        Method featureState = method(features, "q", features, true);
        Method supportsGlobal = method(features, "h1", boolean.class, false);
        Class<?> dialogFactory = Class.forName("com.vivo.gameassistant.utils.l", false, loader);
        Class<?> dialogBuilder = Class.forName("com.originui.widget.dialog.u", false, loader);
        Class<?> dialogType = Class.forName("com.originui.widget.dialog.VDialog", false, loader);
        if (!Dialog.class.isAssignableFrom(dialogType)) throw new NoSuchMethodException("Stock dialog type");
        Method show = method(dialogFactory, "o", dialogType, true, dialogBuilder, int.class);
        Class<?> confirmType = Class.forName("df.c$d", false, loader);
        Method confirm = method(confirmType, "onClick", void.class, false, DialogInterface.class, int.class);
        Field confirmOwner = field(confirmType, "a", stock);
        Field globalController = field(stock, "h", boolean.class);
        Class<?> taskInfo = Class.forName("android.app.TaskInfo", false, loader);
        Field focused = field(taskInfo, "isFocused", boolean.class);
        Field user = field(taskInfo, "userId", int.class);
        Field display = field(taskInfo, "displayId", int.class);
        // The public SDK exposes getRunningTasks/topActivity, but not focus/display/user fields.
        final int hostUser = (Integer) method(android.os.UserHandle.class, "getIdentifier", int.class, false)
                .invoke(Process.myUserHandle());
        Handler main = new Handler(Looper.getMainLooper());

        final class Watch extends BroadcastReceiver {
            Context app;
            ActivityManager tasks;
            PowerManager power;
            KeyguardManager keyguard;
            boolean enabled, wired, constructed, showing;
            String active;
            Object controller;
            Dialog dialog;
            final GamePowerSession session = new GamePowerSession();
            final Runnable tick = this::poll;

            void start(Application application) {
                if (app != null || !HOST.equals(application.getPackageName())
                        || (application.getApplicationInfo().flags & ApplicationInfo.FLAG_SYSTEM) == 0) return;
                try {
                    String version = application.getPackageManager().getPackageInfo(HOST, 0).versionName;
                    if (!"15.0.08.01_de".equals(version) && !"15.0.08.02_de".equals(version)) {
                        Log.i(TAG, "Custom apps unavailable for GameCube " + version);
                        return;
                    }
                    if (!Boolean.TRUE.equals(supportsGlobal.invoke(featureState.invoke(null)))) {
                        Log.i(TAG, "Custom apps require stock global direct charge");
                        return;
                    }
                    app = application;
                    tasks = app.getSystemService(ActivityManager.class);
                    power = app.getSystemService(PowerManager.class);
                    keyguard = app.getSystemService(KeyguardManager.class);
                    IntentFilter filter = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
                    filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
                    filter.addAction(Intent.ACTION_SCREEN_ON);
                    filter.addAction(Intent.ACTION_SCREEN_OFF);
                    filter.addAction(Intent.ACTION_USER_PRESENT);
                    app.registerReceiver(this, filter, Context.RECEIVER_NOT_EXPORTED);
                    app.getContentResolver().registerContentObserver(ConfigProvider.APP_MODE, false, new ContentObserver(main) {
                        @Override public void onChange(boolean selfChange) { refresh(); }
                    });
                    Log.i(TAG, "Independent app watcher ready in GameCube daemon");
                    refresh();
                } catch (Exception | LinkageError e) {
                    enabled = false;
                    finish();
                    Log.w(TAG, "Independent app watcher unavailable", e);
                }
            }

            void refresh() {
                try {
                    enabled = ConfigProvider.appModeEnabled(app);
                    wired = isWired(battery());
                    if (active != null && (!enabled || ConfigProvider.appThresholdFor(app, active) == ChargePolicy.DENIED)) finish();
                    poll();
                } catch (RuntimeException | LinkageError e) {
                    enabled = false;
                    main.removeCallbacks(tick);
                    finish();
                    Log.w(TAG, "Unable to refresh selected app configuration", e);
                }
            }

            @Override public void onReceive(Context context, Intent event) {
                if (event == null || event.getAction() == null) return;
                switch (event.getAction()) {
                    case Intent.ACTION_SCREEN_OFF: finish(); main.removeCallbacks(tick); break;
                    case Intent.ACTION_POWER_DISCONNECTED:
                        wired = false; finish(); main.removeCallbacks(tick); break;
                    default: refresh();
                }
            }

            Intent battery() {
                return app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            }

            String foreground() throws ReflectiveOperationException {
                if (tasks == null || power == null || !power.isInteractive()
                        || keyguard == null || keyguard.isKeyguardLocked()) return null;
                List<ActivityManager.RunningTaskInfo> running = tasks.getRunningTasks(1);
                if (running == null || running.size() != 1) return null;
                ActivityManager.RunningTaskInfo top = running.get(0);
                if (top == null || top.topActivity == null || !ChargePolicy.onMainDisplay(focused.getBoolean(top),
                        top.isRunning, display.getInt(top), user.getInt(top), hostUser)) return null;
                String pkg = top.topActivity.getPackageName();
                return ChargePolicy.validPackage(pkg) ? pkg : null;
            }

            void poll() {
                main.removeCallbacks(tick);
                if (!enabled || !wired || power == null || !power.isInteractive()) { finish(); return; }
                try {
                    String pkg = foreground();
                    if (pkg == null || !pkg.equals(active)) {
                        finish();
                        active = pkg;
                        if (pkg != null) { session.enter(); session.power(true); }
                    }
                    if (session.claim()) requestIfEligible();
                    if (controller != null && Boolean.FALSE.equals(open.invoke(controller))) session.relinquishCharge();
                } catch (Exception | LinkageError e) {
                    finish();
                    enabled = false;
                    Log.w(TAG, "Custom app observation stopped", e);
                }
                if (enabled) main.postDelayed(tick, POLL_MS);
            }

            boolean stillEligible() throws ReflectiveOperationException {
                if (!enabled || !wired || !ChargePolicy.sameForeground(active, foreground())) return false;
                int min = ConfigProvider.appThresholdFor(app, active);
                Intent state = battery();
                return isWired(state) && ChargePolicy.eligible(state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                        state.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                        state.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)
                                && state.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) == BatteryManager.BATTERY_HEALTH_GOOD, min);
            }

            void requestIfEligible() throws ReflectiveOperationException {
                if (!stillEligible()) return;
                if (!constructed) {
                    constructed = true; // A stock controller registers process-lifetime listeners.
                    Object instance = construct.newInstance(app);
                    if (!globalController.getBoolean(instance)) throw new IllegalStateException("Not a global controller");
                    controller = instance;
                }
                if (controller == null || !Boolean.FALSE.equals(open.invoke(controller)) || !stillEligible()) return;
                showing = true;
                try { request.invoke(controller, true, null); }
                finally { showing = false; }
                if (dialog == null && Boolean.TRUE.equals(open.invoke(controller))) session.enabledByModule();
                Log.i(TAG, "Sent stock global on request for selected app");
            }

            void finish() {
                active = null;
                Dialog pending = dialog;
                dialog = null;
                if (pending != null) try {
                    if (pending.isShowing()) pending.dismiss();
                } catch (RuntimeException e) { Log.w(TAG, "Unable to dismiss stale stock dialog", e); }
                boolean owned = session.takeOwnedCharge();
                session.leave();
                if (owned && controller != null) try {
                    if (Boolean.TRUE.equals(open.invoke(controller))) {
                        request.invoke(controller, false, null);
                        Log.i(TAG, "Sent stock global off request on selected app exit or power loss");
                    }
                } catch (Exception | LinkageError e) { Log.w(TAG, "Stock app off request failed", e); }
            }
        }
        Watch watch = new Watch();
        module.hook(show).intercept(chain -> {
            Object result = chain.proceed();
            if (Looper.myLooper() == main.getLooper() && watch.showing && result instanceof Dialog) {
                watch.dialog = (Dialog) result;
            }
            return result;
        });
        module.hook(confirm).intercept(chain -> {
            if (watch.controller == null || confirmOwner.get(chain.getThisObject()) != watch.controller) return chain.proceed();
            Dialog expected = watch.dialog;
            // A stock confirmation is authoritative only for the original still-eligible session.
            if (expected == null || chain.getArg(0) != expected || Looper.myLooper() != main.getLooper()) return null;
            try {
                if (!watch.stillEligible() || !Boolean.FALSE.equals(open.invoke(watch.controller))) {
                    expected.dismiss();
                    return null;
                }
            } catch (Exception | LinkageError e) {
                expected.dismiss();
                Log.w(TAG, "Selected app confirmation no longer eligible", e);
                return null;
            } finally { watch.dialog = null; }
            Object result = chain.proceed();
            try {
                if (Boolean.TRUE.equals(open.invoke(watch.controller))) watch.session.enabledByModule();
            } catch (Exception | LinkageError e) { Log.w(TAG, "Unable to attribute confirmed stock request", e); }
            return result;
        });
        module.hook(appCreate).intercept(chain -> {
            Object result = chain.proceed();
            if (Looper.myLooper() == main.getLooper()) watch.start((Application) chain.getThisObject());
            return result;
        });
    }

    private static boolean isWired(Intent battery) {
        int plug = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        return plug == BatteryManager.BATTERY_PLUGGED_AC || plug == BatteryManager.BATTERY_PLUGGED_USB;
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        if (field.getType() != type || Modifier.isStatic(field.getModifiers())) throw new NoSuchFieldException(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?> type, boolean isStatic, Class<?>... args)
            throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod(name, args);
        if (method.getReturnType() != type || Modifier.isStatic(method.getModifiers()) != isStatic) throw new NoSuchMethodException(name);
        method.setAccessible(true);
        return method;
    }

    private AppDirectCharge() { }
}
