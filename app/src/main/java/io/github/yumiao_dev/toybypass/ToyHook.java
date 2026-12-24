package io.github.yumiao_dev.toybypass;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebView;

import java.util.Map;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Hooks WebView page loads inside the Bilibili app and injects a small JS shim
 * that fakes the Toy SDK's relation / video-action answers.
 *
 * The Toy gate logic lives entirely in the page (iframe on bilibilitoy.com +
 * host shell on bilibili.com). The host shell calls the Bilibili API through
 * window.fetch, so overriding fetch in the main frame is enough to cover both
 * the "host shell + iframe" layout and the "toy page loaded directly" layout.
 */
public class ToyHook implements IXposedHookLoadPackage {

    private static final String AUTHORITY = "io.github.yumiao_dev.toybypass.config";
    private static final String PREFS = "toy_cfg";

    private static final long[] INJECT_DELAYS = {0L, 120L, 300L, 700L, 1500L, 3000L, 6000L};

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        String pkg = lpparam.packageName;
        if (pkg == null) return;
        if (!pkg.startsWith("tv.danmaku.bili") && !pkg.equals("com.bilibili.app.in")) {
            return;
        }

        try {
            XposedBridge.hookAllMethods(WebView.class, "loadUrl", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length == 0) return;
                        Object a0 = param.args[0];
                        if (!(a0 instanceof String)) return;
                        String url = (String) a0;
                        if (!isToyUrl(url)) return;
                        WebView wv = (WebView) param.thisObject;
                        inject(wv);
                    } catch (Throwable t) {
                        XposedBridge.log("[ToyBypass] hook error: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("[ToyBypass] hook loadUrl failed: " + t);
        }

        // Some builds load pages through loadDataWithBaseURL / loadUrl(String, Map).
        // hookAllMethods above already covers the Map overload; loadDataWithBaseURL is
        // not used for the Toy shell, so nothing else is needed here.
    }

    private static boolean isToyUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        if (u.startsWith("file:") || u.startsWith("javascript:")) return false;
        return u.contains("bilibili.com/toy/")
                || u.contains("bilibilitoy.com/toy/")
                || u.contains("bebox.net/toy/");
    }

    private static void inject(final WebView wv) {
        try {
            final Context ctx = wv.getContext().getApplicationContext();
            final String js = buildJs(readConfig(ctx));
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
            XposedBridge.log("[ToyBypass] inject error: " + t);
        }
    }

    private static Config readConfig(Context ctx) {
        Config c = new Config();
        try {
            Bundle b = ctx.getContentResolver().call(
                    Uri.parse("content://" + AUTHORITY), "get", null, null);
            if (b != null) {
                c.enabled = b.getBoolean("enabled", true);
                c.follow = b.getBoolean("follow", true);
                c.like = b.getBoolean("like", true);
                c.coin = b.getBoolean("coin", true);
                c.fav = b.getBoolean("fav", true);
                c.charge = b.getBoolean("charge", false);
            }
        } catch (Throwable t) {
            XposedBridge.log("[ToyBypass] read config failed, using defaults: " + t);
        }
        return c;
    }

    private static String buildJs(Config c) {
        return JS_TEMPLATE
                .replace("__ENABLED__", String.valueOf(c.enabled))
                .replace("__FOLLOW__", String.valueOf(c.follow))
                .replace("__LIKE__", String.valueOf(c.like))
                .replace("__COIN__", String.valueOf(c.coin))
                .replace("__FAV__", String.valueOf(c.fav))
                .replace("__CHARGE__", String.valueOf(c.charge));
    }

    private static final String JS_TEMPLATE =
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
            "})();";

    static class Config {
        boolean enabled = true;
        boolean follow = true;
        boolean like = true;
        boolean coin = true;
        boolean fav = true;
        boolean charge = false;
    }
}
