package io.github.yumiao_dev.toybypass;

import android.app.Activity;
import android.app.AndroidAppHelper;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 启动时自动检查更新。
 *
 * 源：GitHub 主仓库 Release、LSPosed 收录仓库 Release，以及各镜像上的 update.json：
 * jsDelivr、fastly.jsdelivr、gcore.jsdelivr、testingcf.jsdelivr、raw.githubusercontent、
 * gh-proxy、ghproxy.net、gitmirror、statically。
 *
 * 行为：
 *  - 模块本体（SettingsActivity）启动：后台查询所有源，取最高版本；有新版且没被忽略过才弹窗；
 *    点「关闭」后该版本不再提示，下个新版本仍会提示；无新版不弹任何东西。
 *  - 哔哩哔哩进程启动：静默查询并写诊断日志，不弹窗。
 */
public final class UpdateChecker {

    private static final String TAG = "[ToyBypass] ";
    private static final String UPDATE_PREFS = "toybypass_update";
    private static final String KEY_IGNORE = "ignore_version";

    /** 按指定顺序尝试；实际并发请求，取其中最高版本 */
    private static final String[] SOURCES = {
            "https://cdn.jsdelivr.net/gh/yumiao-dev/BiliToyBypass@main/update.json",
            "https://fastly.jsdelivr.net/gh/yumiao-dev/BiliToyBypass@main/update.json",
            "https://gcore.jsdelivr.net/gh/yumiao-dev/BiliToyBypass@main/update.json",
            "https://testingcf.jsdelivr.net/gh/yumiao-dev/BiliToyBypass@main/update.json",
            "https://raw.githubusercontent.com/yumiao-dev/BiliToyBypass/main/update.json",
            "https://gh-proxy.com/raw.githubusercontent.com/yumiao-dev/BiliToyBypass/main/update.json",
            "https://ghproxy.net/raw.githubusercontent.com/yumiao-dev/BiliToyBypass/main/update.json",
            "https://raw.gitmirror.com/yumiao-dev/BiliToyBypass/main/update.json",
            "https://cdn.statically.io/gh/yumiao-dev/BiliToyBypass/main/update.json",
            "https://api.github.com/repos/yumiao-dev/BiliToyBypass/releases/latest",
            "https://api.github.com/repos/Xposed-Modules-Repo/io.github.yumiao_dev.toybypass/releases/latest",
    };

