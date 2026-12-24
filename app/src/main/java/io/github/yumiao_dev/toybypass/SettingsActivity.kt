package io.github.yumiao_dev.toybypass

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

enum class Screen { HOME, TOY, SCRIPTS, SCRIPT_EDIT, AD, ABOUT }

data class UserScript(
    var name: String = "",
    var match: String = "*",
    var code: String = "",
    var enabled: Boolean = true
)

object Prefs {
    const val NAME = "toy_cfg"
    fun get(ctx: Context): SharedPreferences = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun loadScripts(sp: SharedPreferences): MutableList<UserScript> {
        val out = mutableListOf<UserScript>()
        val raw = sp.getString("scripts_json", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    UserScript(
                        name = o.optString("name", "未命名"),
                        match = o.optString("match", "*"),
                        code = o.optString("code", ""),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun saveScripts(sp: SharedPreferences, list: List<UserScript>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(JSONObject().apply {
                put("name", s.name)
                put("match", s.match)
                put("code", s.code)
                put("enabled", s.enabled)
            })
        }
        sp.edit().putString("scripts_json", arr.toString()).apply()
    }

    fun isActive(sp: SharedPreferences): Boolean {
        val last = sp.getLong("last_ping", 0L)
        return System.currentTimeMillis() - last < 300_000L
    }
}

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = if (intent?.getStringExtra("page") == "home") Screen.HOME else Screen.ABOUT
        setContent {
            val controller = remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller = controller) {
                AppRoot(initial)
            }
        }
    }
}

@Composable
fun AppRoot(initial: Screen = Screen.HOME) {
    val ctx = LocalContext.current
    val sp = remember { Prefs.get(ctx) }
    var screen by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf<UserScript?>(null) }
    var editingIndex by remember { mutableStateOf(-1) }

    BackHandler(enabled = screen != Screen.HOME) {
        screen = if (screen == Screen.SCRIPT_EDIT) Screen.SCRIPTS else Screen.HOME
    }

    when (screen) {
        Screen.HOME -> HomeScreen(sp) { target ->
            if (target == Screen.SCRIPT_EDIT) {
                editing = UserScript()
                editingIndex = -1
            }
            screen = target
        }
        Screen.TOY -> ToyScreen(sp) { screen = Screen.HOME }
        Screen.SCRIPTS -> ScriptsScreen(
            sp = sp,
            onBack = { screen = Screen.HOME },
            onEdit = { idx, s ->
                editingIndex = idx
                editing = s
                screen = Screen.SCRIPT_EDIT
            },
            onAdd = {
                editingIndex = -1
                editing = UserScript()
                screen = Screen.SCRIPT_EDIT
            }
        )
        Screen.SCRIPT_EDIT -> {
            val cur = editing ?: UserScript()
            ScriptEditScreen(
                initial = cur,
                onBack = { screen = Screen.SCRIPTS },
                onSave = { s ->
                    val list = Prefs.loadScripts(sp)
                    if (editingIndex in list.indices) list[editingIndex] = s else list.add(s)
                    Prefs.saveScripts(sp, list)
                    screen = Screen.SCRIPTS
                },
                onDelete = {
                    val list = Prefs.loadScripts(sp)
                    if (editingIndex in list.indices) list.removeAt(editingIndex)
                    Prefs.saveScripts(sp, list)
                    screen = Screen.SCRIPTS
                }
            )
        }
        Screen.AD -> AdScreen(sp) { screen = Screen.HOME }
        Screen.ABOUT -> AboutScreen(sp) { screen = Screen.HOME }
    }
}

