package io.github.yumiao_dev.toybypass;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 模块 App 内的设置页：与 B 站内嵌面板共用同一份 HTML 与同一份 SharedPreferences，
 * 保证两处入口看到的内容和状态完全一致。
 */
public class SettingsActivity extends Activity {

    private static final String PREFS = "toy_cfg";
    private static final int REQ_PICK_FILE = 0x5460;
    private static final int REQ_EXPORT_LOG = 0x5461;
    private static final String VERSION = "1.2.3";

    private WebView webView;
    private ValueCallback<Uri[]> fileCb;
    private String exportText;
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setTextZoom(100);
        webView.getSettings().setDefaultTextEncodingName("utf-8");
        webView.addJavascriptInterface(new Bridge(this), "ToyBridge");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                try {
                    fileCb = callback;
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                            "text/plain", "text/javascript", "application/javascript", "application/octet-stream"
                    });
                    startActivityForResult(i, REQ_PICK_FILE);
                    return true;
                } catch (Throwable t) {
                    fileCb = null;
                    return false;
                }
            }
        });
        setContentView(webView);
        webView.loadDataWithBaseURL("https://toybypass.local/", SettingsHtml.HTML, "text/html", "utf-8", null);
        loaded = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (loaded && webView != null) {
            webView.evaluateJavascript("loadState()", null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && fileCb != null) {
            ValueCallback<Uri[]> cb = fileCb;
            fileCb = null;
            Uri[] res = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    res = new Uri[n];
                    for (int i = 0; i < n; i++) res[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    res = new Uri[]{data.getData()};
                }
            }
            cb.onReceiveValue(res);
            return;
        }
        if (requestCode == REQ_EXPORT_LOG) {
            String text = exportText;
            exportText = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && text != null) {
                try {
                    OutputStream os = getContentResolver().openOutputStream(data.getData());
                    if (os != null) {
                        os.write(text.getBytes(StandardCharsets.UTF_8));
                        os.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    void startExport(String text) {
        exportText = text == null ? "" : text;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE, "toybypass-log.txt");
        startActivityForResult(i, REQ_EXPORT_LOG);
    }

    static class Bridge {
        private final SettingsActivity activity;
        private final SharedPreferences sp;

        Bridge(SettingsActivity activity) {
            this.activity = activity;
            this.sp = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }

        @JavascriptInterface
        public String getState() {
            JSONObject o = new JSONObject();
            try {
                o.put("enabled", sp.getBoolean("enabled", true));
                o.put("follow", sp.getBoolean("follow", true));
                o.put("like", sp.getBoolean("like", true));
                o.put("coin", sp.getBoolean("coin", true));
                o.put("fav", sp.getBoolean("fav", true));
                o.put("charge", sp.getBoolean("charge", false));
                o.put("eruda", sp.getBoolean("eruda", false));
                o.put("ad_auto_reward", sp.getBoolean("ad_auto_reward", true));
                o.put("ad_auto_close", sp.getBoolean("ad_auto_close", true));
                o.put("ad_splash_skip", sp.getBoolean("ad_splash_skip", true));
                o.put("ad_log_file", sp.getBoolean("ad_log_file", false));
                o.put("diag_log_enabled", sp.getBoolean("diag_log_enabled", true));
                o.put("scripts_json", sp.getString("scripts_json", "[]"));
                o.put("active", System.currentTimeMillis() - sp.getLong("last_ping", 0L) < 300_000L);
                o.put("version", VERSION);
            } catch (Throwable ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public String getLog() {
            return sp.getString("diag_log", "");
        }

        @JavascriptInterface
        public void setBool(String key, boolean value) {
            if (key == null) return;
            sp.edit().putBoolean(key, value).apply();
        }

        @JavascriptInterface
        public void setScripts(String json) {
            sp.edit().putString("scripts_json", json == null ? "[]" : json).apply();
        }

        @JavascriptInterface
        public void clearLog() {
            sp.edit().remove("diag_log").apply();
        }

        @JavascriptInterface
        public void copy(String text) {
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("toybypass", text == null ? "" : text));
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public String getClipboard() {
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
                    return cs == null ? "" : cs.toString();
                }
            } catch (Throwable ignored) {
            }
            return "";
        }

        @JavascriptInterface
        public void exportLog(final String text) {
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    activity.startExport(text);
                }
            });
        }

        @JavascriptInterface
        public void close() {
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    activity.finish();
                }
            });
        }
    }
}
