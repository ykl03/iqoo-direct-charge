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
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** Exposes one read-only decision and accepts private diagnostic log entries. */
public final class ConfigProvider extends ContentProvider {
    private static final String AUTH = "io.github.ykl03.iqoo_direct_charge.config";
    private static final String COLUMN = "min_percent";
    private static final Uri DECISION = Uri.parse("content://" + AUTH + "/decision");
    private static final Uri APP_DECISION = Uri.parse("content://" + AUTH + "/app-decision");
    static final Uri APP_MODE = Uri.parse("content://" + AUTH + "/app-mode");
    static final Uri LOG_URI = Uri.parse("content://" + AUTH + "/logs");
    private static final String LOG_FILE = "diagnostic.log";
    private static final String LOG_COLUMN = "log";
    private static final int MAX_LOG_BYTES = 64 * 1024;
    private static final Object LOG_LOCK = new Object();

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

    static String readLog(Context context) {
        File file = new File(context.getFilesDir(), LOG_FILE);
        synchronized (LOG_LOCK) {
            try {
                return file.isFile() ? new String(readBytes(file), StandardCharsets.UTF_8) : "";
            } catch (IOException e) {
                Log.w("IqoouiDirectCharge", "Unable to read diagnostic log", e);
                return "";
            }
        }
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
    @Override public Uri insert(Uri uri, ContentValues values) {
        Context context = getContext();
        if (context == null || !allowedCaller(context)) throw new SecurityException("Diagnostic log is private");
        if (!LOG_URI.equals(uri) || values == null) throw new UnsupportedOperationException("Read only");
        String message = values.getAsString("message");
        if (message == null) return null;
        appendLog(context, values.getAsString("level"), values.getAsString("source"), message);
        return LOG_URI;
    }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException("Read only"); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException("Read only"); }

    private static void appendLog(Context context, String level, String source, String message) {
        String cleanLevel = level == null || level.isEmpty() ? "I" : level;
        if (cleanLevel.length() > 4) cleanLevel = cleanLevel.substring(0, 4);
        String cleanSource = (source == null ? "" : source).replace('\r', ' ').replace('\n', ' ');
        if (cleanSource.length() > 80) cleanSource = cleanSource.substring(0, 80);
        String cleanMessage = message.replace('\r', ' ').replace('\n', ' ');
        if (cleanMessage.length() > 1800) cleanMessage = cleanMessage.substring(0, 1800) + "…";
        synchronized (LOG_LOCK) {
            File file = new File(context.getFilesDir(), LOG_FILE);
            String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                    + " [" + cleanLevel + "] " + cleanSource + ": " + cleanMessage + "\n";
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                return;
            }
            try { trimLog(file); } catch (IOException ignored) { }
        }
    }

    private static void trimLog(File file) throws IOException {
        if (file.length() <= MAX_LOG_BYTES) return;
        byte[] all = readBytes(file);
        int start = all.length - MAX_LOG_BYTES;
        while (start < all.length && (all[start] & 0xC0) == 0x80) start++;
        while (start < all.length && all[start] != '\n') start++;
        if (start < all.length) start++;
        if (start >= all.length) return;
        byte[] tail = Arrays.copyOfRange(all, start, all.length);
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(tail);
        }
    }

    private static byte[] readBytes(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }
}