@Composable
private fun ScreenScaffold(title: String, content: @Composable () -> Unit) {
    Scaffold(topBar = { SmallTopAppBar(title = title) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(8.dp))
            content()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HomeScreen(sp: SharedPreferences, go: (Screen) -> Unit) {
    var active by remember { mutableStateOf(Prefs.isActive(sp)) }
    LaunchedEffect(Unit) {
        while (true) {
            active = Prefs.isActive(sp)
            kotlinx.coroutines.delay(2000)
        }
    }
    ScreenScaffold("BiliToyBypass") {
        Card {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = if (active) "已激活" else "未激活",
                    style = MiuixTheme.textStyles.title1,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (active) "模块已在哔哩哔哩中生效，可在 B 站「设置」里找到「模块设置」入口。"
                    else "未检测到模块在哔哩哔哩中运行。请在 LSPosed 中启用模块、勾选「哔哩哔哩」作用域，然后强行停止 B 站并重新打开。",
                    style = MiuixTheme.textStyles.body2
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        SmallTitle(text = "功能")
        Card {
            Column {
                BasicComponent(
                    title = "Toy 三连伪造",
                    summary = "绕过 Toy 的关注 / 点赞 / 投币 / 收藏校验",
                    onClick = { go(Screen.TOY) }
                )
                BasicComponent(
                    title = "脚本注入",
                    summary = "eruda 调试开关 + 自定义用户脚本",
                    onClick = { go(Screen.SCRIPTS) }
                )
                BasicComponent(
                    title = "跳广告",
                    summary = "开屏 / 激励视频 / 小游戏广告（B站）",
                    onClick = { go(Screen.AD) }
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        SmallTitle(text = "其他")
        Card {
            BasicComponent(
                title = "关于",
                summary = "版本信息与开源项目",
                onClick = { go(Screen.ABOUT) }
            )
        }
    }
}

@Composable
private fun ToggleRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.main)
            Spacer(Modifier.height(2.dp))
            Text(summary, style = MiuixTheme.textStyles.body2)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ToyScreen(sp: SharedPreferences, onBack: () -> Unit) {
    var enabled by remember { mutableStateOf(sp.getBoolean("enabled", true)) }
    var follow by remember { mutableStateOf(sp.getBoolean("follow", true)) }
    var like by remember { mutableStateOf(sp.getBoolean("like", true)) }
    var coin by remember { mutableStateOf(sp.getBoolean("coin", true)) }
    var fav by remember { mutableStateOf(sp.getBoolean("fav", true)) }
    var charge by remember { mutableStateOf(sp.getBoolean("charge", false)) }

    fun put(k: String, v: Boolean) {
        sp.edit().putBoolean(k, v).apply()
    }

    ScreenScaffold("Toy 三连伪造") {
        Card {
            Column {
                ToggleRow("总开关", "关闭后所有伪造都不生效", enabled) { enabled = it; put("enabled", it) }
                ToggleRow("伪造「关注作者」", "isFollowing = true", follow) { follow = it; put("follow", it) }
                ToggleRow("伪造「点赞」", "liked = true", like) { like = it; put("like", it) }
                ToggleRow("伪造「投币」", "coinCount = 2（满足 ×2 要求）", coin) { coin = it; put("coin", it) }
                ToggleRow("伪造「收藏」", "favorited = true", fav) { fav = it; put("fav", it) }
                ToggleRow("伪造「包月充电」", "isCharging = true（默认关闭）", charge) { charge = it; put("charge", it) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "只影响页面内的判断，不会真的点赞 / 投币 / 收藏 / 关注。修改后重新打开 Toy 页面生效。",
            style = MiuixTheme.textStyles.body2
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = onBack) { Text("返回") }
    }
}

@Composable
private fun ScriptsScreen(
    sp: SharedPreferences,
    onBack: () -> Unit,
    onEdit: (Int, UserScript) -> Unit,
    onAdd: () -> Unit
) {
    var eruda by remember { mutableStateOf(sp.getBoolean("eruda", false)) }
    var scripts by remember { mutableStateOf(Prefs.loadScripts(sp)) }

    ScreenScaffold("脚本注入") {
        Card {
            ToggleRow("eruda 网页调试", "在页面里注入 eruda 控制台", eruda) {
                eruda = it
                sp.edit().putBoolean("eruda", it).apply()
            }
        }
        Spacer(Modifier.height(12.dp))
        SmallTitle(text = "用户脚本")
        Card {
            Column {
                if (scripts.isEmpty()) {
                    Text(
                        "还没有脚本，点下面的「添加脚本」写一个。",
                        style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.padding(16.dp)
                    )
                }
                scripts.forEachIndexed { idx, s ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            BasicComponent(
                                title = s.name,
                                summary = s.match,
                                onClick = { onEdit(idx, s) }
                            )
                        }
                        Switch(checked = s.enabled, onCheckedChange = { v ->
                            s.enabled = v
                            Prefs.saveScripts(sp, scripts)
                            scripts = Prefs.loadScripts(sp)
                        })
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = onAdd) { Text("添加脚本") }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onBack) { Text("返回") }
    }
}

@Composable
private fun ScriptEditScreen(
    initial: UserScript,
    onBack: () -> Unit,
    onSave: (UserScript) -> Unit,
    onDelete: () -> Unit
) {
    val nameState = rememberTextFieldState(initial.name)
    val matchState = rememberTextFieldState(initial.match)
    val codeState = rememberTextFieldState(initial.code)

    ScreenScaffold("编辑脚本") {
        TextField(state = nameState, label = "名称")
        Spacer(Modifier.height(8.dp))
        TextField(state = matchState, label = "匹配规则（域名或 * 通配）")
        Spacer(Modifier.height(8.dp))
        TextField(state = codeState, label = "JavaScript 代码")
        Spacer(Modifier.height(6.dp))
        Text(
            "匹配规则支持 * 通配，例如 *://*.bilibili.com/* 或 *toy*。",
            style = MiuixTheme.textStyles.body2
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = {
            onSave(
                UserScript(
                    name = nameState.text.toString().ifBlank { "未命名" },
                    match = matchState.text.toString().ifBlank { "*" },
                    code = codeState.text.toString(),
                    enabled = initial.enabled
                )
            )
        }) { Text("保存") }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDelete) { Text("删除") }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onBack) { Text("返回") }
    }
}

@Composable
private fun AdScreen(sp: SharedPreferences, onBack: () -> Unit) {
    var reward by remember { mutableStateOf(sp.getBoolean("ad_auto_reward", true)) }
    var close by remember { mutableStateOf(sp.getBoolean("ad_auto_close", true)) }
    var splash by remember { mutableStateOf(sp.getBoolean("ad_splash_skip", true)) }
    var log by remember { mutableStateOf(sp.getBoolean("ad_log_file", false)) }

    ScreenScaffold("跳广告") {
        Card {
            Column {
                ToggleRow("激励视频跳过", "点开即退也能拿奖励", reward) {
                    reward = it; sp.edit().putBoolean("ad_auto_reward", it).apply()
                }
                ToggleRow("自动关闭广告", "展示后自动关闭广告页", close) {
                    close = it; sp.edit().putBoolean("ad_auto_close", it).apply()
                }
                ToggleRow("跳过开屏广告", "拦截开屏广告", splash) {
                    splash = it; sp.edit().putBoolean("ad_splash_skip", it).apply()
                }
                ToggleRow("写入日志", "把调试日志写到外部目录", log) {
                    log = it; sp.edit().putBoolean("ad_log_file", it).apply()
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "基于 BiliAdSkip 的 B 站逻辑，适配 9.21.0（9210300），已去除微信相关部分。",
            style = MiuixTheme.textStyles.body2
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = onBack) { Text("返回") }
    }
}

@Composable
private fun AboutScreen(sp: SharedPreferences, onBack: () -> Unit) {
    var active by remember { mutableStateOf(Prefs.isActive(sp)) }
    LaunchedEffect(Unit) { active = Prefs.isActive(sp) }
    ScreenScaffold("关于") {
        Card {
            Column(Modifier.padding(16.dp)) {
                Text("BiliToyBypass", style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("版本 1.1.0", style = MiuixTheme.textStyles.body2)
                Spacer(Modifier.height(2.dp))
                Text(if (active) "状态：已激活" else "状态：未激活", style = MiuixTheme.textStyles.body2)
            }
        }
        Spacer(Modifier.height(12.dp))
        SmallTitle(text = "开源项目")
        Card {
            Column {
                BasicComponent(title = "Xposed API", summary = "de.robv.android.xposed:api — Apache-2.0")
                BasicComponent(title = "Miuix", summary = "top.yukonga.miuix.kmp — Apache-2.0")
                BasicComponent(title = "BiliAdSkip", summary = "alei2020/BiliAdSkip（B 站跳广告逻辑）— MIT")
                BasicComponent(title = "eruda", summary = "移动端网页调试面板 — MIT")
                BasicComponent(title = "Jetpack Compose / AndroidX", summary = "Android 官方 UI 与基础库 — Apache-2.0")
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "本项目仅供学习与技术交流，请勿用于商业用途。如有侵权或不当之处，请联系 birew83538@gmail.com。",
            style = MiuixTheme.textStyles.body2
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = onBack) { Text("返回") }
    }
}
