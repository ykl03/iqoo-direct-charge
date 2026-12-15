package dev.iqooui.charge;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class ChargeSettings {
    private static final String ENABLED = "enabled", PERCENT = "min_percent", APPS = "allowed_apps";
    private static final String CUSTOM = "custom_apps";
    final boolean enabled;
    final boolean customApps;
    final int percent;
    final Set<String> apps;

    private ChargeSettings(boolean enabled, boolean customApps, int percent, Set<String> apps) {
        this.enabled = enabled;
        this.customApps = customApps;
        this.percent = percent;
        this.apps = Collections.unmodifiableSet(new HashSet<>(apps));
    }

    static ChargeSettings read(Context context) {
        try {
            // One snapshot for switch, allowlist and threshold even if the UI is saving.
            java.util.Map<String, ?> values = prefs(context).getAll();
            Object rawPercent = values.get(PERCENT);
            int percent = rawPercent == null && !values.containsKey(PERCENT) ? ChargePolicy.DEFAULT_PERCENT
                    : rawPercent instanceof Integer ? (Integer) rawPercent : ChargePolicy.DENIED;
            if (!ChargePolicy.validThreshold(percent)) return defaults();
            Set<String> apps = new HashSet<>();
            Object installed = values.get(APPS);
            if (installed instanceof Set<?>) {
                for (Object item : (Set<?>) installed)
                    if (item instanceof String && ChargePolicy.validPackage((String) item)) apps.add((String) item);
            } else if (values.containsKey(APPS)) return defaults();
            if (values.containsKey(CUSTOM) && !(values.get(CUSTOM) instanceof Boolean)) return defaults();
            return new ChargeSettings(Boolean.TRUE.equals(values.get(ENABLED)),
                    Boolean.TRUE.equals(values.get(CUSTOM)), percent, apps);
        } catch (RuntimeException e) { return defaults(); }
    }

    static boolean setEnabled(Context context, boolean enabled) {
        return save(context, prefs(context).edit().putBoolean(ENABLED, enabled));
    }

    static boolean setPercent(Context context, int percent) {
        return ChargePolicy.validThreshold(percent) && save(context, prefs(context).edit().putInt(PERCENT, percent));
    }

    static boolean setApps(Context context, Set<String> apps) {
        return save(context, prefs(context).edit().putBoolean(CUSTOM, true).putStringSet(APPS, new HashSet<>(apps)));
    }

    static boolean useStockGames(Context context) {
        return save(context, prefs(context).edit().putBoolean(CUSTOM, false));
    }

    private static boolean save(Context context, SharedPreferences.Editor edit) {
        if (!edit.commit()) return false;
        context.getContentResolver().notifyChange(ConfigProvider.APP_MODE, null, 0);
        return true;
    }

    private static ChargeSettings defaults() {
        return new ChargeSettings(false, false, ChargePolicy.DEFAULT_PERCENT, Collections.emptySet());
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("charge", Context.MODE_PRIVATE);
    }

    static final String HOST_PACKAGE = "com.vivo.gamecube";
}
