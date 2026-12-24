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
    public static final String VERSION = "1.3.2";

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
            if (method == null) method = "";
            if ("ping".equals(method)) {
                sp.edit().putLong("last_ping", System.currentTimeMillis()).apply();
                return out;
            }
            if ("conf".equals(method)) {
                out.putString("conf", confText(sp));
                return out;
            }
            if ("log".equals(method)) {
                if (!sp.getBoolean("diag_log_enabled", true)) return out;
                String line = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + " " + arg;
                String old = sp.getString("diag_log", "");
                String all = (old == null ? "" : old) + line + "\n";
                String[] parts = all.split("\n");
                if (parts.length > 60) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = parts.length - 60; i < parts.length; i++) sb.append(parts[i]).append("\n");
                    all = sb.toString();
                }
                sp.edit().putString("diag_log", all).commit();
                return out;
            }
            if ("clearLog".equals(method)) {
                sp.edit().remove("diag_log").commit();
                return out;
            }
            if ("setBool".equals(method)) {
                if (arg != null && extras != null) {
                    long ts = extras.getLong("updated_at", 0L);
                    if (ts <= 0L) ts = System.currentTimeMillis();
                    sp.edit().putBoolean(arg, extras.getBoolean("value", false))
                            .putLong("updated_at", ts).commit();
                    out.putLong("updated_at", ts);
                }
                return out;
            }
            if ("setString".equals(method)) {
                if (arg != null && extras != null) {
                    long ts = extras.getLong("updated_at", 0L);
                    if (ts <= 0L) ts = System.currentTimeMillis();
                    sp.edit().putString(arg, extras.getString("value", ""))
                            .putLong("updated_at", ts).commit();
                    out.putLong("updated_at", ts);
                }
                return out;
            }
            if ("replaceAll".equals(method)) {
                if (extras != null) {
                    long ts = extras.getLong("updated_at", 0L);
                    if (ts <= 0L) ts = System.currentTimeMillis();
                    SharedPreferences.Editor e = sp.edit();
                    e.putBoolean("enabled", extras.getBoolean("enabled", sp.getBoolean("enabled", true)));
                    e.putBoolean("follow", extras.getBoolean("follow", sp.getBoolean("follow", true)));
                    e.putBoolean("like", extras.getBoolean("like", sp.getBoolean("like", true)));
                    e.putBoolean("coin", extras.getBoolean("coin", sp.getBoolean("coin", true)));
                    e.putBoolean("fav", extras.getBoolean("fav", sp.getBoolean("fav", true)));
                    e.putBoolean("charge", extras.getBoolean("charge", sp.getBoolean("charge", false)));
                    e.putBoolean("eruda", extras.getBoolean("eruda", sp.getBoolean("eruda", false)));
                    e.putBoolean("ad_auto_reward", extras.getBoolean("ad_auto_reward", sp.getBoolean("ad_auto_reward", true)));
                    e.putBoolean("ad_auto_close", extras.getBoolean("ad_auto_close", sp.getBoolean("ad_auto_close", true)));
                    e.putBoolean("ad_splash_skip", extras.getBoolean("ad_splash_skip", sp.getBoolean("ad_splash_skip", true)));
                    e.putBoolean("ad_log_file", extras.getBoolean("ad_log_file", sp.getBoolean("ad_log_file", false)));
                    e.putBoolean("diag_log_enabled", extras.getBoolean("diag_log_enabled", sp.getBoolean("diag_log_enabled", true)));
                    e.putString("scripts_json", extras.getString("scripts_json", sp.getString("scripts_json", "[]")));
                    e.putLong("updated_at", ts);
                    e.commit();
                    out.putLong("updated_at", ts);
                }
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
            out.putBoolean("diag_log_enabled", sp.getBoolean("diag_log_enabled", true));
            out.putString("diag_log", sp.getString("diag_log", ""));
            out.putBoolean("active", System.currentTimeMillis() - sp.getLong("last_ping", 0L) < 300_000L);
            out.putString("version", VERSION);
            out.putBoolean("has_data", sp.contains("updated_at") || sp.contains("scripts_json"));
            out.putLong("updated_at", sp.getLong("updated_at", 0L));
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
