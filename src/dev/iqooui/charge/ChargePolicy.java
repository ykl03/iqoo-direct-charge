package dev.iqooui.charge;

import java.util.Set;
import java.util.regex.Pattern;

/** Local policy only. Stock GameCube still decides whether charging mode can change. */
final class ChargePolicy {
    static final int MIN_PERCENT = 20;
    static final int MAX_PERCENT = 100;
    static final int DEFAULT_PERCENT = MIN_PERCENT;
    static final int DENIED = -1;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+");

    static boolean validPackage(String pkg) {
        return pkg != null && pkg.length() <= 255 && PACKAGE.matcher(pkg).matches();
    }

    static boolean validThreshold(int percent) {
        return percent >= MIN_PERCENT && percent <= MAX_PERCENT;
    }

    static boolean sameForeground(String expected, String current) {
        return validPackage(expected) && expected.equals(current);
    }

    // Never run both stock and independent foreground triggers for the same setting.
    static int thresholdFor(boolean enabled, boolean customApps, boolean appTrigger,
                            Set<String> selected, String pkg, int percent) {
        if (!enabled || !validPackage(pkg) || !validThreshold(percent)) return DENIED;
        if (customApps != appTrigger) return DENIED;
        return !customApps || (selected != null && selected.contains(pkg)) ? percent : DENIED;
    }

    static boolean onMainDisplay(boolean focused, boolean running, int displayId, int userId, int hostUserId) {
        return focused && running && displayId == 0 && userId == hostUserId;
    }

    static boolean eligible(int level, int scale, boolean healthy, int minPercent) {
        return healthy && validThreshold(minPercent) && scale > 0 && level >= 0 && level <= scale
                && level * 100L >= scale * (long) minPercent;
    }

    private ChargePolicy() { }
}
