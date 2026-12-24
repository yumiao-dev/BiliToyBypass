package io.github.yumiao_dev.toybypass;

import android.app.AndroidAppHelper;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebView;

import androidx.preference.Preference;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class ToyHook implements IXposedHookLoadPackage {

    private static final String AUTHORITY = "io.github.yumiao_dev.toybypass.config";
    private static final String TAG = "[ToyBypass] ";

    private static final long[] INJECT_DELAYS = {0L, 120L, 300L, 700L, 1500L, 3000L, 6000L};

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        if (pkg == null) return;
        boolean bili = pkg.startsWith("tv.danmaku.bili") || pkg.equals("com.bilibili.app.in");
        if (!bili) return;

        ping();

        hookWebView();
        hookSettingsEntry(lpparam);

        if ("tv.danmaku.bili".equals(pkg)) {
            try {
                new AdSkipHook().handleLoadPackage(lpparam);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "adskip hook failed: " + t);
            }
        }
    }

    // ---------------- 激活状态 ----------------

    private static void ping() {
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            ctx.getContentResolver().call(Uri.parse("content://" + AUTHORITY), "ping", null, null);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 设置页入口 ----------------

    private static void hookSettingsEntry(final XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            final Class<?> frag = XposedHelpers.findClass(
                    "com.bilibili.app.preferences.BiliPreferencesActivity$BiliPreferencesFragment",
                    lpparam.classLoader);
            XposedBridge.hookAllMethods(frag, "onCreatePreferences", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ping();
                        addSettingsEntry(param.thisObject);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "add settings entry failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "settings fragment not found: " + t);
        }
        // 兜底：部分版本覆写了生命周期方法，直接挂 PreferenceFragmentCompat.onViewCreated 并按类名过滤
        try {
            final Class<?> base = XposedHelpers.findClass(
                    "androidx.preference.PreferenceFragmentCompat", lpparam.classLoader);
            XposedBridge.hookAllMethods(base, "onViewCreated", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        String cn = param.thisObject.getClass().getName();
                        if (!cn.contains("BiliPreferencesActivity$BiliPreferencesFragment")) return;
                        ping();
                        addSettingsEntry(param.thisObject);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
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

        Preference pref = new Preference(ctx);
        pref.setKey("toybypass_settings_entry");
        pref.setTitle("模块设置");
        pref.setSummary("BiliToyBypass");
        pref.setIcon(android.R.drawable.ic_menu_manage);
        pref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                try {
                    Context c = preference.getContext();
                    Intent i = new Intent();
                    i.setComponent(new ComponentName(
                            "io.github.yumiao_dev.toybypass",
                            "io.github.yumiao_dev.toybypass.SettingsActivity"));
                    i.putExtra("page", "home");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(i);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "open settings failed: " + t);
                }
                return true;
            }
        });

        XposedHelpers.callMethod(screen, "addPreference", pref);
        try {
            List<Object> list = (List<Object>) XposedHelpers.getObjectField(screen, "mPreferenceList");
            if (list != null) {
                list.remove(pref);
                list.add(0, pref);
            }
        } catch (Throwable ignored) {
        }
        try {
            XposedHelpers.callMethod(screen, "notifyChanged");
        } catch (Throwable ignored) {
        }
    }

    // ---------------- WebView 注入 ----------------

    private static void hookWebView() {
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

    private static void inject(final WebView wv, final String url) {
        try {
            Config c = readConfig();
            final String js = buildJs(url, c);
            if (js == null || js.isEmpty()) return;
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
        for (Script s : c.scripts) {
            if (!s.enabled || s.code == null || s.code.trim().isEmpty()) continue;
            if (!matches(s.match, url)) continue;
            sb.append("(function(){try{\n").append(s.code).append("\n}catch(e){console.error('[ToyBypass]',e);}})();\n");
        }
        return sb.toString();
    }

    private static boolean matches(String match, String url) {
        if (match == null || match.isEmpty() || "*".equals(match)) return true;
        try {
            StringBuilder re = new StringBuilder();
            for (String part : match.split("\\*", -1)) {
                if (re.length() > 0) re.append(".*");
                re.append(Pattern.quote(part));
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
            "    if(W.__toyBypass){ W.__toyBypass.C=C; if(!C.enabled) return; }\n" +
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
            "        var t=W.toy;\n" +
            "        if(!t||t.__toyBypassPatched) return;\n" +
            "        if(typeof t.getAuthorRelation==='function'){\n" +
            "          t.getAuthorRelation=function(){ return Promise.resolve({status:'ok',data:{isFollowing:C.follow,isCharging:C.charge,isAuthor:false,isFollow:C.follow,follow:C.follow,attribute:C.follow?2:0}}); };\n" +
            "        }\n" +
            "        if(typeof t.getVideoUserActions==='function'){\n" +
            "          t.getVideoUserActions=function(args){ return Promise.resolve({status:'ok',items:actItems(args)}); };\n" +
            "        }\n" +
            "        try{ Object.defineProperty(t,'__toyBypassPatched',{value:true,enumerable:false}); }catch(e){ t.__toyBypassPatched=true; }\n" +
            "      }catch(e){}\n" +
            "    }\n" +
            "    patchToy();\n" +
            "    var n=0, iv=setInterval(function(){ patchToy(); if(++n>80) clearInterval(iv); }, 250);\n" +
            "  }catch(e){}\n" +
            "})();\n";
}