    private static final Pattern VERSION_RE = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)*)");

    private UpdateChecker() {
    }

    static final class Latest {
        String version;
        String notes;
        String url;
        String page;

        String bestUrl() {
            if (url != null && url.startsWith("http")) return url;
            if (page != null && page.startsWith("http")) return page;
            return "https://github.com/yumiao-dev/BiliToyBypass/releases";
        }
    }

    // ---------------- 入口 ----------------

    /** 模块本体启动时调用：有新版才弹窗 */
    public static void checkAndPrompt(final Activity activity) {
        if (activity == null) return;
        final Context app = activity.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                final Latest latest = fetchLatest();
                if (latest == null) return;
                if (compareVersions(latest.version, ConfigProvider.VERSION) <= 0) return;
                SharedPreferences sp = app.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE);
                if (latest.version.equals(sp.getString(KEY_IGNORE, ""))) return;
                activity.runOnUiThread(() -> {
                    try {
                        if (activity.isFinishing()) return;
                        if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;
                        showDialog(activity, app, latest);
                    } catch (Throwable ignored) {
                    }
                });
            } catch (Throwable ignored) {
            }
        }, "toybypass-update");
        t.setDaemon(true);
        t.start();
    }

    /** 哔哩哔哩进程启动时调用：只静默验证并写日志，不弹窗 */
    public static void checkSilentInBili() {
        Thread t = new Thread(() -> {
            try {
                Latest latest = fetchLatest();
                if (latest == null) {
                    ToyHook.report("update check: no reachable source");
                    return;
                }
                int cmp = compareVersions(latest.version, ConfigProvider.VERSION);
                if (cmp > 0) {
                    ToyHook.report("update check: new version " + latest.version
                            + " (current " + ConfigProvider.VERSION + ") " + latest.bestUrl());
                } else {
                    ToyHook.report("update check: up to date " + ConfigProvider.VERSION);
                }
            } catch (Throwable t2) {
                ToyHook.report("update check error: " + t2);
            }
        }, "toybypass-update");
        t.setDaemon(true);
        t.start();
    }

    // ---------------- 弹窗 ----------------

    private static void showDialog(final Activity activity, final Context app, final Latest latest) {
        try {
            String notes = latest.notes == null ? "" : latest.notes.trim();
            if (notes.length() > 900) notes = notes.substring(0, 900) + "…";
            StringBuilder msg = new StringBuilder();
            msg.append("当前版本 ").append(ConfigProvider.VERSION)
                    .append("，最新版本 ").append(latest.version).append("\n");
            if (!notes.isEmpty()) msg.append("\n").append(notes).append("\n");
            msg.append("\n点「关闭」后不再提示此版本；下个新版本会再次提醒。\n\n下载地址：\n")
                    .append(latest.bestUrl());

            AlertDialog.Builder b = new AlertDialog.Builder(
                    activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
            b.setTitle("发现新版本 " + latest.version);
            b.setMessage(msg.toString());
            b.setPositiveButton("去下载", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openUrl(activity, latest.bestUrl());
                }
            });
            b.setNegativeButton("关闭", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    ignoreVersion(app, latest.version);
                }
            });
            b.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override
                public void onCancel(DialogInterface dialog) {
                    ignoreVersion(app, latest.version);
                }
            });
            b.show();
        } catch (Throwable ignored) {
        }
    }

    private static void ignoreVersion(Context app, String version) {
        try {
            app.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_IGNORE, version).apply();
        } catch (Throwable ignored) {
        }
    }

    private static void openUrl(Activity activity, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Throwable t) {
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("toybypass_update", url));
                Toast.makeText(activity, "没有可用浏览器，下载地址已复制", Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------- 网络 ----------------

    static Latest fetchLatest() {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(8, SOURCES.length));
        try {
            List<Callable<Latest>> tasks = new ArrayList<>();
            for (final String src : SOURCES) {
                tasks.add(new Callable<Latest>() {
                    @Override
                    public Latest call() {
                        return fetchOne(src);
                    }
                });
            }
            List<Future<Latest>> futures = pool.invokeAll(tasks, 5, TimeUnit.SECONDS);
            Latest best = null;
            for (Future<Latest> f : futures) {
                try {
                    if (f.isCancelled()) continue;
                    Latest l = f.get();
                    if (l == null || l.version == null) continue;
                    if (best == null || compareVersions(l.version, best.version) > 0) {
                        if (best != null) {
                            if (l.notes == null || l.notes.trim().isEmpty()) l.notes = best.notes;
                        }
                        best = l;
                    } else if (best.notes == null || best.notes.trim().isEmpty()) {
                        if (l.notes != null) best.notes = l.notes;
                    }
                } catch (Throwable ignored) {
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                pool.shutdownNow();
            } catch (Throwable ignored) {
            }
        }
    }

    private static Latest fetchOne(String src) {
        HttpURLConnection c = null;
        try {
            URL u = new URL(src);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(2800);
            c.setReadTimeout(3200);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "BiliToyBypass/" + ConfigProvider.VERSION);
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            c.setRequestProperty("Accept-Encoding", "identity");
            int code = c.getResponseCode();
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 300_000) break;
                bos.write(buf, 0, n);
            }
            in.close();
            String body = new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
            if (!body.startsWith("{")) return null;
            JSONObject o = new JSONObject(body);

            Latest l = new Latest();
            if (o.has("versionName")) {
                // update.json
                l.version = normalizeVersion(o.optString("versionName"));
                l.notes = o.optString("notes", "");
                l.url = o.optString("url", "");
                l.page = o.optString("page", "");
            } else if (o.has("tag_name")) {
                // GitHub Release API（主仓库 / LSPosed 收录仓库）
                String tag = o.optString("tag_name", "");
                String name = o.optString("name", "");
                l.notes = o.optString("body", "");
                l.page = o.optString("html_url", "");
                l.url = "";
                JSONArray assets = o.optJSONArray("assets");
                String assetVersion = null;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String an = a.optString("name", "");
                        if (!an.toLowerCase().contains(".apk")) continue;
                        if (l.url.isEmpty()) l.url = a.optString("browser_download_url", "");
                        if (assetVersion == null) assetVersion = extractVersion(an);
                    }
                }
                l.version = assetVersion != null ? assetVersion
                        : normalizeVersion(extractVersion(tag));
                if (l.version == null || l.version.isEmpty()) l.version = normalizeVersion(name);
            } else {
                return null;
            }
            if (!validVersion(l.version)) return null;
            if (l.url == null || l.url.isEmpty()) l.url = l.page;
            return l;
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ---------------- 版本号 ----------------

    private static String extractVersion(String s) {
        if (s == null) return null;
        Matcher m = VERSION_RE.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static String normalizeVersion(String s) {
        if (s == null) return null;
        String v = s.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        Matcher m = VERSION_RE.matcher(v);
        return m.find() ? m.group(1) : v;
    }

    private static boolean validVersion(String v) {
        return v != null && v.matches("\\d+(\\.\\d+){1,3}");
    }

    static int compareVersions(String a, String b) {
        if (a == null) return -1;
        if (b == null) return 1;
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        int len = Math.max(x.length, y.length);
        for (int i = 0; i < len; i++) {
            int xi = i < x.length ? parseIntSafe(x[i]) : 0;
            int yi = i < y.length ? parseIntSafe(y[i]) : 0;
            if (xi != yi) return xi > yi ? 1 : -1;
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }
}
