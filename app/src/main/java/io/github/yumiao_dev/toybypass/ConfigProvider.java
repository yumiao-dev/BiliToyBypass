package io.github.yumiao_dev.toybypass;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

public class ConfigProvider extends ContentProvider {

    public static final String AUTHORITY = "io.github.yumiao_dev.toybypass.config";
    public static final String PREFS = "toy_cfg";

    @Override
    public boolean onCreate() {
        return true;
    }

    private static String confText(SharedPreferences sp) {
        return "auto_reward=" + (sp.getBoolean("ad_auto_reward", true) ? "1" : "0") + "\n"
                + "auto_close=" + (sp.getBoolean("ad_auto_close", true) ? "1" : "0") + "\n"
                + "splash_skip=" + (sp.getBoolean("ad_splash_skip", true) ? "1" : "0") + "\n"
                + "log_file=" + (sp.getBoolean("ad_log_file", false) ? "1" : "0") + "\n"
                + "delay_ms=2000\n";
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        try {
            Context ctx = getContext();
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            out.putBoolean("ok", true);
            if ("ping".equals(method)) {
                sp.edit().putLong("last_ping", System.currentTimeMillis()).apply();
                return out;
            }
            if ("conf".equals(method)) {
                out.putString("conf", confText(sp));
                return out;
            }
            out.putBoolean("enabled", sp.getBoolean("enabled", true));
            out.putBoolean("follow", sp.getBoolean("follow", true));
            out.putBoolean("like", sp.getBoolean("like", true));
            out.putBoolean("coin", sp.getBoolean("coin", true));
            out.putBoolean("fav", sp.getBoolean("fav", true));
            out.putBoolean("charge", sp.getBoolean("charge", false));
            out.putBoolean("eruda", sp.getBoolean("eruda", false));
            out.putString("scripts_json", sp.getString("scripts_json", "[]"));
            out.putBoolean("ad_auto_reward", sp.getBoolean("ad_auto_reward", true));
            out.putBoolean("ad_auto_close", sp.getBoolean("ad_auto_close", true));
            out.putBoolean("ad_splash_skip", sp.getBoolean("ad_splash_skip", true));
            out.putBoolean("ad_log_file", sp.getBoolean("ad_log_file", false));
        } catch (Throwable t) {
            out.putBoolean("ok", false);
        }
        return out;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        try {
            SharedPreferences sp = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            MatrixCursor c = new MatrixCursor(new String[]{"conf"});
            c.addRow(new Object[]{confText(sp)});
            return c;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
