package io.github.yumiao_dev.toybypass;

import android.app.Activity;
import android.app.AndroidAppHelper;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class ToyHook implements IXposedHookLoadPackage {

    private static final String AUTHORITY = "io.github.yumiao_dev.toybypass.config";
    private static final String MODULE_PKG = "io.github.yumiao_dev.toybypass";
    private static final String TAG = "[ToyBypass] ";

    private static final long[] INJECT_DELAYS = {0L, 150L, 400L, 900L, 1800L, 3500L, 6000L, 10000L, 15000L};

    private static final java.util.Set<Class<?>> HOOKED_CLIENTS =
            Collections.synchronizedSet(new java.util.HashSet<Class<?>>());

    private static final int REQ_PICK_FILE = 0x5450;
    private static final int REQ_EXPORT_LOG = 0x5451;
    private static ValueCallback<Uri[]> sFileCb;
    private static String sExportText;
    private static Dialog sSettingsDialog;
    private static volatile WebView sSettingsWebView;

    // B 站进程自己的本地配置：B 站内设置与注入只读这里，不再依赖模块 App / ConfigProvider 进程存活
    private static final String LOCAL_PREFS = "toybypass_local";
    private static final String ACTION_SYNC = "io.github.yumiao_dev.toybypass.action.SYNC";
    private static final String ACTION_CLEAR_LOG = "io.github.yumiao_dev.toybypass.action.CLEAR_LOG";
    private static final Object SYNC_LOCK = new Object();
    private static volatile boolean sReceiverRegistered = false;
    private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "toybypass-sync");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        if (pkg == null) return;
        boolean bili = "tv.danmaku.bili".equals(pkg);
        if (!bili) return;

        report("loaded pkg=" + pkg + " proc=" + lpparam.processName);
        hookApplicationStart(lpparam);
        ping();
        try {
            syncWithProvider();
        } catch (Throwable ignored) {
        }

        hookWebView(lpparam);
        hookSettingsEntry(lpparam);

        // 进程起来就校验一次版本（静默，不弹窗；弹窗在模块本体启动时）
        if (lpparam.processName == null || "tv.danmaku.bili".equals(lpparam.processName)) {
            try {
                UpdateChecker.checkSilentInBili();
            } catch (Throwable t) {
                report("update check launch failed: " + t);
            }
        }

        if ("tv.danmaku.bili".equals(pkg)) {
            try {
                new AdSkipHook().handleLoadPackage(lpparam);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "adskip hook failed: " + t);
            }
        }
    }

    // ---------------- 激活状态 / 诊断 ----------------

    private static void hookApplicationStart(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedHelpers.findAndHookMethod("android.app.Application", lpparam.classLoader,
                    "onCreate", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            ping();
                            try {
                                syncWithProvider();
                            } catch (Throwable ignored) {
                            }
                            report("app onCreate");
                            try {
                                registerSyncReceiver();
                            } catch (Throwable t) {
                                report("register sync receiver failed: " + t);
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook Application failed: " + t);
        }
    }

    private static void registerSyncReceiver() {
        if (sReceiverRegistered) return;
        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) return;
        try {
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    try {
                        String action = intent == null ? null : intent.getAction();
                        if (ACTION_CLEAR_LOG.equals(action)) {
                            SharedPreferences sp = biliPrefs();
                            if (sp != null) sp.edit().remove("diag_log").commit();
                            final WebView w = sSettingsWebView;
                            if (w != null) {
                                w.post(() -> {
                                    try {
                                        w.evaluateJavascript("if(typeof loadState==='function')loadState()", null);
                                    } catch (Throwable ignored) {
                                    }
                                });
                            }
                            return;
                        }
                        IO.execute(() -> {
                            syncWithProvider();
                            final WebView w = sSettingsWebView;
                            if (w != null) {
                                w.post(() -> {
                                    try {
                                        w.evaluateJavascript("if(typeof loadState==='function')loadState()", null);
                                    } catch (Throwable ignored) {
                                    }
                                });
                            }
                        });
                    } catch (Throwable ignored) {
                    }
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_SYNC);
            filter.addAction(ACTION_CLEAR_LOG);
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(receiver, filter);
            }
            sReceiverRegistered = true;
            report("sync receiver registered");
        } catch (Throwable t) {
            report("register sync receiver failed: " + t);
        }
    }

    static SharedPreferences biliPrefs() {
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx != null) return ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void ping() {
        try {
            SharedPreferences sp = biliPrefs();
            if (sp != null) sp.edit().putLong("last_ping", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {
        }
        try {
            final Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            IO.execute(() -> {
                try {
                    ctx.getContentResolver().call(Uri.parse("content://" + AUTHORITY), "ping", null, null);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    static void report(String msg) {
        XposedBridge.log(TAG + msg);
        try {
            SharedPreferences sp = biliPrefs();
            if (sp != null && sp.getBoolean("diag_log_enabled", true)) {
                String line = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + " " + msg;
                String old = sp.getString("diag_log", "");
                String all = (old == null ? "" : old) + line + "\n";
                String[] parts = all.split("\n");
                if (parts.length > 60) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = parts.length - 60; i < parts.length; i++) sb.append(parts[i]).append("\n");
                    all = sb.toString();
                }
                sp.edit().putString("diag_log", all).apply();
            }
        } catch (Throwable ignored) {
        }
        try {
            final Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            IO.execute(() -> {
                try {
                    ctx.getContentResolver().call(Uri.parse("content://" + AUTHORITY), "log", msg, null);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 设置页入口 ----------------

    private static void hookSettingsEntry(final XC_LoadPackage.LoadPackageParam lpparam) {
        hookPreferenceFragment(lpparam, "com.bilibili.app.preferences.BiliPreferencesActivity$BiliPreferencesFragment");
        hookPreferenceFragment(lpparam, "com.bilibili.app.preferences.fragment.WideBiliPreferencesFragment");
        try {
            Class<?> act = XposedHelpers.findClass("com.bilibili.app.preferences.BiliPreferencesActivity", lpparam.classLoader);
            XposedBridge.hookAllMethods(act, "onActivityResult", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        handleActivityResult((Integer) param.args[0], (Integer) param.args[1], (Intent) param.args[2]);
                    } catch (Throwable t) {
                        report("onActivityResult error: " + t);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
        // 兜底：所有 Activity 的文件选择 / 导出结果都能回调，避免设置页不在 BiliPreferencesActivity 时丢失结果
        try {
            XposedBridge.hookAllMethods(android.app.Activity.class, "onActivityResult", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args != null && param.args.length >= 3
                                && param.args[0] instanceof Integer && param.args[1] instanceof Integer) {
                            handleActivityResult((Integer) param.args[0], (Integer) param.args[1], (Intent) param.args[2]);
                        }
                    } catch (Throwable t) {
                        report("global onActivityResult error: " + t);
                    }
                }
            });
            XposedBridge.hookAllMethods(android.app.Activity.class, "dispatchActivityResult", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args != null && param.args.length >= 4
                                && param.args[0] instanceof String
                                && param.args[1] instanceof Integer && param.args[2] instanceof Integer) {
                            handleActivityResult((Integer) param.args[1], (Integer) param.args[2], (Intent) param.args[3]);
                        }
                    } catch (Throwable t) {
                        report("global dispatchActivityResult error: " + t);
                    }
                }
            });
            report("global activity result hooked");
        } catch (Throwable t) {
            report("hook activity result failed: " + t);
        }
        // 兜底：按基类生命周期过滤，避免某些版本覆写导致不触发
        try {
            final Class<?> base = XposedHelpers.findClass(
                    "androidx.preference.PreferenceFragmentCompat", lpparam.classLoader);
            XposedBridge.hookAllMethods(base, "onViewCreated", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        String cn = param.thisObject.getClass().getName();
                        if (!cn.contains("BiliPreferencesFragment")) return;
                        ping();
                        addSettingsEntry(param.thisObject);
                    } catch (Throwable t) {
                        report("fallback entry failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "base PreferenceFragmentCompat not found: " + t);
        }
    }

    private static void hookPreferenceFragment(XC_LoadPackage.LoadPackageParam lpparam, final String name) {
        try {
            final Class<?> frag = XposedHelpers.findClass(name, lpparam.classLoader);
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ping();
                        addSettingsEntry(param.thisObject);
                    } catch (Throwable t) {
                        report("add settings entry failed(" + name + "): " + t);
                    }
                }
            };
            XposedBridge.hookAllMethods(frag, "onCreatePreferences", hook);
            XposedBridge.hookAllMethods(frag, "onResume", hook);
            report("hooked " + name);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "settings fragment not found: " + name + " " + t);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> prefList(Object group) {
        for (String fn : new String[]{"mPreferences", "mPreferenceList"}) {
            try {
                Object v = XposedHelpers.getObjectField(group, fn);
                if (v instanceof List) return (List<Object>) v;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Object findPrefDeep(Object group, String key) {
        List<Object> list = prefList(group);
        if (list == null) return null;
        for (Object p : list) {
            try {
                Object k = XposedHelpers.callMethod(p, "getKey");
                if (key.equals(k)) return p;
            } catch (Throwable ignored) {
            }
            // 不依赖类名（B 站分组类名是 BLPreferenceCategory，不含 PreferenceGroup）
            // 只要能取到子列表，就说明它是 PreferenceGroup/PreferenceScreen，继续递归
            try {
                if (prefList(p) != null) {
                    Object found = findPrefDeep(p, key);
                    if (found != null) return found;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void addSettingsEntry(final Object fragment) {
        Object screen = XposedHelpers.callMethod(fragment, "getPreferenceScreen");
        if (screen == null) return;
        if (findPrefDeep(screen, "toybypass_settings_entry") != null) return;

        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) {
            try {
                ctx = (Context) XposedHelpers.callMethod(fragment, "getContext");
            } catch (Throwable ignored) {
            }
        }
        if (ctx == null) return;

        final ClassLoader cl = fragment.getClass().getClassLoader();
        try {
            Class<?> prefCls = XposedHelpers.findClass("androidx.preference.Preference", cl);
            final Object pref = XposedHelpers.newInstance(prefCls, ctx);
            XposedHelpers.callMethod(pref, "setKey", "toybypass_settings_entry");
            XposedHelpers.callMethod(pref, "setTitle", "模块设置");
            XposedHelpers.callMethod(pref, "setSummary", "BiliToyBypass · Toy 三连 / 脚本 / 跳广告");
            try {
                XposedHelpers.callMethod(pref, "setOrder", -10000);
            } catch (Throwable ignored) {
            }

            Class<?> listenerCls = null;
            for (Method m : prefCls.getMethods()) {
                if ("setOnPreferenceClickListener".equals(m.getName()) && m.getParameterTypes().length == 1) {
                    listenerCls = m.getParameterTypes()[0];
                    break;
                }
            }
            if (listenerCls == null) {
                report("listener interface not found");
                return;
            }
            Object listener = Proxy.newProxyInstance(listenerCls.getClassLoader(),
                    new Class<?>[]{listenerCls}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String mn = method.getName();
                            if ("equals".equals(mn)) return proxy == (args != null && args.length > 0 ? args[0] : null);
                            if ("hashCode".equals(mn)) return System.identityHashCode(proxy);
                            if ("toString".equals(mn)) return "ToyBypassClickListener";
                            if (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class) {
                                try {
                                    Activity act = null;
                                    try {
                                        act = (Activity) XposedHelpers.callMethod(fragment, "getActivity");
                                    } catch (Throwable ignored) {
                                    }
                                    if (act == null) {
                                        Context c = AndroidAppHelper.currentApplication();
                                        if (c instanceof Activity) act = (Activity) c;
                                    }
                                    if (act != null) showSettingsDialog(act);
                                    else report("open settings: activity null");
                                } catch (Throwable t) {
                                    report("open settings failed: " + t);
                                }
                                return true;
                            }
                            return null;
                        }
                    });
            XposedHelpers.callMethod(pref, "setOnPreferenceClickListener", listener);

            // 放进第一个分组（账号资料所在分组）的最前面；没有分组就放根列表最前
            Object target = screen;
            List<Object> rootList = prefList(screen);
            if (rootList != null) {
                for (Object child : rootList) {
                    if (child.getClass().getName().contains("PreferenceCategory")) {
                        target = child;
                        break;
                    }
                }
            }
            XposedHelpers.callMethod(target, "addPreference", pref);
            List<Object> list = prefList(target);
            if (list != null) {
                try {
                    list.remove(pref);
                    list.add(0, pref);
                } catch (Throwable t) {
                    report("reorder failed: " + t);
                }
            }
            try { XposedHelpers.callMethod(target, "notifyChanged"); } catch (Throwable ignored) {
            }
            try { XposedHelpers.callMethod(screen, "notifyChanged"); } catch (Throwable ignored) {
            }
            report("settings entry added target=" + target.getClass().getName());
        } catch (Throwable t) {
            report("addSettingsEntry error: " + t);
        }
    }

    // ---------------- 内嵌设置弹窗（WebView，不跳外部 App） ----------------

    private static void showSettingsDialog(final Activity activity) {
        try {
            if (sSettingsDialog != null && sSettingsDialog.isShowing()) {
                sSettingsDialog.dismiss();
            }
            try {
                syncWithProvider();
            } catch (Throwable ignored) {
            }
            final Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            final WebView wv = new WebView(activity);
            sSettingsWebView = wv;
            wv.setBackgroundColor(Color.WHITE);
            wv.getSettings().setJavaScriptEnabled(true);
            wv.getSettings().setDomStorageEnabled(true);
            wv.getSettings().setTextZoom(100);
            wv.getSettings().setDefaultTextEncodingName("utf-8");
            wv.addJavascriptInterface(new SettingsBridge(activity, wv, dialog), "ToyBridge");
            wv.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                                 FileChooserParams fileChooserParams) {
                    try {
                        sFileCb = filePathCallback;
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                                "text/plain", "text/javascript", "application/javascript", "application/octet-stream"
                        });
                        activity.startActivityForResult(i, REQ_PICK_FILE);
                        return true;
                    } catch (Throwable t) {
                        sFileCb = null;
                        return false;
                    }
                }
            });
            dialog.setContentView(wv);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                w.setBackgroundDrawable(new ColorDrawable(Color.WHITE));
            }
            try {
                wv.getViewTreeObserver().addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener() {
                    @Override
                    public void onWindowFocusChanged(boolean hasFocus) {
                        if (!hasFocus) return;
                        try {
                            wv.evaluateJavascript("if(typeof loadState==='function')loadState()", null);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
            dialog.setOnDismissListener(d -> {
                if (sSettingsWebView == wv) sSettingsWebView = null;
                if (sSettingsDialog == dialog) sSettingsDialog = null;
            });
            sSettingsDialog = dialog;
            dialog.show();
            wv.loadDataWithBaseURL("https://toybypass.local/", SettingsHtml.HTML, "text/html", "utf-8", null);
        } catch (Throwable t) {
            report("show settings dialog failed: " + t);
        }
    }

    private static void handleActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PICK_FILE && sFileCb != null) {
            ValueCallback<Uri[]> cb = sFileCb;
            sFileCb = null;
            Uri[] res = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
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
            final String text = sExportText;
            sExportText = null;
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null && text != null) {
                try {
                    Context ctx = AndroidAppHelper.currentApplication();
                    OutputStream os = ctx.getContentResolver().openOutputStream(data.getData());
                    if (os != null) {
                        os.write(text.getBytes(StandardCharsets.UTF_8));
                        os.close();
                        report("log exported");
                    }
                } catch (Throwable t) {
                    report("export log failed: " + t);
                }
            }
        }
    }

    public static class SettingsBridge {
        private final Activity activity;
        private final WebView webView;
        private final Dialog dialog;

        SettingsBridge(Activity activity, WebView webView, Dialog dialog) {
            this.activity = activity;
            this.webView = webView;
            this.dialog = dialog;
        }

        private SharedPreferences sp() {
            SharedPreferences s = biliPrefs();
            if (s == null) {
                try {
                    s = activity.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
                } catch (Throwable ignored) {
                }
            }
            return s;
        }

        private void syncBool(String key, boolean value, long ts) {
            try {
                Bundle b = new Bundle();
                b.putBoolean("value", value);
                b.putLong("updated_at", ts);
                activity.getContentResolver().call(
                        Uri.parse("content://" + AUTHORITY), "setBool", key, b);
            } catch (Throwable t) {
                report("sync setBool failed: " + key);
            }
        }

        private void syncString(String key, String value, long ts) {
            try {
                Bundle b = new Bundle();
                b.putString("value", value == null ? "" : value);
                b.putLong("updated_at", ts);
                activity.getContentResolver().call(
                        Uri.parse("content://" + AUTHORITY), "setString", key, b);
            } catch (Throwable t) {
                report("sync setString failed: " + key);
            }
        }

        private void notifyModuleUpdate() {
            try {
                Intent i = new Intent("io.github.yumiao_dev.toybypass.action.UPDATE");
                i.setPackage("io.github.yumiao_dev.toybypass");
                activity.sendBroadcast(i);
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public String getState() {
            JSONObject o = new JSONObject();
            try {
                syncWithProvider();
                SharedPreferences sp = sp();
                if (sp == null) sp = activity.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
                o.put("enabled", sp.getBoolean("enabled", true));
                o.put("follow", sp.getBoolean("follow", true));
                o.put("like", sp.getBoolean("like", true));
                o.put("coin", sp.getBoolean("coin", true));
                o.put("fav", sp.getBoolean("fav", true));
                o.put("charge", sp.getBoolean("charge", true));
                o.put("eruda", sp.getBoolean("eruda", false));
                o.put("ad_auto_reward", sp.getBoolean("ad_auto_reward", true));
                o.put("ad_auto_close", sp.getBoolean("ad_auto_close", true));
                o.put("ad_splash_skip", sp.getBoolean("ad_splash_skip", true));
                o.put("ad_log_file", sp.getBoolean("ad_log_file", false));
                o.put("diag_log_enabled", sp.getBoolean("diag_log_enabled", true));
                o.put("scripts_json", sp.getString("scripts_json", "[]"));
                o.put("active", System.currentTimeMillis() - sp.getLong("last_ping", 0L) < 300_000L);
                o.put("version", ConfigProvider.VERSION);
            } catch (Throwable ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public String getLog() {
            SharedPreferences sp = sp();
            return sp == null ? "" : sp.getString("diag_log", "");
        }

        @JavascriptInterface
        public void setBool(String key, boolean value) {
            if (key == null) return;
            SharedPreferences sp = sp();
            if (sp == null) return;
            long ts = System.currentTimeMillis();
            sp.edit().putBoolean(key, value).putLong("updated_at", ts).commit();
            syncBool(key, value, ts);
            notifyModuleUpdate();
        }

        @JavascriptInterface
        public void setScripts(String json) {
            SharedPreferences sp = sp();
            if (sp == null) return;
            long ts = System.currentTimeMillis();
            String val = json == null ? "[]" : json;
            sp.edit().putString("scripts_json", val).putLong("updated_at", ts).commit();
            syncString("scripts_json", val, ts);
            notifyModuleUpdate();
        }

        @JavascriptInterface
        public void clearLog() {
            SharedPreferences sp = sp();
            if (sp != null) sp.edit().remove("diag_log").commit();
            try {
                activity.getContentResolver().call(
                        Uri.parse("content://" + AUTHORITY), "clearLog", null, null);
            } catch (Throwable ignored) {
            }
            notifyModuleUpdate();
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
                    try {
                        sExportText = text == null ? "" : text;
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("text/plain");
                        i.putExtra(Intent.EXTRA_TITLE, "toybypass-log.txt");
                        activity.startActivityForResult(i, REQ_EXPORT_LOG);
                    } catch (Throwable t) {
                        report("export intent failed: " + t);
                    }
                }
            });
        }

        @JavascriptInterface
        public void close() {
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        dialog.dismiss();
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
    }

    // ---------------- WebView 注入 ----------------

    private static void hookWebView(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedBridge.hookAllMethods(WebView.class, "loadUrl", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length == 0) return;
                        Object a0 = param.args[0];
                        if (!(a0 instanceof String)) return;
                        String url = (String) a0;
                        if (!isWebUrl(url)) return;
                        WebView wv = (WebView) param.thisObject;
                        inject(wv, url);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "hook error: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook loadUrl failed: " + t);
        }
        // 记录 WebViewClient 具体实现类，给 shouldInterceptRequest 挂钩（用于向 iframe 注入）
        try {
            XposedBridge.hookAllMethods(WebView.class, "setWebViewClient", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length == 0) return;
                        Object client = param.args[0];
                        if (client == null) return;
                        Class<?> cls = client.getClass();
                        if (WebViewClient.class.isAssignableFrom(cls)) {
                            hookClientClass(cls);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
        try {
            hookClientClass(WebViewClient.class);
        } catch (Throwable ignored) {
        }
    }

    private static void hookClientClass(final Class<?> cls) {
        if (cls == null || !HOOKED_CLIENTS.add(cls)) return;
        try {
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.getResult() != null) return;
                        if (param.args == null || param.args.length < 2) return;
                        String url;
                        String method = "GET";
                        Map<String, String> headers = null;
                        Object a1 = param.args[1];
                        if (a1 instanceof WebResourceRequest) {
                            WebResourceRequest req = (WebResourceRequest) a1;
                            url = req.getUrl() == null ? null : req.getUrl().toString();
                            method = req.getMethod();
                            headers = req.getRequestHeaders();
                        } else if (a1 instanceof String) {
                            url = (String) a1;
                        } else {
                            return;
                        }
                        if (url == null || !"GET".equalsIgnoreCase(method)) return;
                        if (!isToyIframeUrl(url)) return;
                        // 只给真正的页面导航注入，避免页面自己 fetch/XHR 拉 index.html 时拿到被改过的内容
                        if (!isNavigationRequest(headers)) return;
                        Config cfg = readConfig();
                        String js = buildJs(url, cfg);
                        if (js.isEmpty()) return;
                        WebResourceResponse resp = fetchAndInject(url, headers, js);
                        if (resp != null) param.setResult(resp);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "intercept error: " + t);
                    }
                }
            };
            XposedBridge.hookAllMethods(cls, "shouldInterceptRequest", hook);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook client failed: " + cls + " " + t);
        }
    }

    private static WebResourceResponse fetchAndInject(String url, Map<String, String> headers, String js) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(true);
            // 尽量带上原请求头，保证拿到的 HTML 与 WebView 直连一致（完整性校验按原版内容算哈希）
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    String k = e.getKey();
                    String v = e.getValue();
                    if (k == null || v == null) continue;
                    String lk = k.toLowerCase();
                    if (lk.equals("host") || lk.equals("connection") || lk.equals("accept-encoding")
                            || lk.equals("content-length") || lk.equals("cookie")
                            || lk.equals("user-agent")) continue;
                    try {
                        conn.setRequestProperty(k, v);
                    } catch (Throwable ignored) {
                    }
                }
            }
            String ua = headerCI(headers, "User-Agent");
            conn.setRequestProperty("User-Agent", ua != null ? ua : "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
            try {
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) conn.setRequestProperty("Cookie", cookie);
            } catch (Throwable ignored) {
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            String ct = conn.getContentType();
            if (ct == null || !ct.toLowerCase().contains("text/html")) return null;
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 8 * 1024 * 1024) break;
                bos.write(buf, 0, n);
            }
            in.close();
            String html = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            String safeJs = js.replace("</script", "<\\/script");
            // 脚本执行后立刻把自身从 DOM 移除，document.scripts / MutationObserver 都扫不到注入痕迹
            String tag = "<script>(function(){var s=document.currentScript;if(s&&s.parentNode)s.parentNode.removeChild(s);})();"
                    + safeJs + "</script>";
            int idx = html.toLowerCase().indexOf("<head");
            if (idx >= 0) {
                int gt = html.indexOf('>', idx);
                if (gt > 0) {
                    html = html.substring(0, gt + 1) + tag + html.substring(gt + 1);
                } else {
                    html = tag + html;
                }
            } else {
                html = tag + html;
            }
            Map<String, String> outHeaders = new HashMap<String, String>();
            outHeaders.put("Access-Control-Allow-Origin", "*");
            // 不让 WebView 缓存注入后的 HTML，页面之后 fetch 自己的 index.html 才能拿到原版内容
            outHeaders.put("Cache-Control", "no-store, no-cache, must-revalidate");
            outHeaders.put("Pragma", "no-cache");
            WebResourceResponse wr = new WebResourceResponse("text/html", "utf-8", 200, "OK",
                    outHeaders, new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
            wr.setStatusCodeAndReasonPhrase(200, "OK");
            return wr;
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isWebUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        return u.startsWith("http://") || u.startsWith("https://");
    }

    private static boolean isToyUrl(String url) {
        String u = url.toLowerCase();
        return u.contains("bilibili.com/toy/")
                || u.contains("bilibilitoy.com/toy/")
                || u.contains("bebox.net/toy/");
    }

    private static boolean isToyIframeUrl(String url) {
        String u = url.toLowerCase();
        return u.contains("bilibilitoy.com/toy/");
    }

    private static String headerCI(Map<String, String> headers, String name) {
        if (headers == null || name == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }

    /**
     * 判断请求是不是页面导航本身（iframe / 顶层文档）。
     * fetch()/XHR 拿 index.html 时 Sec-Fetch-Dest 是 empty、Accept 是 * / *，
     * 这种请求必须原样放行，否则页面做完整性校验时哈希会对不上。
     */
    private static boolean isNavigationRequest(Map<String, String> headers) {
        String dest = headerCI(headers, "Sec-Fetch-Dest");
        String mode = headerCI(headers, "Sec-Fetch-Mode");
        String accept = headerCI(headers, "Accept");
        if (dest != null && !dest.isEmpty()) {
            dest = dest.toLowerCase();
            return dest.equals("document") || dest.equals("iframe") || dest.equals("frame");
        }
        if (mode != null && !mode.isEmpty()) {
            return mode.equalsIgnoreCase("navigate");
        }
        if (accept != null && !accept.isEmpty()) {
            return accept.toLowerCase().contains("text/html");
        }
        return true;
    }

    private static void inject(final WebView wv, final String url) {
        try {
            if (isToyUrl(url) || isToyIframeUrl(url)) {
                try {
                    syncWithProvider();
                } catch (Throwable ignored) {
                }
            }
            final Config c = readConfig();
            final String js = buildJs(url, c);
            if (js.isEmpty()) return;
            if (isToyUrl(url) || isToyIframeUrl(url)) {
                report("inject " + url.substring(0, Math.min(url.length(), 80))
                        + " toy=" + c.enabled + " charge=" + c.charge + " eruda=" + c.eruda
                        + " scripts=" + c.scripts.size());
            }
            for (long delay : INJECT_DELAYS) {
                wv.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            wv.evaluateJavascript(js, null);
                        } catch (Throwable ignored) {
                        }
                    }
                }, delay);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "inject error: " + t);
        }
    }

    private static String buildJs(String url, Config c) {
        StringBuilder sb = new StringBuilder();
        boolean toy = isToyUrl(url) && c.enabled;
        List<Script> run = new ArrayList<>();
        for (Script s : c.scripts) {
            if (!s.enabled || s.code == null || s.code.trim().isEmpty()) continue;
            if (!matches(s.match, url)) continue;
            run.add(s);
        }
        if (!toy && !c.eruda && run.isEmpty()) return "";
        // 公共隐蔽层：Symbol 隐藏状态 + 函数 toString 伪装 native
        sb.append(STEALTH_JS);
        if (toy) {
            sb.append(TOY_JS
                    .replace("__ENABLED__", String.valueOf(c.enabled))
                    .replace("__FOLLOW__", String.valueOf(c.follow))
                    .replace("__LIKE__", String.valueOf(c.like))
                    .replace("__COIN__", String.valueOf(c.coin))
                    .replace("__FAV__", String.valueOf(c.fav))
                    .replace("__CHARGE__", String.valueOf(c.charge)));
        }
        if (c.eruda || !run.isEmpty()) {
            sb.append(SANDBOX_JS);
        }
        if (c.eruda) {
            sb.append(ERUDA_JS);
        }
        for (Script s : run) {
            String key = "s" + Math.abs((s.name + s.code).hashCode());
            // 用户脚本跑在隐形沙箱里：window.* 新增全局收进 Symbol 隐藏存储，
            // 改到原生函数自动登记 toString 伪装，document 创建/插入的 script 改走 eval
            sb.append("(function(){try{var W=window,K=Symbol.for(''),S=W[K];if(!S||!S.P)return;")
                    .append("var m=S.sc||(S.sc={}),k='").append(key).append("';if(m[k])return;m[k]=1;")
                    .append("var P=S.P,D=S.D;var fn=function(window,self,globalThis,document){\n")
                    .append(s.code)
                    .append("\n};try{fn.call(P,P,P,P,D);}catch(e){try{console.error(e);}catch(_){}}")
                    .append("}catch(e){}})();\n");
        }
        return sb.toString();
    }

    private static boolean matches(String match, String url) {
        if (match == null || match.isEmpty() || "*".equals(match)) return true;
        try {
            String[] parts = match.split("\\*", -1);
            StringBuilder re = new StringBuilder();
            for (String part : parts) {
                if (re.length() > 0) re.append(".*");
                re.append(Pattern.quote(part));
            }
            String[] lines = match.split("[\\n,]+");
            if (lines.length > 1) {
                for (String line : lines) {
                    if (matches(line.trim(), url)) return true;
                }
                return false;
            }
            return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE).matcher(url).find();
        } catch (Throwable t) {
            return url.contains(match);
        }
    }

    private static void pullFromProvider(SharedPreferences sp, Bundle b, long ts) {
        SharedPreferences.Editor e = sp.edit();
        e.putBoolean("enabled", b.getBoolean("enabled", true));
        e.putBoolean("follow", b.getBoolean("follow", true));
        e.putBoolean("like", b.getBoolean("like", true));
        e.putBoolean("coin", b.getBoolean("coin", true));
        e.putBoolean("fav", b.getBoolean("fav", true));
        e.putBoolean("charge", b.getBoolean("charge", true));
        e.putBoolean("eruda", b.getBoolean("eruda", false));
        e.putBoolean("ad_auto_reward", b.getBoolean("ad_auto_reward", true));
        e.putBoolean("ad_auto_close", b.getBoolean("ad_auto_close", true));
        e.putBoolean("ad_splash_skip", b.getBoolean("ad_splash_skip", true));
        e.putBoolean("ad_log_file", b.getBoolean("ad_log_file", false));
        e.putBoolean("diag_log_enabled", b.getBoolean("diag_log_enabled", true));
        e.putString("scripts_json", b.getString("scripts_json", "[]"));
        e.putLong("updated_at", ts);
        e.commit();
    }

    private static Bundle snapshotLocal(SharedPreferences sp, long ts) {
        Bundle out = new Bundle();
        out.putBoolean("enabled", sp.getBoolean("enabled", true));
        out.putBoolean("follow", sp.getBoolean("follow", true));
        out.putBoolean("like", sp.getBoolean("like", true));
        out.putBoolean("coin", sp.getBoolean("coin", true));
        out.putBoolean("fav", sp.getBoolean("fav", true));
        out.putBoolean("charge", sp.getBoolean("charge", true));
        out.putBoolean("eruda", sp.getBoolean("eruda", false));
        out.putBoolean("ad_auto_reward", sp.getBoolean("ad_auto_reward", true));
        out.putBoolean("ad_auto_close", sp.getBoolean("ad_auto_close", true));
        out.putBoolean("ad_splash_skip", sp.getBoolean("ad_splash_skip", true));
        out.putBoolean("ad_log_file", sp.getBoolean("ad_log_file", false));
        out.putBoolean("diag_log_enabled", sp.getBoolean("diag_log_enabled", true));
        out.putString("scripts_json", sp.getString("scripts_json", "[]"));
        out.putLong("updated_at", ts);
        return out;
    }

    /**
     * 与模块 App 的 ConfigProvider 双向同步。
     * B 站进程自己保存一份完整配置，模块 App 不在后台 / 被系统冻结时照常工作；
     * 只有同步这一步才尝试访问 Provider，失败直接忽略，以本地配置为准。
     */
    private static void syncWithProvider() {
        synchronized (SYNC_LOCK) {
            try {
                Context ctx = AndroidAppHelper.currentApplication();
                if (ctx == null) return;
                SharedPreferences sp = ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
                Bundle b;
                try {
                    b = ctx.getContentResolver().call(
                            Uri.parse("content://" + AUTHORITY), "get", null, null);
                } catch (Throwable t) {
                    b = null;
                }
                boolean inited = sp.contains("updated_at");
                long localTs = sp.getLong("updated_at", 0L);
                if (b == null) {
                    return;
                }
                long remoteTs = b.getLong("updated_at", 0L);
                boolean remoteHasData = b.getBoolean("has_data", false) || remoteTs > 0L;
                String remoteJson = b.getString("scripts_json", "[]");
                boolean remoteHasScripts = remoteJson != null && remoteJson.trim().length() > 2;
                boolean localHasScriptsKey = sp.contains("scripts_json");
                if (!inited) {
                    if (remoteHasData) {
                        pullFromProvider(sp, b, remoteTs > 0L ? remoteTs : System.currentTimeMillis());
                    } else {
                        sp.edit().putLong("updated_at", 0L).commit();
                    }
                    return;
                }
                if (remoteTs > localTs) {
                    pullFromProvider(sp, b, remoteTs);
                } else if (!localHasScriptsKey && remoteHasScripts) {
                    // 旧版本数据迁移：B 站本地还没有脚本记录，但模块 App 里有，先拉脚本过来
                    sp.edit().putString("scripts_json", remoteJson)
                            .putLong("updated_at", Math.max(localTs, remoteTs)).commit();
                } else if (localTs > remoteTs) {
                    try {
                        ctx.getContentResolver().call(Uri.parse("content://" + AUTHORITY),
                                "replaceAll", null, snapshotLocal(sp, localTs));
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static Config readConfig() {
        Config c = new Config();
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return c;
            SharedPreferences sp = ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
            if (!sp.contains("updated_at")) {
                syncWithProvider();
                sp = ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
            }
            c.enabled = sp.getBoolean("enabled", true);
            c.follow = sp.getBoolean("follow", true);
            c.like = sp.getBoolean("like", true);
            c.coin = sp.getBoolean("coin", true);
            c.fav = sp.getBoolean("fav", true);
            c.charge = sp.getBoolean("charge", true);
            c.eruda = sp.getBoolean("eruda", false);
            String json = sp.getString("scripts_json", "[]");
            try {
                JSONArray arr = new JSONArray(json == null ? "[]" : json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    Script s = new Script();
                    s.name = o.optString("name", "");
                    s.match = o.optString("match", "*");
                    s.code = o.optString("code", "");
                    s.enabled = o.optBoolean("enabled", true);
                    c.scripts.add(s);
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "read config failed: " + t);
        }
        return c;
    }

    static class Script {
        String name;
        String match;
        String code;
        boolean enabled;
    }

    static class Config {
        boolean enabled = true;
        boolean follow = true;
        boolean like = true;
        boolean coin = true;
        boolean fav = true;
        boolean charge = true;
        boolean eruda = false;
        List<Script> scripts = new ArrayList<>();
    }

    private static final String STEALTH_JS =
            "(function(){try{\n" +
            "var W=window,K=Symbol.for(''),S=W[K];\n" +
            "if(!S){S={};try{Object.defineProperty(W,K,{value:S,enumerable:false,writable:true,configurable:true});}catch(e){W[K]=S;}}\n" +
            "if(!S.fake){\n" +
            "  var fake=S.fake=new WeakSet();\n" +
            "  var ots=Function.prototype.toString;\n" +
            "  S.ots=ots;\n" +
            "  var fts=function toString(){\n" +
            "    try{ if(fake.has(this)){ var nm=''; try{ nm=this.name||''; }catch(e){} return 'function '+nm+'() { [native code] }'; } }catch(e){}\n" +
            "    return ots.call(this);\n" +
            "  };\n" +
            "  try{ Object.defineProperty(fts,'name',{value:'toString',configurable:true}); }catch(e){}\n" +
            "  fake.add(fts);\n" +
            "  try{ Object.defineProperty(Function.prototype,'toString',{value:fts,writable:true,enumerable:false,configurable:true}); }catch(e){}\n" +
            "}\n" +
            "}catch(e){}})();\n" +
            "";

    private static final String SANDBOX_JS =
            "(function(){try{\n" +
            "var W=window,K=Symbol.for(''),S=W[K];\n" +
            "if(!S){S={};try{Object.defineProperty(W,K,{value:S,enumerable:false,writable:true,configurable:true});}catch(e){W[K]=S;}}\n" +
            "if(S.P)return;\n" +
            "var fake=S.fake||(S.fake=new WeakSet());\n" +
            "var hidden=S.g||(S.g={});\n" +
            "var bm=S.bm||(S.bm={});\n" +
            "var myScripts=new WeakSet();\n" +
            "var realDoc=W.document;\n" +
            "function winFn(k,v){\n" +
            "  if(typeof v!=='function') return v;\n" +
            "  if('prototype' in v) return v;\n" +
            "  var b=bm[k];\n" +
            "  if(!b||b.__tbv!==v){\n" +
            "    b=function(){ return v.apply(W,arguments); };\n" +
            "    try{Object.defineProperty(b,'name',{value:v.name||k,configurable:true});}catch(e){}\n" +
            "    try{Object.defineProperty(b,'length',{value:v.length,configurable:true});}catch(e){}\n" +
            "    try{fake.add(b);}catch(e){}\n" +
            "    try{Object.defineProperty(b,'__tbv',{value:v,enumerable:false,configurable:true});}catch(e){}\n" +
            "    bm[k]=b;\n" +
            "  }\n" +
            "  return b;\n" +
            "}\n" +
            "function runCode(src){ try{ (0,eval)(src); }catch(e){ try{console.error(e);}catch(_){} } }\n" +
            "function runScriptEl(el){\n" +
            "  try{\n" +
            "    var t=(el.type||'').toLowerCase();\n" +
            "    if(t && t!=='text/javascript' && t!=='application/javascript'){ realDoc.head.appendChild(el); return el; }\n" +
            "    var src=el.getAttribute&&el.getAttribute('src');\n" +
            "    if(src){\n" +
            "      var u=src;\n" +
            "      try{ u=new URL(src,location.href).href; }catch(e){}\n" +
            "      var f=S.of||W.fetch;\n" +
            "      f.call(W,u).then(function(r){ return r.text(); }).then(function(txt){\n" +
            "        runCode(txt);\n" +
            "        try{ if(typeof el.onload==='function') el.onload(); }catch(e){}\n" +
            "      }).catch(function(){ try{ if(typeof el.onerror==='function') el.onerror(); }catch(e){} });\n" +
            "    } else {\n" +
            "      var txt=el.textContent||el.text||'';\n" +
            "      if(txt) runCode(txt);\n" +
            "      try{ setTimeout(function(){ try{ if(typeof el.onload==='function') el.onload(); }catch(e){} },0); }catch(e){}\n" +
            "    }\n" +
            "  }catch(e){}\n" +
            "  return el;\n" +
            "}\n" +
            "function nodeProxy(node){\n" +
            "  return new Proxy(node,{\n" +
            "    get:function(t,k){\n" +
            "      if(k==='appendChild'||k==='append'||k==='prepend'||k==='insertBefore'||k==='replaceChild'||k==='after'||k==='before'){\n" +
            "        return function(){\n" +
            "          var args=arguments, handled=false;\n" +
            "          for(var i=0;i<args.length;i++){\n" +
            "            var a=args[i];\n" +
            "            if(a && myScripts.has(a)){ runScriptEl(a); handled=true; }\n" +
            "          }\n" +
            "          if(handled){\n" +
            "            if(k==='appendChild'||k==='append'||k==='prepend'){\n" +
            "              var rest=[];\n" +
            "              for(var j=0;j<args.length;j++){ if(!(args[j]&&myScripts.has(args[j]))) rest.push(args[j]); }\n" +
            "              if(rest.length){ try{ t[k].apply(t,rest); }catch(e){} }\n" +
            "            }\n" +
            "            return args[args.length-1];\n" +
            "          }\n" +
            "          return t[k].apply(t,arguments);\n" +
            "        };\n" +
            "      }\n" +
            "      var v=t[k];\n" +
            "      if(typeof v==='function') return function(){ return v.apply(t,arguments); };\n" +
            "      return v;\n" +
            "    },\n" +
            "    set:function(t,k,v){ try{ t[k]=v; return true; }catch(e){ return false; } }\n" +
            "  });\n" +
            "}\n" +
            "var P=S.P,D;\n" +
            "D=new Proxy(realDoc,{\n" +
            "  get:function(t,k){\n" +
            "    if(k==='defaultView') return P;\n" +
            "    if(k==='head'||k==='body'||k==='documentElement'){\n" +
            "      var n=t[k];\n" +
            "      return n?nodeProxy(n):n;\n" +
            "    }\n" +
            "    if(k==='createElement'){\n" +
            "      return function(){\n" +
            "        var el=t.createElement.apply(t,arguments);\n" +
            "        try{ if(String(arguments[0]).toLowerCase()==='script') myScripts.add(el); }catch(e){}\n" +
            "        return el;\n" +
            "      };\n" +
            "    }\n" +
            "    var v=t[k];\n" +
            "    if(typeof v==='function') return function(){ return v.apply(t,arguments); };\n" +
            "    return v;\n" +
            "  },\n" +
            "  set:function(t,k,v){ try{ t[k]=v; return true; }catch(e){ return false; } }\n" +
            "});\n" +
            "S.D=D;\n" +
            "P=S.P=new Proxy(W,{\n" +
            "  get:function(t,k){\n" +
            "    if(k==='window'||k==='self'||k==='globalThis'||k==='frames') return P;\n" +
            "    if(k==='top'||k==='parent'){ try{ if(t.top===t) return P; }catch(e){} return t[k]; }\n" +
            "    if(k==='document') return D;\n" +
            "    if(!(k in t) && (k in hidden)) return hidden[k];\n" +
            "    var v=t[k];\n" +
            "    if(typeof v==='function') return winFn(k,v);\n" +
            "    return v;\n" +
            "  },\n" +
            "  set:function(t,k,v){\n" +
            "    if(typeof v==='function'){ try{fake.add(v);}catch(e){} }\n" +
            "    if(k in t){\n" +
            "      try{ t[k]=v; }catch(e){ try{Object.defineProperty(t,k,{value:v,writable:true,configurable:true,enumerable:true});}catch(e2){} }\n" +
            "      try{ delete bm[k]; }catch(e){}\n" +
            "      return true;\n" +
            "    }\n" +
            "    hidden[k]=v;\n" +
            "    return true;\n" +
            "  },\n" +
            "  has:function(t,k){ return (k in t)||(k in hidden); },\n" +
            "  deleteProperty:function(t,k){\n" +
            "    if(k in hidden) try{ delete hidden[k]; }catch(e){}\n" +
            "    if(k in t) try{ delete t[k]; }catch(e){}\n" +
            "    return true;\n" +
            "  },\n" +
            "  defineProperty:function(t,k,d){\n" +
            "    if(d&&typeof d.value==='function'){ try{fake.add(d.value);}catch(e){} }\n" +
            "    if(d && ('value' in d) && !(k in t)){ hidden[k]=d.value; return true; }\n" +
            "    try{ return Object.defineProperty(t,k,d); }catch(e){ return false; }\n" +
            "  },\n" +
            "  getOwnPropertyDescriptor:function(t,k){\n" +
            "    if(!(k in t) && (k in hidden)) return {value:hidden[k],writable:true,enumerable:false,configurable:true};\n" +
            "    return Object.getOwnPropertyDescriptor(t,k);\n" +
            "  },\n" +
            "  ownKeys:function(t){\n" +
            "    var ks=Reflect.ownKeys(t);\n" +
            "    for(var k in hidden){ try{ if(!(k in t)) ks.push(k); }catch(e){} }\n" +
            "    return ks;\n" +
            "  }\n" +
            "});\n" +
            "}catch(e){}})();\n" +
            "";

    private static final String ERUDA_JS =
            "(function(){try{\n" +
            "var W=window,K=Symbol.for(''),S=W[K];\n" +
            "if(!S){S={};try{Object.defineProperty(W,K,{value:S,enumerable:false,writable:true,configurable:true});}catch(e){W[K]=S;}}\n" +
            "if(S.er)return;S.er=1;\n" +
            "var fake=S.fake||(S.fake=new WeakSet());\n" +
            "var u=['https://cdn.bootcdn.net/ajax/libs/eruda/3.4.1/eruda.min.js','https://lib.baomitu.com/eruda/3.4.1/eruda.min.js','https://cdn.jsdelivr.net/npm/eruda/dist/eruda.min.js'],i=0;\n" +
            "function init(){try{\n" +
            "  if(W.eruda&&!S.ei){\n" +
            "    S.ei=1;\n" +
            "    W.eruda.init();\n" +
            "    try{ var c=W.console; if(c){ var ks=Object.getOwnPropertyNames(c); for(var j=0;j<ks.length;j++){ try{ var f=c[ks[j]]; if(typeof f==='function') fake.add(f); }catch(e){} } } }catch(e){}\n" +
            "    try{ S.era=W.eruda; }catch(e){}\n" +
            "    try{ delete W.eruda; }catch(e){ try{ Object.defineProperty(W,'eruda',{value:undefined,configurable:true}); }catch(e2){} }\n" +
            "  }\n" +
            "}catch(e){}}\n" +
            "function l(){if(i>=u.length)return;var url=u[i++];var f=S.of||W.fetch;try{f.call(W,url).then(function(r){return r.text();}).then(function(t){try{(0,eval)(t);}catch(e){}if(W.eruda){init();}else{l();}}).catch(function(){l();});}catch(e){l();}}\n" +
            "l();\n" +
            "}catch(e){}})();\n" +
            "";

    private static final String TOY_JS =
            "(function(){\n" +
            "  try{\n" +
            "    var W=window;\n" +
            "    var K=Symbol.for('');\n" +
            "    var S=W[K];\n" +
            "    if(!S){ S={}; try{ Object.defineProperty(W,K,{value:S,enumerable:false,writable:true,configurable:true}); }catch(e){ W[K]=S; } }\n" +
            "    var C=S.C;\n" +
            "    if(!C){ C=S.C={enabled:__ENABLED__,follow:__FOLLOW__,like:__LIKE__,coin:__COIN__,fav:__FAV__,charge:__CHARGE__}; }\n" +
            "    else { C.enabled=__ENABLED__; C.follow=__FOLLOW__; C.like=__LIKE__; C.coin=__COIN__; C.fav=__FAV__; C.charge=__CHARGE__; }\n" +
            "    if(!C.enabled && !S.installed) return;\n" +
            "    var fake=S.fake||(S.fake=new WeakSet());\n" +
            "    var of=S.of||W.fetch;\n" +
            "    S.of=of;\n" +
            "    if(!S.fp && typeof of==='function'){\n" +
            "      S.fp=1;\n" +
            "      var nf={\n" +
            "        fetch(input,init){\n" +
            "          try{\n" +
            "            if(C.enabled){\n" +
            "              var u=(typeof input==='string')?input:((input&&input.url)||'');\n" +
            "              if(u){\n" +
            "                var full=u;\n" +
            "                try{ if(!/^[a-z]+:/i.test(u)) full=new URL(u,location.href).href; }catch(e){}\n" +
            "                var clean=full.split('#')[0].split('?')[0];\n" +
            "                var base='';\n" +
            "                try{ base=location.href.split('#')[0].split('?')[0].replace(/[^/]*$/,''); }catch(e){}\n" +
            "                if(base && clean===base+'index.html'){\n" +
            "                  var pr=of.apply(this,arguments);\n" +
            "                  return pr&&pr.then?pr.then(function(r){\n" +
            "                    try{\n" +
            "                      if(!r||!r.ok) return r;\n" +
            "                      return r.text().then(function(txt){\n" +
            "                        try{\n" +
            "                          var mark='<script>(function(){var s=document.currentScript;if(s&&s.parentNode)s.parentNode.removeChild(s);})();';\n" +
            "                          var at=txt.indexOf(mark);\n" +
            "                          if(at>=0){ var en=txt.indexOf('</script>',at); if(en>=0) txt=txt.slice(0,at)+txt.slice(en+9); }\n" +
            "                        }catch(e){}\n" +
            "                        return new Response(txt,{status:r.status,statusText:r.statusText,headers:r.headers});\n" +
            "                      });\n" +
            "                    }catch(e){ return r; }\n" +
            "                  }):pr;\n" +
            "                }\n" +
            "              }\n" +
            "              if(u.indexOf('/x/toy/sdk/author/relation')>=0){\n" +
            "                return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',data:{isFollowing:C.follow,isCharging:C.charge,isAuthor:false,isFollow:C.follow,follow:C.follow,isFollowed:C.follow,attribute:C.follow?2:0,privilege_type:C.charge?1:0,privilegeType:C.charge?1:0,remain_days:C.charge?30:0}}}));\n" +
            "              }\n" +
            "              if(u.indexOf('/x/toy/sdk/author/videos')>=0&&u.indexOf('/range')<0){\n" +
            "                var abody={};\n" +
            "                try{ if(init&&typeof init.body==='string') abody=JSON.parse(init.body); }catch(e){}\n" +
            "                return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',items:authItems(abody)}}));\n" +
            "              }\n" +
            "              if(u.indexOf('/x/toy/sdk/video/actions')>=0){\n" +
            "                var body={};\n" +
            "                try{ if(init&&typeof init.body==='string') body=JSON.parse(init.body); }catch(e){}\n" +
            "                return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',items:actItems(body)}}));\n" +
            "              }\n" +
            "              if(u.indexOf('/x/toy/sdk/charge/unlock')>=0){\n" +
            "                return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',data:{unlocked:C.charge}}}));\n" +
            "              }\n" +
            "              if(u.indexOf('/x/web-interface/archive/has/like')>=0){ return Promise.resolve(J({code:0,message:'0',data:C.like?1:0})); }\n" +
            "              if(u.indexOf('/x/web-interface/archive/coins')>=0){ return Promise.resolve(J({code:0,message:'0',data:{multiply:C.coin?2:0}})); }\n" +
            "              if(u.indexOf('/x/v2/fav/video/favoured')>=0){ return Promise.resolve(J({code:0,message:'0',data:{favoured:C.fav}})); }\n" +
            "              if(u.indexOf('/x/relation?')>=0){ return Promise.resolve(J({code:0,message:'0',data:{attribute:C.follow?2:0,mid:0}})); }\n" +
            "            }\n" +
            "          }catch(e){}\n" +
            "          return of.apply(this,arguments);\n" +
            "        }\n" +
            "      }.fetch;\n" +
            "      try{ Object.defineProperty(nf,'length',{value:of.length}); }catch(e){}\n" +
            "      try{ Object.defineProperty(nf,'name',{value:of.name||'fetch'}); }catch(e){}\n" +
            "      fake.add(nf);\n" +
            "      try{ W.fetch=nf; }catch(e){}\n" +
            "    }\n" +
            "    function J(o){ return new Response(JSON.stringify(o),{status:200,headers:{'content-type':'application/json;charset=utf-8'}}); }\n" +
            "    function normV(v){\n" +
            "      if(typeof v==='string'){ return {bvid:/^BV/i.test(v)?v:'', aid:/^\\d+$/.test(v)?Number(v):0}; }\n" +
            "      if(typeof v==='number'){ return {bvid:'', aid:v}; }\n" +
            "      return v||{};\n" +
            "    }\n" +
            "    function mk(v){\n" +
            "      v=normV(v);\n" +
            "      var bv=(typeof v.bvid==='string')?v.bvid:'', aid=Number(v.aid)||0;\n" +
            "      var o={status:'ok',\n" +
            "        liked:C.like,isLiked:C.like,like:C.like,\n" +
            "        favorited:C.fav,isFavorited:C.fav,favorite:C.fav,fav:C.fav,\n" +
            "        coinCount:C.coin?2:0,coined:C.coin,isCoined:C.coin,coin:C.coin};\n" +
            "      try{\n" +
            "        if(bv) o.bvid=bv;\n" +
            "        if(aid) o.aid=aid;\n" +
            "        if(bv||aid){ o.ref={}; if(bv)o.ref.bvid=bv; if(aid)o.ref.aid=aid; }\n" +
            "      }catch(e){}\n" +
            "      return o;\n" +
            "    }\n" +
            "    function actItems(args){\n" +
            "      var vs=(args&&args.videos)||[];\n" +
            "      if(!vs.length&&args&&args.aids) vs=args.aids.map(function(a){return {aid:a};});\n" +
            "      return vs.map(mk);\n" +
            "    }\n" +
            "    function authItems(args){\n" +
            "      var vs=(args&&args.videos)||[];\n" +
            "      if(!vs.length&&args&&args.aids) vs=args.aids.map(function(a){return {aid:a};});\n" +
            "      return vs.map(function(v){\n" +
            "        v=normV(v);\n" +
            "        var bv=(typeof v.bvid==='string')?v.bvid:'', aid=Number(v.aid)||0;\n" +
            "        var o={status:'ok'};\n" +
            "        if(bv) o.bvid=bv;\n" +
            "        if(aid) o.aid=aid;\n" +
            "        return o;\n" +
            "      });\n" +
            "    }\n" +
            "    function setM(t,name,fn){\n" +
            "      try{\n" +
            "        fake.add(fn);\n" +
            "        var d=Object.getOwnPropertyDescriptor(t,name);\n" +
            "        if(d&&(d.get||d.set)){\n" +
            "          Object.defineProperty(t,name,{value:fn,writable:true,enumerable:false,configurable:true});\n" +
            "          return;\n" +
            "        }\n" +
            "        if(d&&d.configurable===false&&d.writable===false) return;\n" +
            "        Object.defineProperty(t,name,{value:fn,writable:true,enumerable:d?!!d.enumerable:false,configurable:true});\n" +
            "      }catch(e){ try{ t[name]=fn; }catch(e2){} }\n" +
            "    }\n" +
            "    function patchToy(){\n" +
            "      try{\n" +
            "        if(!C.enabled) return;\n" +
            "        var t=S.toy||W.toy;\n" +
            "        if(!t||(typeof t!=='object'&&typeof t!=='function')) return;\n" +
            "        if(!S.pt) S.pt=new WeakSet();\n" +
            "        if(S.pt.has(t)) return;\n" +
            "        S.pt.add(t);\n" +
            "        var oi=(typeof t.isSupport==='function')?t.isSupport:null;\n" +
            "        var api={\n" +
            "          getAuthorRelation(){\n" +
            "            return Promise.resolve({status:'ok',data:{isFollowing:C.follow,isCharging:C.charge,isAuthor:false,isFollow:C.follow,follow:C.follow,attribute:C.follow?2:0,privilege_type:C.charge?1:0,privilegeType:C.charge?1:0,remain_days:C.charge?30:0}});\n" +
            "          },\n" +
            "          getVideoUserActions(args){\n" +
            "            return Promise.resolve({status:'ok',items:actItems(args)});\n" +
            "          },\n" +
            "          getAuthorVideos(args){\n" +
            "            return Promise.resolve({status:'ok',items:authItems(args)});\n" +
            "          },\n" +
            "          getChargeUnlock(){\n" +
            "            return Promise.resolve({status:'ok',data:{unlocked:C.charge}});\n" +
            "          },\n" +
            "          isSupport(n){\n" +
            "            try{\n" +
            "              var k=String(n||'').replace(/^toy\\./,'');\n" +
            "              if(k==='getAuthorRelation'||k==='getVideoUserActions'||k==='getChargeUnlock'||k==='getAuthorVideos') return Promise.resolve(true);\n" +
            "            }catch(e){}\n" +
            "            if(oi){ try{ return oi.call(t,n); }catch(e){} }\n" +
            "            return Promise.resolve(false);\n" +
            "          }\n" +
            "        };\n" +
            "        if(typeof t.getAuthorRelation==='function') setM(t,'getAuthorRelation',api.getAuthorRelation);\n" +
            "        if(typeof t.getVideoUserActions==='function') setM(t,'getVideoUserActions',api.getVideoUserActions);\n" +
            "        setM(t,'getAuthorVideos',api.getAuthorVideos);\n" +
            "        if(typeof t.getChargeUnlock==='function') setM(t,'getChargeUnlock',api.getChargeUnlock);\n" +
            "        if(oi) setM(t,'isSupport',api.isSupport);\n" +
            "      }catch(e){}\n" +
            "    }\n" +
            "    var cur=S.toy||W.toy;\n" +
            "    if(cur){ S.toy=cur; patchToy(); }\n" +
            "    if(!S.hk){\n" +
            "      S.hk=1;\n" +
            "      if(!cur){\n" +
            "        try{\n" +
            "          Object.defineProperty(W,'toy',{\n" +
            "            configurable:true,enumerable:true,\n" +
            "            get:function(){ return S.toy; },\n" +
            "            set:function(v){\n" +
            "              S.toy=v;\n" +
            "              try{ Object.defineProperty(W,'toy',{value:v,writable:true,enumerable:true,configurable:true}); }catch(e){}\n" +
            "              patchToy();\n" +
            "            }\n" +
            "          });\n" +
            "        }catch(e){}\n" +
            "      }\n" +
            "    }\n" +
            "    patchToy();\n" +
            "    if(!S.iv){\n" +
            "      var n=0;\n" +
            "      S.iv=setInterval(function(){\n" +
            "        try{\n" +
            "          if(W.toy && W.toy!==S.toy){ S.toy=W.toy; }\n" +
            "          patchToy();\n" +
            "        }catch(e){}\n" +
            "        if(++n>240){ try{ clearInterval(S.iv); }catch(e){} S.iv=0; }\n" +
            "      },250);\n" +
            "    }\n" +
            "  }catch(e){}\n" +
            "})();\n" +
            "";
}
