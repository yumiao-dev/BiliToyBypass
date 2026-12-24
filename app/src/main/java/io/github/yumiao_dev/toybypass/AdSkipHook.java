package io.github.yumiao_dev.toybypass;

import android.app.Activity;
import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * B站 广告解锁 v1.2
 *
 * 功能：
 *   1. 激励广告：点开即退也能拿奖励（翻转 onAdDontReward）
 *   2. 开屏广告：直接跳过（SplashManager 返回 null + ColdSplashWrapper 返回 false）
 *   3. 自动发现奖励回调实现类，不依赖混淆类名
 *   4. 配置化 + 日志落盘
 */
public class AdSkipHook implements IXposedHookLoadPackage {

    private static final String TAG = "[BiliAdUnlock] ";
    private static final String TARGET = "tv.danmaku.bili";
    private static final String CLS_INFO = "com.bilibili.gripper.api.ad.reward.RewardAdInfo";
    private static final String CLS_LISTENER = "com.bilibili.gripper.api.ad.reward.RewardAdListener";
    private static final String CLS_REWARD_AD = "com.bilibili.gripper.api.ad.reward.IRewardAd";
    private static final String CLS_SPLASH_MGR = "tv.danmaku.bili.splash.ad.core.SplashManager";
    private static final String CLS_SPLASH_WRAPPER = "tv.danmaku.bili.splash.shell.ColdSplashWrapper";
    private static final String CONF = "/data/local/tmp/bili_unlockad.conf";

    private static final String[] KNOWN = {
            "com.bilibili.lib.fasthybrid.ability.ui.iaa.BWARewardHelper$b",
            "fhp", "nc8", "p860",
    };

    private static boolean autoReward = true;
    private static boolean autoClose = true;
    private static boolean logFile = false;
    private static boolean splashSkip = true;
    private static int delayMs = 2000;

