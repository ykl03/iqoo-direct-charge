package dev.iqooui.charge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.util.Log;

/** Exposes one read-only decision, not the preferences or the list of selected apps. */
public final class ConfigProvider extends ContentProvider {
    private static final String AUTH = "io.github.ykl03.iqoo_direct_charge.config";
    private static final String COLUMN = "min_percent";
    private static final Uri DECISION = Uri.parse("content://" + AUTH + "/decision");
    private static final Uri APP_DECISION = Uri.parse("content://" + AUTH + "/app-decision");
    static final Uri APP_MODE = Uri.parse("content://" + AUTH + "/app-mode");

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        Context context = getContext();
        if (context == null || !allowedCaller(context)) throw new SecurityException("GameCube configuration is private");
        boolean mode = APP_MODE.equals(uri);
        boolean appTrigger = APP_DECISION.equals(uri);
        if ((!mode && !appTrigger && !DECISION.equals(uri)) || projection != null || selection != null || order != null
                || (mode ? args != null : args == null || args.length != 1 || !ChargePolicy.validPackage(args[0]))) {
            throw new IllegalArgumentException("Expected one application package");
        }
        ChargeSettings config = ChargeSettings.read(context);
        int decision = mode ? (config.enabled && config.customApps && !config.apps.isEmpty()
                ? config.percent : ChargePolicy.DENIED)
                : ChargePolicy.thresholdFor(config.enabled, config.customApps, appTrigger, config.apps, args[0], config.percent);
        MatrixCursor cursor = new MatrixCursor(new String[]{COLUMN}, 1);
        cursor.addRow(new Object[]{decision});
        return cursor;
    }

    private boolean allowedCaller(Context context) {
        int uid = Binder.getCallingUid();
        if (uid == context.getApplicationInfo().uid) return true;
        if (!ChargeSettings.HOST_PACKAGE.equals(getCallingPackage())) return false;
        long token = Binder.clearCallingIdentity();
        try {
            ApplicationInfo host = context.getPackageManager().getApplicationInfo(ChargeSettings.HOST_PACKAGE, 0);
            return host.uid == uid && (host.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return false;
        } finally { Binder.restoreCallingIdentity(token); }
    }

    static int thresholdFor(Context context, String appPackage) {
        if (!ChargePolicy.validPackage(appPackage)) return ChargePolicy.DENIED;
        return readDecision(context, DECISION, new String[]{appPackage});
    }

    static int appThresholdFor(Context context, String appPackage) {
        if (!ChargePolicy.validPackage(appPackage)) return ChargePolicy.DENIED;
        return readDecision(context, APP_DECISION, new String[]{appPackage});
    }

    static boolean appModeEnabled(Context context) {
        return readDecision(context, APP_MODE, null) != ChargePolicy.DENIED;
    }

    private static int readDecision(Context context, Uri uri, String[] args) {
        try (Cursor cursor = context.getContentResolver().query(uri, null, null, args, null)) {
            if (cursor == null || !cursor.moveToFirst()) {
                Log.i("IqoouiDirectCharge", "Config provider returned no decision");
                return ChargePolicy.DENIED;
            }
            int min = cursor.getInt(cursor.getColumnIndexOrThrow(COLUMN));
            return ChargePolicy.validThreshold(min) ? min : ChargePolicy.DENIED;
        } catch (RuntimeException e) {
            Log.w("IqoouiDirectCharge", "Config unavailable; no request sent", e);
            return ChargePolicy.DENIED;
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException("Read only"); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException("Read only"); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException("Read only"); }
}
