package dev.iqooui.charge;

import android.app.Application;
import android.content.ContentValues;
import android.content.Context;
import android.util.Log;

/** Writes the existing logcat lines to the module log ring for in-app export. */
final class DiagnosticLog {
    static final String TAG = "IqoouiDirectCharge";
    private static final int MAX_MESSAGE = 1600;

    static void info(String message) { info(null, message); }

    static void info(Context context, String message) {
        Log.i(TAG, message);
        record(context, "I", message, null);
    }

    static void warn(String message, Throwable error) { warn(null, message, error); }

    static void warn(Context context, String message, Throwable error) {
        Log.w(TAG, message, error);
        record(context, "W", message, error);
    }

    private static void record(Context context, String level, String message, Throwable error) {
        if (context == null) context = currentApplication();
        if (context == null) return;
        try {
            String source;
            try { source = Application.getProcessName(); } catch (RuntimeException e) { source = ""; }
            String detail = message == null ? "" : message;
            if (error != null) {
                detail += " | " + Log.getStackTraceString(error).replace('\n', ' ');
            }
            if (detail.length() > MAX_MESSAGE) detail = detail.substring(0, MAX_MESSAGE) + "…";
            ContentValues values = new ContentValues();
            values.put("level", level);
            values.put("source", source == null ? "" : source);
            values.put("message", detail);
            context.getContentResolver().insert(ConfigProvider.LOG_URI, values);
        } catch (Throwable ignored) { }
    }

    private static Context currentApplication() {
        try {
            Class<?> type = Class.forName("android.app.ActivityThread");
            Object thread = type.getMethod("currentActivityThread").invoke(null);
            if (thread == null) return null;
            Object app = type.getMethod("getApplication").invoke(thread);
            return app instanceof Context ? (Context) app : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private DiagnosticLog() { }
}