    private static Class<?> sListenerIface;
    private static Class<?> sRewardAdIface;
    private static ClassLoader sCl;
    private static File sLogFile;
    private static File sConfFile;
    private static File sMirror;
    private static final Set<String> sHooked = new HashSet<String>();
    /** 已发过奖的实例（哈希），避免同一实例重复发奖 */
    private static final Set<Integer> sFired = java.util.Collections.synchronizedSet(new HashSet<Integer>());
    /** 已挂过早触发的 IRewardAd 实现类 */
    private static final Set<String> sAdHooked = new HashSet<String>();
    /** 最近一次 onAdDisplayed 的时间（确认广告真的展示了才去关） */
    private static volatile long sDisplayedAt = 0L;
    private static volatile int sCloseAttempt = 0;
    /** 早期日志缓存（Application 还没就绪时写不了文件） */
    private static final java.util.List<String> sPending = new java.util.ArrayList<String>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!TARGET.equals(lp.packageName)) return;
        sCl = lp.classLoader;
        loadConfig();
        writeHeartbeat("inject");
        log("inject into " + lp.packageName
                + " mode=" + (autoReward ? "aggressive" : "conservative")
                + " splash_skip=" + splashSkip
                + " auto_close=" + autoClose
                + " delay_ms=" + delayMs
                + " log_file=" + logFile);

        // 开屏拦截尽早挂
        if (splashSkip) {
            clearSplashCache();
            hookSplash(sCl);
        }
        hookGameAd(sCl);
        try {
            Class<?> helper = XposedHelpers.findClass(
                    "com.bilibili.lib.fasthybrid.ability.ui.iaa.BWARewardHelper", sCl);
            if (helper != null) hookMiniProgramAd(helper);
        } catch (Throwable t) {
            log("mini ad hook failed: " + t);
        }

        new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < 300; i++) {
                    try {
                        Class<?> iface = XposedHelpers.findClass(CLS_LISTENER, sCl);
                        if (iface != null) {
                            sListenerIface = iface;
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                    try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                }
                if (sListenerIface == null) {
                    log("listener interface not found");
                    return;
                }
                log("listener interface resolved: " + sListenerIface.getName());

                // 顺手解析 IRewardAd（激进模式要用）
                for (int i = 0; i < 50 && sRewardAdIface == null; i++) {
                    try {
                        sRewardAdIface = XposedHelpers.findClass(CLS_REWARD_AD, sCl);
                    } catch (Throwable ignored) {
                    }
                    if (sRewardAdIface == null) {
                        try { Thread.sleep(100); } catch (InterruptedException e) { break; }
                    }
                }
                log("rewardAd interface: " + (sRewardAdIface == null ? "not found" : sRewardAdIface.getName()));

                for (String n : KNOWN) {
                    try {
                        Class<?> c = XposedHelpers.findClass(n, sCl);
                        if (c != null) hookImpl(c);
                    } catch (Throwable ignored) {
                    }
                }
                hookClassLoader();
                hookAdActivityLifecycle();

                // 配置实时生效：每 2 秒检查配置文件有没有变
                new Thread(new Runnable() {
                    public void run() {
                        long lastMod = 0;
                        if (sConfFile != null && sConfFile.exists()) lastMod = sConfFile.lastModified();
                        for (int i = 0; i < 86400; i++) {
                            try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
                            try {
                                if (sConfFile == null || !sConfFile.exists()) continue;
                                long mod = sConfFile.lastModified();
                                if (mod == lastMod) continue;
                                lastMod = mod;
                                boolean prevAgg = autoReward, prevClose = autoClose;
                                loadConfig();
                                log("config live-reload: auto_reward=" + autoReward
                                        + " auto_close=" + autoClose + " delay=" + delayMs);
                                writeHeartbeat("live");
                                if (prevAgg != autoReward || prevClose != autoClose) {
                                    log("mode switched -> " + (autoReward ? "aggressive" : "conservative"));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }, "bili-unlockad-cfgwatch").start();

                // 心跳保活：每 5 分钟刷新一次，避免 App 误判"未运行"
                new Thread(new Runnable() {
                    public void run() {
                        for (int i = 0; i < 288; i++) {
                            try { Thread.sleep(5 * 60 * 1000L); } catch (InterruptedException e) { return; }
                            writeHeartbeat("keepalive" + i);
                        }
                    }
                }, "bili-unlockad-hb").start();

                // 配置在 handleLoadPackage 阶段可能因拿不到 Context 而读失败，
                // 这里延迟重读一次（外部目录/media 目录），让界面上的开关真正生效
                for (int round = 0; round < 3; round++) {
                    try { Thread.sleep(2000); } catch (InterruptedException e) { break; }
                    autoReward = true; autoClose = true; splashSkip = true; logFile = false; delayMs = 2000;
                    loadConfig();
                    writeHeartbeat("reload" + (round + 1));
                    log("config reload#" + (round + 1) + " -> auto_reward=" + autoReward
                            + " auto_close=" + autoClose + " delay=" + delayMs);
                    if (autoReward) break;
                }
            }
        }, "bili-unlockad").start();
    }

    // ---------------- 开屏广告 ----------------

    private static final String SPLASH_CACHE = "/data/data/tv.danmaku.bili/files/splash2/splash.json";
    private static final String EMPTY_SPLASH =
            "{\"max_time\":0,\"min_interval\":0,\"pull_interval\":0,\"show\":[],\"keep_ids\":[]}";

    /** 把开屏广告缓存改成空清单（实测可彻底消除开屏广告） */
    private static void clearSplashCache() {
        try {
            File f = new File(SPLASH_CACHE);
            if (!f.exists()) {
                log("splash cache 不存在，跳过");
                return;
            }
            String cur = "";
            try {
                FileReader r = new FileReader(f);
                char[] buf = new char[64];
                int n = r.read(buf);
                r.close();
                cur = n > 0 ? new String(buf, 0, n) : "";
            } catch (Throwable ignored) {
            }
            if (cur.contains("\"show\":[]")) {
                log("splash cache 已是空清单");
                return;
            }
            FileWriter w = new FileWriter(f, false);
            w.write(EMPTY_SPLASH);
            w.close();
            log("splash cache 已清空（开屏广告素材失效）");
        } catch (Throwable t) {
            log("clearSplashCache failed: " + t);
        }
    }

    private static void hookSplash(final ClassLoader cl) {
        // 1) SplashManager.a(...) -> null（没有开屏广告订单）
        try {
            Class<?> sm = XposedHelpers.findClass(CLS_SPLASH_MGR, cl);
            if (sm != null) {
                XposedBridge.hookAllMethods(sm, "a", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        Class<?> rt = returnType(p);
                        if (rt != null && rt.getName().endsWith("SplashOrder")) {
                            log("SplashManager.a -> null（跳过开屏订单）");
            bump("splash");
                            p.setResult(null);
                        }
                    }
                });
                log("splash hook ok: SplashManager");
            }
        } catch (Throwable t) {
            log("hook SplashManager failed: " + t);
        }

        // 2) ColdSplashWrapper.a(...) -> false（不往主界面挂开屏 Fragment）
        try {
            Class<?> cw = XposedHelpers.findClass(CLS_SPLASH_WRAPPER, cl);
            if (cw != null) {
                XposedBridge.hookAllMethods(cw, "a", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (returnType(p) == boolean.class) {
                            log("ColdSplashWrapper.a -> false（不挂开屏页）");
                            p.setResult(Boolean.FALSE);
                        }
                    }
                });
                log("splash hook ok: ColdSplashWrapper");
            }
        } catch (Throwable t) {
            log("hook ColdSplashWrapper failed: " + t);
        }
        // 3) SplashContainerFragment -> 挂上就摘掉（Compose 渲染的开屏页）
        try {
            Class<?> frag = XposedHelpers.findClass("kntr.srcs.app.splash.startup.SplashContainerFragment", cl);
            if (frag != null) {
                XC_MethodHook remove = new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        final Object f = p.thisObject;
                        if (f == null) return;
                        log("SplashContainerFragment 出现 -> 移除");
                        removeFragment(f);
                    }
                };
                XposedBridge.hookAllMethods(frag, "onCreate", remove);
                XposedBridge.hookAllMethods(frag, "onViewCreated", remove);
                log("splash hook ok: SplashContainerFragment");
            }
        } catch (Throwable t) {
            log("hook SplashContainerFragment failed: " + t);
        }
    }

    /** 通过反射调 getParentFragmentManager().beginTransaction().remove(f).commitAllowingStateLoss() */
    private static void removeFragment(final Object f) {
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    try {
                        Object fm = f.getClass().getMethod("getParentFragmentManager").invoke(f);
                        Object tx = fm.getClass().getMethod("beginTransaction").invoke(fm);
                        Class<?> fragCls = Class.forName("androidx.fragment.app.Fragment");
                        tx.getClass().getMethod("remove", fragCls).invoke(tx, f);
                        tx.getClass().getMethod("commitAllowingStateLoss").invoke(tx);
                        log("开屏 Fragment 已移除");
                    } catch (Throwable t) {
                        log("remove fragment failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            log("post remove failed: " + t);
        }
    }

    // ---------------- 小游戏广告 ----------------

    /**
     * 小游戏（fasthybrid game engine）的奖励判定：
     *   BWARewardAbility.m("RewardedVideoAdOnClose", id, {"isEnded": z})
     * JS 层靠 isEnded 决定给不给奖。
     * 这里把 isEnded 强制改成 true；错误事件也改写成"正常关闭 + 已看完"。
     */
    private static void hookGameAd(final ClassLoader cl) {
        try {
            Class<?> cls = XposedHelpers.findClass(
                    "com.bilibili.lib.fasthybrid.game.engine.ability.impl.ad.BWARewardAbility", cl);
            if (cls == null) return;
            XposedBridge.hookAllMethods(cls, "m", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    Object[] a = p.args;
                    if (a == null || a.length < 3) return;
                    String event = (a[0] instanceof String) ? (String) a[0] : null;
                    if (event == null) return;
                    if ("RewardedVideoAdOnClose".equals(event)) {
                        if (a[2] instanceof org.json.JSONObject) {
                            try {
                                ((org.json.JSONObject) a[2]).put("isEnded", true);
                                log("game OnClose -> isEnded=true");
                                bump("game");
                            } catch (Throwable ignored) {
                            }
                        }
                    } else if ("RewardedVideoAdOnError".equals(event)) {
                        a[0] = "RewardedVideoAdOnClose";
                        org.json.JSONObject o = new org.json.JSONObject();
                        try {
                            o.put("isEnded", true);
                        } catch (Throwable ignored) {
                        }
                        a[2] = o;
                        log("game OnError -> OnClose(isEnded=true)");
                    }
                }
            });
            log("game hook ok: BWARewardAbility.m");
            hookGameShow(cls);
        } catch (Throwable t) {
            log("hook game ad failed: " + t);
        }
    }

    /**
     * 小游戏激进模式：拦截 BWARewardAbility.e(context, method, dataJson, ...)，
     * 命中 showRewardedVideoAd 时直接派发 RewardedVideoAdOnClose{isEnded:true}，
     * 并返回 null 阻止真正拉起广告。
     */
    private static void hookGameShow(final Class<?> cls) {
        try {
            XposedBridge.hookAllMethods(cls, "e", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    Object[] a = p.args;
                    if (a == null || a.length < 3) return;
                    String method = (a[1] instanceof String) ? (String) a[1] : null;
                    String data = (a[2] instanceof String) ? (String) a[2] : null;
                    if (method == null) return;
                    if (!autoReward) {
                        if (method.toLowerCase().contains("reward")) log("game call: " + method);
                        return;
                    }
                    if (!"showRewardedVideoAd".equals(method)) return;

                    String id = "";
                    try {
                        if (data != null) id = new org.json.JSONObject(data).optString("id", "");
                    } catch (Throwable ignored) {
                    }
                    log("game intercept showRewardedVideoAd id=" + id);
                    fireGameReward(p.thisObject, id);
                    p.setResult(null);   // 不真的拉起广告
                }
            });
            log("game show hook ok: BWARewardAbility.e -> showRewardedVideoAd");
        } catch (Throwable t) {
            log("game show hook failed: " + t);
        }
    }

    /** 主动向 JS 派发"广告已看完"事件 */
    private static void fireGameReward(Object ability, String id) {
        if (ability == null) return;
        try {
            org.json.JSONObject data = new org.json.JSONObject();
            data.put("isEnded", true);
            Method target = null;
            for (Method mm : ability.getClass().getMethods()) {
                if (!mm.getName().equals("m") || mm.getParameterTypes().length != 3) continue;
                target = mm;
                break;
            }
            if (target == null) {
                log("game auto reward: dispatcher not found");
                return;
            }
            target.setAccessible(true);
            target.invoke(ability, "RewardedVideoAdOnClose", id == null ? "" : id, data);
            log("game auto reward fired id=" + id);
            bump("game");
        } catch (Throwable t) {
            log("game auto reward failed: " + t);
        }
    }

    /**
     * 小程序/短剧的激励广告入口：BWARewardHelper.d(activity, ...) 等
     * 激进模式：拦截调用 → 从参数里找 RewardAdListener 直接发奖 → 自动关闭广告页
     */
    private static void hookMiniProgramAd(final Class<?> helper) {
        String[] names = {"d", "n", "o"};
        int hooked = 0;
        for (final Method mth : helper.getDeclaredMethods()) {
            final String nm = mth.getName();
            boolean want = false;
            for (String n : names) if (n.equals(nm)) { want = true; break; }
            if (!want) continue;
            try {
                XposedBridge.hookMethod(mth, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        int argc = (p.args == null) ? 0 : p.args.length;
                        log("mini call: " + nm + " argc=" + argc);
                        if (!autoReward) return;
                        Object listener = null;
                        if (p.args != null) {
                            for (Object o : p.args) {
                                Object l = findListener(o);
                                if (l != null) { listener = l; break; }
                            }
                        }
                        if (listener == null) listener = findListener(p.thisObject);
                        if (listener == null) {
                            log("mini: listener not found in args");
                            return;
                        }
                        log("mini: reward via " + listener.getClass().getName());
                        fireReward(listener, "mini");
                        // 延迟关闭广告页（不立刻 setResult，避免打断调用链）
                        new android.os.Handler(android.os.Looper.getMainLooper())
                                .postDelayed(new Runnable() {
                                    public void run() { closeAdActivities(); }
                                }, delayMs);
                    }
                });
                hooked++;
            } catch (Throwable ignored) {
            }
        }
        log("mini ad hooks installed: " + hooked + " 个方法");
    }

    /**
     * 监测激励广告页的显示，然后用广告控制器 IRewardAdDisplay.close() 正常关闭它。
     * 这样 SDK 会走自己的关闭回调 → onAdDontReward → 被我们翻成 onAdReward → 页面解锁。
     */
    private static void hookAdActivityLifecycle() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    final Object act = p.thisObject;
                    if (act == null) return;
                    String n = act.getClass().getName();
                    if (!n.contains("RewardAd") && !n.contains("ad.reward")) return;
                    log("ad activity resumed: " + n);
                    if (!autoReward) return;   // 激进模式即包含自动关闭
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(new Runnable() {
                                public void run() { closeViaController(act); }
                            }, delayMs + 600);
                }
            });
            log("ad activity lifecycle hook ok");
        } catch (Throwable t) {
            log("ad activity lifecycle hook failed: " + t);
        }
    }

    /** 调广告控制器 close()（正规关闭路径），失败退回 finish() */
    private static void closeViaController(final Object act) {
        try {
            long since = System.currentTimeMillis() - sDisplayedAt;
            if (sDisplayedAt == 0L || since > 6000L) {
                // 广告还没确认展示（或展示记录太旧），先别关，避免 SDK 判定异常导致后续请求失败
                int attempt = ++sCloseAttempt;
                if (attempt <= 3) {
                    log("close postponed (ad not displayed yet), attempt " + attempt);
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(new Runnable() {
                                public void run() { closeViaController(act); }
                            }, 1500);
                } else {
                    log("close skipped: 广告一直未展示，保持页面让用户手动处理");
                    sCloseAttempt = 0;
                }
                return;
            }
            sCloseAttempt = 0;
            Object ctrl = findAdController(act);
            if (ctrl == null) {
                log("ad controller not found, fallback finish()");
                if (act instanceof Activity) ((Activity) act).finish();
                return;
            }
            Method m = null;
            for (String name : new String[]{"close", "closeFromSwipe"}) {
                try { m = ctrl.getClass().getMethod(name); break; } catch (Throwable ignored) { }
            }
            if (m == null) {
                log("ad controller has no close(), fallback finish()");
                if (act instanceof Activity) ((Activity) act).finish();
                return;
            }
            m.setAccessible(true);
            m.invoke(ctrl);
            log("ad controller " + m.getName() + "() invoked: " + ctrl.getClass().getName());
        } catch (Throwable t) {
            log("closeViaController failed: " + t);
            try { if (act instanceof Activity) ((Activity) act).finish(); } catch (Throwable ignored) { }
        }
    }

    /** 在 Activity 及其父类里找广告控制器（IRewardAdDisplay 实现） */
    private static Object findAdController(Object act) {
        Class<?> c = act.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                String tn = f.getType().getName();
                boolean looksCtrl = tn.contains("IRewardAdDisplay") || tn.contains("RewardAdDisplay")
                        || tn.contains("reward") || tn.contains("Reward");
                if (!looksCtrl) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(act);
                    if (v == null) continue;
                    log("field candidate: " + f.getName() + ":" + tn + " -> " + v.getClass().getName());
                    for (Method mm : v.getClass().getMethods()) {
                        if (mm.getName().equals("close") || mm.getName().equals("closeFromSwipe")) {
                            return v;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static void hookClassLoader() {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                Object r = p.getResult();
                if (!(r instanceof Class)) return;
                Class<?> c = (Class<?>) r;
                try {
                    if (c.isInterface()) return;
                    // 奖励监听器实现类 → 保守/提前发奖
                    if (sListenerIface != null && !sListenerIface.equals(c)
                            && sListenerIface.isAssignableFrom(c)) {
                        hookImpl(c);
                    }
                    // IRewardAd 实现类 → 激进模式在这里拦截 show()
                    if (sRewardAdIface != null && !sRewardAdIface.equals(c)
                            && sRewardAdIface.isAssignableFrom(c)) {
                        hookRewardAd(c);
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        try {
            XposedHelpers.findAndHookMethod(ClassLoader.class, "loadClass", String.class, boolean.class, cb);
        } catch (Throwable t) {
            log("hook loadClass(2) failed: " + t);
        }
        try {
            XposedHelpers.findAndHookMethod(ClassLoader.class, "loadClass", String.class, cb);
        } catch (Throwable t) {
            log("hook loadClass(1) failed: " + t);
        }
    }

    private static synchronized void hookImpl(final Class<?> cls) {
        String name = cls.getName();
        if (sHooked.contains(name)) return;
        sHooked.add(name);
        log("discovered impl: " + name);

        try {
            XposedBridge.hookAllMethods(cls, "onAdDontReward", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    Object[] a = p.args;
                    Object info = (a != null && a.length >= 4) ? a[3] : null;
                    int dur = (a != null && a.length >= 1 && a[0] instanceof Integer) ? (Integer) a[0] : 0;
                    int prog = (a != null && a.length >= 2 && a[1] instanceof Integer) ? (Integer) a[1] : 0;
                    log("onAdDontReward -> reward (" + p.thisObject.getClass().getName() + ")");
                    bump("reward");
                    invoke(p.thisObject, "onAdReward", 3, new Object[]{dur, prog, info});
                    p.setResult(null);
                }
            });
        } catch (Throwable t) {
            log("hook onAdDontReward failed: " + t);
        }

        // ① 构造器兜底（实例在 hook 之后创建时有效）
        {
            try {
                XposedBridge.hookAllConstructors(cls, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(final MethodHookParam p) {
                        final Object inst = p.thisObject;
                        if (inst == null) return;
                        // 只记录，不注入：广告还没展示就回 onAdClosed 会让 SDK 取消加载
                        log("listener created: " + inst.getClass().getName());
                    }
                });
            } catch (Throwable t) {
                log("hook ctor failed: " + t);
            }

            // ①.5 记录"广告已展示"，用于判断什么时候可以安全关闭
            for (String dn : new String[]{"onAdDisplayed", "onAdDisplay"}) {
                try {
                    XposedBridge.hookAllMethods(cls, dn, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            sDisplayedAt = System.currentTimeMillis();
                            log("ad displayed -> 可安全关闭");
                        }
                    });
                } catch (Throwable ignored) {
                }
            }

            // ② 关键：实例早就创建好时，靠回调首次触发来发奖
            hookEarlyTrigger(cls);
        }
    }

    /**
     * 给监听器实现类挂"首个回调就发奖"的钩子。
     * 解决：实例在模块加载前就创建、构造器钩子永远不触发的问题。
     */
    private static void hookEarlyTrigger(Class<?> cls) {
        String[] triggers = {
                "onAdShow", "onAdShown", "onAdLoaded", "onAdLoadSuccess",
                "onAdPresent", "onAdPlayStart", "onAdStart", "onAdDisplay",
        };
        int hooked = 0;
        for (String t : triggers) {
            try {
                XposedBridge.hookAllMethods(cls, t, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        Object inst = p.thisObject;
                        if (inst == null) return;
                        scheduleReward(inst, 0, "early:" + p.method.getName());
                    }
                });
                hooked++;
            } catch (Throwable ignored) {
            }
        }
        log("aggressive: early-trigger hooks on " + cls.getSimpleName() + " (" + hooked + " 个回调)");
    }

    /**
     * IRewardAd 实现类：拦截 show()，直接把奖发了，并把结果伪造成"已展示"，
     * 让调用方以为广告播完了。
     */
    private static synchronized void hookRewardAd(final Class<?> cls) {
        String name = cls.getName();
        if (sAdHooked.contains(name)) return;
        sAdHooked.add(name);
        log("discovered IRewardAd impl: " + name);

        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!autoReward) return;
                Object inst = p.thisObject;
                Object listener = findListener(inst);
                log("aggressive: show() intercepted -> " + (listener == null ? "no listener" : listener.getClass().getName()));
                if (listener != null) {
                    fireReward(listener, "show-intercept");
                }
                // 让调用方以为成功展示（不真正播放广告）
                try {
                    Class<?> rt = returnType(p);
                    if (rt == boolean.class || rt == Boolean.class) {
                        p.setResult(Boolean.TRUE);
                    } else if (rt == void.class) {
                        p.setResult(null);
                    }
                } catch (Throwable ignored) {
                }
                if (autoClose) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                        public void run() { closeAdActivities(); }
                    }, delayMs + 300);
                }
            }
        };

        int n = 0;
        for (Method m : cls.getDeclaredMethods()) {
            String mn = m.getName();
            if (!mn.equals("show") && !mn.equals("a") && !mn.equals("b")) continue;
            if (m.getParameterTypes().length > 3) continue;
            try {
                XposedBridge.hookMethod(m, cb);
                n++;
            } catch (Throwable ignored) {
            }
        }
        log("aggressive: IRewardAd.show hooked (" + n + " 个重载) on " + cls.getSimpleName());
    }

    /** 从任意对象里找出实现了 RewardAdListener 的字段值 */
    private static Object findListener(Object holder) {
        if (holder == null || sListenerIface == null) return null;
        if (sListenerIface.isInstance(holder)) return holder;
        Class<?> c = holder.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(holder);
                    if (v != null && sListenerIface.isInstance(v)) return v;
                } catch (Throwable ignored) {
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    /** 延迟发奖（同一实例只发一次） */
    private static void scheduleReward(final Object inst, int delay, final String why) {
        if (inst == null || !autoReward) return;
        final int key = System.identityHashCode(inst);
        if (sFired.contains(key)) return;
        sFired.add(key);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                fireReward(inst, why);
            }
        }, delay);
    }

    /** 真正触发 onAdReward */
    private static void fireReward(Object inst, String why) {
        if (inst == null || !autoReward) return;
        int key = System.identityHashCode(inst);
        try {
            Object info = buildInfo();
            // ① 发奖
            invoke(inst, "onAdReward", 3, new Object[]{30, 100, info});
            log("auto reward fired [" + why + "] " + inst.getClass().getName() + " #" + key);
            bump("reward");
            // ② 关闭回调：页面靠 onAdClosed 撤掉"广告加载中"浮层
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    try {
                        invoke(inst, "onAdClosed", 1, new Object[]{buildInfo()});
                        log("auto close fired [onAdClosed] " + inst.getClass().getName());
                    } catch (Throwable t) {
                        log("onAdClosed failed: " + t);
                    }
                }
            }, 300);
        } catch (Throwable t) {
            log("auto reward failed [" + why + "]: " + t);
        }
    }

    // ---------------- 辅助 ----------------

    private static Class<?> returnType(XC_MethodHook.MethodHookParam p) {
        try {
            return (p.method instanceof Method) ? ((Method) p.method).getReturnType() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object buildInfo() {
        try {
            Class<?> c = XposedHelpers.findClass(CLS_INFO, sCl);
            if (c == null) return null;
            for (Constructor<?> ct : c.getDeclaredConstructors()) {
                Class<?>[] t = ct.getParameterTypes();
                if (t.length == 7 && t[0] == long.class && t[1] == int.class && t[2] == String.class
                        && t[3] == int.class && t[4] == String.class
                        && t[5] == boolean.class && t[6] == boolean.class) {
                    ct.setAccessible(true);
                    return ct.newInstance(0L, 0, "", 0, "", true, true);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void closeAdActivities() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentActivityThread");
            cur.setAccessible(true);
            Object thread = cur.invoke(null);
            Field f = at.getDeclaredField("mActivities");
            f.setAccessible(true);
            Map<?, ?> acts = (Map<?, ?>) f.get(thread);
            if (acts == null) return;
            for (Object rec : new java.util.ArrayList<Object>(acts.values())) {
                try {
                    Field af = rec.getClass().getDeclaredField("activity");
                    af.setAccessible(true);
                    Object act = af.get(rec);
                    if (!(act instanceof Activity)) continue;
                    String n = act.getClass().getName();
                    if (n.contains("RewardAd") || n.contains("Rewarded") || n.contains("reward")
                            || n.contains("ad.reward") || n.contains("AdWeb") || n.contains("AdActivity")) {
                        log("finish ad activity: " + n);
                        ((Activity) act).finish();
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            log("closeAdActivities failed: " + t);
        }
    }

    private static void invoke(Object target, String name, int argc, Object[] args) {
        try {
            for (Method m : target.getClass().getMethods()) {
                if (!m.getName().equals(name) || m.getParameterTypes().length != argc) continue;
                m.setAccessible(true);
                m.invoke(target, args);
                return;
            }
            for (Method m : target.getClass().getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.getParameterTypes().length != argc) continue;
                m.setAccessible(true);
                m.invoke(target, args);
                return;
            }
            log("method not found: " + name);
        } catch (Throwable t) {
            log("invoke " + name + " failed: " + t);
        }
    }

    // ---------------- 配置与日志 ----------------

    /** 从模块的 ContentProvider 读取配置（无需 root，B站 进程直接查） */
    private static String readConfFromProvider() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method cur = at.getDeclaredMethod("currentApplication");
            cur.setAccessible(true);
            Object app = cur.invoke(null);
            if (!(app instanceof Context)) return null;
            android.net.Uri uri = android.net.Uri.parse(
                    "content://io.github.yumiao_dev.toybypass.config/conf");
            android.database.Cursor c = ((Context) app).getContentResolver()
                    .query(uri, null, null, null, null);
            if (c == null) return null;
            String text = null;
            if (c.moveToFirst()) text = c.getString(0);
            c.close();
            return text;
        } catch (Throwable t) {
            log("provider read failed: " + t);
            return null;
        }
    }

    private static void parseConf(String content) {
        if (content == null) return;
        for (String line : content.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            boolean on = v.equals("1") || v.equalsIgnoreCase("true");
            if (k.equals("auto_reward")) autoReward = on;
            else if (k.equals("auto_close")) autoClose = on;
            else if (k.equals("log_file")) logFile = on;
            else if (k.equals("splash_skip")) splashSkip = on;
            else if (k.equals("delay_ms")) {
                try { delayMs = Integer.parseInt(v); } catch (Throwable ignored) { }
            }
        }
    }

    /** 读 B站 自己的外部目录（/sdcard/Android/data/tv.danmaku.bili/files/bili_unlockad.conf） */
    private static String readConfFromExternal() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentApplication");
            cur.setAccessible(true);
            Object app = cur.invoke(null);
            if (!(app instanceof Context)) return null;
            Context ctx = (Context) app;
            java.util.List<File> dirs = new java.util.ArrayList<File>();
            try {
                File[] md = ctx.getExternalMediaDirs();
                if (md != null) for (File d : md) if (d != null) dirs.add(d);
            } catch (Throwable ignored) {
            }
            dirs.add(new File("/storage/emulated/0/Android/media/tv.danmaku.bili"));
            dirs.add(new File("/sdcard/Android/media/tv.danmaku.bili"));
            File ext = ctx.getExternalFilesDir(null);
            if (ext != null) dirs.add(ext);

            File f = null;
            for (File d : dirs) {
                File cand = new File(d, "bili_unlockad.conf");
                boolean ok = false;
                try { ok = cand.exists() && cand.canRead(); } catch (Throwable ignored) { }
                log("config candidate: " + cand.getAbsolutePath() + " -> " + ok);
                if (ok && f == null) f = cand;
            }
            if (f == null) return null;
            sConfFile = f;
            log("config file: " + f.getAbsolutePath());
            BufferedReader r = new BufferedReader(new FileReader(f));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 优先读 B 站进程自己的本地配置（B 站内设置页写的那份，不依赖模块 App 存活） */
    private static boolean readLocalAdConfig() {
        try {
            android.content.SharedPreferences sp = ToyHook.biliPrefs();
            if (sp == null || !sp.contains("updated_at")) return false;
            autoReward = sp.getBoolean("ad_auto_reward", true);
            autoClose = sp.getBoolean("ad_auto_close", true);
            splashSkip = sp.getBoolean("ad_splash_skip", true);
            logFile = sp.getBoolean("ad_log_file", false);
            delayMs = 2000;
            log("config from local: auto_reward=" + autoReward + " auto_close=" + autoClose
                    + " splash_skip=" + splashSkip + " log_file=" + logFile);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void loadConfig() {
        // ⓪ B 站本地配置（B 站内设置页直接写入，不依赖模块 App 后台存活）
        if (readLocalAdConfig()) return;
        // ① B站 外部目录（模块 App 写的，最优先，无需 root）
        String fromExternal = readConfFromExternal();
        if (fromExternal != null && !fromExternal.trim().isEmpty()) {
            parseConf(fromExternal);
            log("config from external: " + fromExternal.replace("\n", " | "));
            return;
        }
        // ② ContentProvider（受包可见性限制，多数机型会失败）
        String fromProvider = readConfFromProvider();
        if (fromProvider != null && !fromProvider.trim().isEmpty()) {
            parseConf(fromProvider);
            log("config from provider: " + fromProvider.replace("\n", " | "));
            return;
        }
        log("config: external/provider 均不可用，回退 /data/local/tmp");
        File f = new File(CONF);
        if (!f.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                boolean on = v.equals("1") || v.equalsIgnoreCase("true");
                if (k.equals("auto_reward")) autoReward = on;
                else if (k.equals("auto_close")) autoClose = on;
                else if (k.equals("log_file")) logFile = on;
                else if (k.equals("splash_skip")) splashSkip = on;
                else if (k.equals("delay_ms")) {
                    try { delayMs = Integer.parseInt(v); } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) { }
        }
    }

    private static void log(String msg) {
        XposedBridge.log(TAG + msg);
        if (!logFile) return;
        String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss").format(new java.util.Date())
                + "  " + msg + "\n";
        try {
            if (sLogFile == null) {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Method cur = at.getDeclaredMethod("currentApplication");
                cur.setAccessible(true);
                Object appObj = cur.invoke(null);
                if (!(appObj instanceof Context)) {
                    // 早期拿不到 Application，先缓存，等能写文件时再补
                    if (sPending.size() < 200) sPending.add(line);
                    return;
                }
                sLogFile = new File(((Context) appObj).getFilesDir(), "bili_unlockad.log");
                // 把之前缓存的早期日志补写进去
                if (!sPending.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (String p : sPending) sb.append(p);
                    sPending.clear();
                    FileWriter fw = new FileWriter(sLogFile, true);
                    fw.write(sb.toString());
                    fw.close();
                }
            }
            FileWriter w = new FileWriter(sLogFile, true);
            w.write(line);
            w.close();
        } catch (Throwable ignored) {
            if (sPending.size() < 200) sPending.add(line);
        }
        mirrorLog(line);
    }

    /** 写心跳文件：让模块 App 能判断"模块有没有真的在跑" */
    private static void writeHeartbeat(String why) {
        try {
            File dir = (sConfFile != null) ? sConfFile.getParentFile()
                    : new File("/storage/emulated/0/Android/media/tv.danmaku.bili");
            File f = new File(dir, "bili_unlockad_heartbeat.conf");
            FileWriter w = new FileWriter(f, false);
            w.write("ts=" + System.currentTimeMillis() + "\n");
            w.write("mode=" + (autoReward ? "aggressive" : "conservative") + "\n");
            w.write("auto_close=" + (autoClose ? 1 : 0) + "\n");
            w.write("delay=" + delayMs + "\n");
            w.write("pid=" + android.os.Process.myPid() + "\n");
            w.write("why=" + why + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }

    /** 把日志镜像到 B站 media 目录，模块 App 有"所有文件访问"就能读 */
    private static void mirrorLog(String line) {
        try {
            if (sMirror == null) {
                File dir = (sConfFile != null) ? sConfFile.getParentFile()
                        : new File("/storage/emulated/0/Android/media/tv.danmaku.bili");
                sMirror = new File(dir, "bili_unlockad_run.log");
            }
            if (sMirror.length() > 200 * 1024) {
                // 超 200KB 保留后半段
                java.io.RandomAccessFile raf = new java.io.RandomAccessFile(sMirror, "rw");
                long keep = Math.max(0, raf.length() - 100 * 1024);
                raf.seek(keep);
                byte[] buf = new byte[(int) (raf.length() - keep)];
                raf.readFully(buf);
                raf.setLength(0);
                raf.write(buf);
                raf.close();
            }
            FileWriter w = new FileWriter(sMirror, true);
            w.write(line);
            w.close();
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 统计上报（无需 root） ----------------

    private static volatile int cSplash = 0, cReward = 0, cGame = 0;
    private static long lastPush = 0L;

    private static void bump(String kind) {
        if ("splash".equals(kind)) cSplash++;
        else if ("reward".equals(kind)) cReward++;
        else if ("game".equals(kind)) cGame++;
        long now = System.currentTimeMillis();
        if (now - lastPush < 1500) return;
        lastPush = now;
        pushStats();
    }

    /** 把计数写到 B站 media 目录的文件里（模块 App 有"所有文件访问"权限即可读，不需要 root） */
    private static void pushStats() {
        try {
            File dir = (sConfFile != null) ? sConfFile.getParentFile()
                    : new File("/storage/emulated/0/Android/media/tv.danmaku.bili");
            File f = new File(dir, "bili_stats.conf");
            FileWriter w = new FileWriter(f, false);
            w.write("splash=" + cSplash + "\n");
            w.write("reward=" + cReward + "\n");
            w.write("game=" + cGame + "\n");
            w.write("total=" + (cSplash + cReward + cGame) + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
        // 旧模块的 stats provider 已移除
    }

    private static void pushStatsToProvider() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentApplication");
            cur.setAccessible(true);
            Object app = cur.invoke(null);
            if (!(app instanceof Context)) return;
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put("splash", cSplash);
            cv.put("reward", cReward);
            cv.put("game", cGame);
            cv.put("total", cSplash + cReward + cGame);
            cv.put("ts", (int) (System.currentTimeMillis() / 1000L));
            ((Context) app).getContentResolver().insert(
                    android.net.Uri.parse("content://io.github.alei2020.biliadskip.config/stats"), cv);
        } catch (Throwable ignored) {
        }
    }
}
