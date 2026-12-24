package io.github.yumiao_dev.toybypass;

import android.app.AndroidAppHelper;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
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

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        if (pkg == null) return;
        boolean bili = pkg.startsWith("tv.danmaku.bili") || pkg.equals("com.bilibili.app.in");
        if (!bili) return;

        report("loaded pkg=" + pkg + " proc=" + lpparam.processName);
        hookApplicationStart(lpparam);
        ping();

        hookWebView(lpparam);
        hookSettingsEntry(lpparam);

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
                            report("app onCreate");
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook Application failed: " + t);
        }
    }

    private static void ping() {
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            ctx.getContentResolver().call(Uri.parse("content://" + AUTHORITY), "ping", null, null);
        } catch (Throwable ignored) {
        }
    }

    private static void report(String msg) {
        XposedBridge.log(TAG + msg);
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            ctx.getContentResolver().call(Uri.parse("content://" + AUTHORITY), "log", msg, null);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 设置页入口 ----------------

    private static void hookSettingsEntry(final XC_LoadPackage.LoadPackageParam lpparam) {
        hookPreferenceFragment(lpparam, "com.bilibili.app.preferences.BiliPreferencesActivity$BiliPreferencesFragment");
        hookPreferenceFragment(lpparam, "com.bilibili.app.preferences.fragment.WideBiliPreferencesFragment");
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

    private static void addSettingsEntry(Object fragment) {
        Object screen = XposedHelpers.callMethod(fragment, "getPreferenceScreen");
        if (screen == null) return;
        try {
            if (XposedHelpers.callMethod(screen, "findPreference", "toybypass_settings_entry") != null) return;
        } catch (Throwable ignored) {
        }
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
                XposedHelpers.callMethod(pref, "setIcon", android.R.drawable.ic_menu_manage);
            } catch (Throwable ignored) {
            }

            // 监听器接口类在 B 站经过 R8 混淆（可能是 Preference$c 等），从方法签名动态取
            Class<?> listenerCls = null;
            for (Method m : prefCls.getMethods()) {
                if ("setOnPreferenceClickListener".equals(m.getName()) && m.getParameterTypes().length == 1) {
                    listenerCls = m.getParameterTypes()[0];
                    break;
                }
            }
            if (listenerCls == null) {
                try {
                    listenerCls = XposedHelpers.findClass("androidx.preference.Preference$OnPreferenceClickListener", cl);
                } catch (Throwable ignored) {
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
                            Context c = AndroidAppHelper.currentApplication();
                            if (c == null && args != null) {
                                for (Object a : args) {
                                    if (a != null && a instanceof android.content.Context) { c = (Context) a; break; }
                                }
                            }
                            Intent i = new Intent();
                            i.setComponent(new ComponentName(MODULE_PKG, MODULE_PKG + ".SettingsActivity"));
                            i.putExtra("page", "home");
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            if (c != null) c.startActivity(i);
                            else report("open settings: context null");
                        } catch (Throwable t) {
                            report("open settings failed: " + t);
                        }
                        return true;
                    }
                    return null;
                }
            });
            XposedHelpers.callMethod(pref, "setOnPreferenceClickListener", listener);

            XposedHelpers.callMethod(screen, "addPreference", pref);
            // AndroidX 1.2.x 内部字段名是 mPreferences，旧版是 mPreferenceList，都试一遍
            List<Object> list = null;
            String usedField = null;
            for (String fn : new String[]{"mPreferences", "mPreferenceList"}) {
                try {
                    Object v = XposedHelpers.getObjectField(screen, fn);
                    if (v instanceof List) {
                        list = (List<Object>) v;
                        usedField = fn;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (list != null) {
                try {
                    list.remove(pref);
                    list.add(0, pref);
                } catch (Throwable t) {
                    report("reorder failed: " + t);
                }
            }
            try {
                XposedHelpers.callMethod(screen, "notifyChanged");
            } catch (Throwable ignored) {
            }
            int count = -1;
            try {
                count = (Integer) XposedHelpers.callMethod(screen, "getPreferenceCount");
            } catch (Throwable ignored) {
            }
            report("settings entry added field=" + usedField + " count=" + count);
        } catch (Throwable t) {
            report("addSettingsEntry error: " + t);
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
            conn.setRequestProperty("User-Agent", headers != null && headers.get("User-Agent") != null
                    ? headers.get("User-Agent") : "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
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
            String tag = "<script>" + safeJs + "</script>";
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

    private static void inject(final WebView wv, final String url) {
        try {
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
        if (isToyUrl(url) && c.enabled) {
            sb.append(TOY_JS
                    .replace("__ENABLED__", String.valueOf(c.enabled))
                    .replace("__FOLLOW__", String.valueOf(c.follow))
                    .replace("__LIKE__", String.valueOf(c.like))
                    .replace("__COIN__", String.valueOf(c.coin))
                    .replace("__FAV__", String.valueOf(c.fav))
                    .replace("__CHARGE__", String.valueOf(c.charge)));
        }
        if (c.eruda) {
            sb.append(ERUDA_JS);
        }
        int idx = 0;
        for (Script s : c.scripts) {
            idx++;
            if (!s.enabled || s.code == null || s.code.trim().isEmpty()) continue;
            if (!matches(s.match, url)) continue;
            String key = "__tbS_" + Math.abs((s.name + s.code).hashCode());
            sb.append("(function(){try{if(window.").append(key).append(")return;window.").append(key).append("=1;\n")
                    .append(s.code)
                    .append("\n}catch(e){console.error('[ToyBypass]',e);}})();\n");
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

    private static Config readConfig() {
        Config c = new Config();
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return c;
            Bundle b = ctx.getContentResolver().call(
                    Uri.parse("content://" + AUTHORITY), "get", null, null);
            if (b == null) return c;
            c.enabled = b.getBoolean("enabled", true);
            c.follow = b.getBoolean("follow", true);
            c.like = b.getBoolean("like", true);
            c.coin = b.getBoolean("coin", true);
            c.fav = b.getBoolean("fav", true);
            c.charge = b.getBoolean("charge", false);
            c.eruda = b.getBoolean("eruda", false);
            String json = b.getString("scripts_json", "[]");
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
        boolean charge = false;
        boolean eruda = false;
        List<Script> scripts = new ArrayList<>();
    }

    private static final String ERUDA_JS =
            "(function(){try{if(window.__toyEruda)return;window.__toyEruda=1;" +
            "var u=['https://cdn.jsdelivr.net/npm/eruda@3/dist/eruda.min.js','https://unpkg.com/eruda@3/dist/eruda.min.js'],i=0;" +
            "function l(){if(i>=u.length)return;var s=document.createElement('script');s.src=u[i++];" +
            "s.onload=function(){try{eruda.init();}catch(e){}};s.onerror=l;(document.head||document.documentElement).appendChild(s);}l();}catch(e){}})();\n";

    private static final String TOY_JS =
            "(function(){\n" +
            "  try{\n" +
            "    var C={enabled:__ENABLED__,follow:__FOLLOW__,like:__LIKE__,coin:__COIN__,fav:__FAV__,charge:__CHARGE__};\n" +
            "    var W=window;\n" +
            "    if(W.__toyBypass){ W.__toyBypass.C=C; if(W.__toyBypass.C.charge!==C.charge||W.__toyBypass.C.follow!==C.follow||W.__toyBypass.C.like!==C.like||W.__toyBypass.C.coin!==C.coin||W.__toyBypass.C.fav!==C.fav){ W.__toyBypass.C=C; } if(!C.enabled) return; }\n" +
            "    if(W.__toyBypass && W.__toyBypass.installed) return;\n" +
            "    var B=W.__toyBypass={installed:true,C:C};\n" +
            "    function J(o){ return new Response(JSON.stringify(o),{status:200,headers:{'content-type':'application/json;charset=utf-8'}}); }\n" +
            "    function mk(v){\n" +
            "      var bv=(v&&v.bvid)||'', aid=(v&&v.aid)||0;\n" +
            "      return {status:'ok',bvid:bv,aid:aid,ref:{bvid:bv,aid:aid},\n" +
            "        liked:C.like,isLiked:C.like,like:C.like,\n" +
            "        favorited:C.fav,isFavorited:C.fav,favorite:C.fav,fav:C.fav,\n" +
            "        coinCount:C.coin?2:0,coined:C.coin,isCoined:C.coin,coin:C.coin};\n" +
            "    }\n" +
            "    function actItems(args){\n" +
            "      var vs=(args&&args.videos)||[];\n" +
            "      if(!vs.length&&args&&args.aids) vs=args.aids.map(function(a){return {aid:a};});\n" +
            "      return vs.map(mk);\n" +
            "    }\n" +
            "    var of=W.fetch;\n" +
            "    if(typeof of==='function'&&!B.fetchPatched){\n" +
            "      B.fetchPatched=true;\n" +
            "      W.fetch=function(input,init){\n" +
            "        try{\n" +
            "          var u=(typeof input==='string')?input:((input&&input.url)||'');\n" +
            "          if(C.enabled){\n" +
            "            if(u.indexOf('/x/toy/sdk/author/relation')>=0){\n" +
            "              return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',data:{isFollowing:C.follow,isCharging:C.charge,isAuthor:false,isFollow:C.follow,follow:C.follow,isFollowed:C.follow,attribute:C.follow?2:0}}}));\n" +
            "            }\n" +
            "            if(u.indexOf('/x/toy/sdk/video/actions')>=0){\n" +
            "              var body={};\n" +
            "              try{ if(init&&typeof init.body==='string') body=JSON.parse(init.body); }catch(e){}\n" +
            "              return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',items:actItems(body)}}));\n" +
            "            }\n" +
            "            if(u.indexOf('/x/toy/sdk/charge/unlock')>=0){\n" +
            "              return Promise.resolve(J({code:0,message:'0',ttl:1,data:{status:'ok',data:{unlocked:C.charge}}}));\n" +
            "            }\n" +
            "            if(u.indexOf('/x/web-interface/archive/has/like')>=0){ return Promise.resolve(J({code:0,message:'0',data:C.like?1:0})); }\n" +
            "            if(u.indexOf('/x/web-interface/archive/coins')>=0){ return Promise.resolve(J({code:0,message:'0',data:{multiply:C.coin?2:0}})); }\n" +
            "            if(u.indexOf('/x/v2/fav/video/favoured')>=0){ return Promise.resolve(J({code:0,message:'0',data:{favoured:C.fav}})); }\n" +
            "            if(u.indexOf('/x/relation?')>=0){ return Promise.resolve(J({code:0,message:'0',data:{attribute:C.follow?2:0,mid:0}})); }\n" +
            "          }\n" +
            "        }catch(e){}\n" +
            "        return of.apply(this,arguments);\n" +
            "      };\n" +
            "    }\n" +
            "    function patchToy(){\n" +
            "      try{\n" +
            "        if(!C.enabled) return;\n" +
            "        var t=W.toy;\n" +
            "        if(!t||t.__toyBypassPatched) return;\n" +
            "        if(typeof t.getAuthorRelation==='function'){\n" +
            "          t.getAuthorRelation=function(){ return Promise.resolve({status:'ok',data:{isFollowing:C.follow,isCharging:C.charge,isAuthor:false,isFollow:C.follow,follow:C.follow,attribute:C.follow?2:0}}); };\n" +
            "        }\n" +
            "        if(typeof t.getVideoUserActions==='function'){\n" +
            "          t.getVideoUserActions=function(args){ return Promise.resolve({status:'ok',items:actItems(args)}); };\n" +
            "        }\n" +
            "        if(typeof t.getChargeUnlock==='function'){\n" +
            "          t.getChargeUnlock=function(){ return Promise.resolve({status:'ok',data:{unlocked:C.charge}}); };\n" +
            "        }\n" +
            "        try{ Object.defineProperty(t,'__toyBypassPatched',{value:true,enumerable:false}); }catch(e){ t.__toyBypassPatched=true; }\n" +
            "      }catch(e){}\n" +
            "    }\n" +
            "    patchToy();\n" +
            "    var n=0, iv=setInterval(function(){ C=B.C; patchToy(); if(++n>120) clearInterval(iv); }, 250);\n" +
            "    if(W.toy && W.toy.getChargeUnlock){ patchToy(); }\n" +
            "  }catch(e){}\n" +
            "})();\n";
}
