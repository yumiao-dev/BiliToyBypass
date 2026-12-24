package io.github.yumiao_dev.toybypass;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Exposes the module settings to the hooked Bilibili process.
 * The Bilibili app is a different UID, so it cannot read our SharedPreferences
 * directly; it calls this provider instead.
 */
public class ConfigProvider extends ContentProvider {

    public static final String AUTHORITY = "io.github.yumiao_dev.toybypass.config";
    public static final String PREFS = "toy_cfg";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        try {
            Context ctx = getContext();
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            out.putBoolean("ok", true);
            out.putBoolean("enabled", sp.getBoolean("enabled", true));
            out.putBoolean("follow", sp.getBoolean("follow", true));
            out.putBoolean("like", sp.getBoolean("like", true));
            out.putBoolean("coin", sp.getBoolean("coin", true));
            out.putBoolean("fav", sp.getBoolean("fav", true));
            out.putBoolean("charge", sp.getBoolean("charge", false));
        } catch (Throwable t) {
            out.putBoolean("ok", false);
        }
        return out;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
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
