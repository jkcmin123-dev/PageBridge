package com.pagebridge.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class LogStore {
    private static final String PREFS = "pagebridge_diagnostics";
    private static final String LOG = "log";
    private static final String LAST_KEY = "last_key";
    private static final int MAX_CHARS = 9000;

    private LogStore() {}

    static synchronized void add(Context context, String message) {
        String stamp = new SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(new Date());
        SharedPreferences p = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String old = p.getString(LOG, "");
        String line = stamp + "  " + message + "\n";
        String next = old + line;
        if (next.length() > MAX_CHARS) next = next.substring(next.length() - MAX_CHARS);
        p.edit().putString(LOG, next).apply();
    }

    static synchronized void setLastKey(Context context, String event) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(LAST_KEY, event).apply();
    }

    static String getLog(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(LOG, "暂无日志。启用按键捕获后，按一下 YYYKQ 遥控器即可测试。\n");
    }

    static String getLastKey(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(LAST_KEY, "尚未捕获到按键事件");
    }

    static void clear(Context context) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(LOG).remove(LAST_KEY).apply();
    }
}
