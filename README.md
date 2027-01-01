# BiliToyBypass

你受够了 B 站 Toy 的三连检查了吗？

关注、点赞、投币、收藏，四项缺一不可，少一项就不给解锁。这个 LSPosed 模块让你不用再为一个小玩具交出一枚硬币——装上之后，Toy 的检测直接放行，点一下「重新检测」就过了。

> 当前版本：**1.5.2**（versionCode 30）  
> 适配：仅哔哩哔哩手机版 `tv.danmaku.bili` 9.21.0（9210300）。其他版本、平板版、国际版 / 谷歌版均未适配，不保证可用；平板装移动版安装包即可。

## 功能

- **Toy 三连伪造**：拦截 Toy SDK 的 `getAuthorRelation` / `getVideoUserActions` / `getChargeUnlock` 及对应请求，可逐项开关关注 / 点赞 / 投币 / 收藏 / 充电，只注入 `/toy/` 页面
- **设置入口在 B 站里**：B 站「设置」中「账号资料」上方只有一个「模块设置」，点开直接在 B 站内弹出设置面板，不跳外部 App、不弹跨应用确认框
- **配置只在 B 站内**：所有功能开关、脚本与跳广告配置只在 B 站「模块设置」里保存和修改；模块本体只保留激活状态、借鉴的开源项目与日志入口
- **脚本注入**：内置 eruda 网页调试开关（多 CDN 回退）；支持新建、编辑、启用/禁用、删除用户脚本，支持导入 `.user.js`（自动解析 `@name` / `@match` / `@include`）与剪贴板粘贴；匹配规则支持多行与 `*` 通配；Toy 页面会同时注入到 iframe
- **跳广告**：移植自 BiliAdSkip 的 B 站逻辑（MIT 时期的 v2.5.21 及更早版本），支持激励视频跳过、自动关闭广告、开屏广告拦截、广告日志开关
- **自动检查更新**：模块本体启动与哔哩哔哩进程启动时自动查询 GitHub / LSPosed 仓库 Release 及多个镜像上的版本信息，有新版才在模块本体启动时弹窗；点「关闭」后该版本不再提示，无新版不弹任何东西
- **日志**：诊断日志支持开关、查看、刷新、复制、导出文件、清空
- **关于**：版本、激活状态、开源项目与免责声明

## 使用

1. 安装 Release 里的 APK
2. LSPosed 中启用模块，作用域勾选「哔哩哔哩」
3. 强行停止 B 站后重开
4. 进入 B 站「设置」→「账号资料」上方的「模块设置」，即可打开设置面板
5. Toy 页面点「重新检测」即可通过；脚本/调试开关修改后重新打开页面生效
6. 模块本体可从桌面图标打开，主页显示激活状态与借鉴的开源项目，底部可进入日志界面

### 脚本匹配规则

每行一条，支持 `*` 通配，例如：

```
*://*.bilibili.com/*
*://*.bilibilitoy.com/*
```

Toy 页面（iframe 内的 `bilibilitoy.com`）也会按规则注入，因此建议同时写这两条；规则为 `*` 时匹配所有页面。

## 版本迭代

### 1.5.2
- 修复土豆史诗等 Toy 点击「训练」后页面被重新加载的问题：移除 1.5.0 起对同源 `index.html` 强制 `cache: 'reload'` 的改写，改为拦截页面自己拉 `index.html` 的 fetch 响应，把注入的 `<script>` 片段剔除后再返回（既保证完整性哈希与原版一致，也不再触发额外请求/缓存重载）
- Toy 伪造方法改回挂在 `window.toy` 实例自身（不可枚举），不再改写 SDK 共享原型，避免影响 Toy SDK 其他实例
- 保留 1.5.0/1.5.1 的全部隐蔽注入能力

### 1.5.1
- 用户脚本（`.user.js`）注入也做隐蔽化：
  - 脚本运行在隐形沙箱里：`window` / `self` / `globalThis` 是代理对象，新增的全局变量与函数收进不可枚举 Symbol 存储，`Object.getOwnPropertyNames(window)`、`Object.keys(window)`、`for in` 都看不到；读取时脚本内部照常可用；改写原生属性（如 `window.fetch`）会同步登记 `toString` 伪装成 `[native code]`
  - 沙箱里的 `document.createElement('script')` + 插入 `head/body` 不再真正写入 DOM，改为读取 `src` / 内联文本后间接 eval 并触发 `onload` / `onerror`，避免被页面 `MutationObserver` / `document.scripts` 抓到
  - `var` / `function` 声明留在脚本函数作用域；`this` 指向沙箱代理，`document.querySelector` 等 DOM 调用保持原生可用
- eruda 初始化后从 `window` 删除全局 `eruda`，并把其改写的 `console.*` 登记为 native 源码；仍保留原本的调试面板
- 公共隐蔽层（`Function.prototype.toString` 伪装、隐藏状态）抽成独立前置脚本，即使只开脚本注入或 eruda 也会生效

### 1.5.0
- 注入隐蔽化，规避小游戏页面反作弊 / 完整性检测：
  - 注入的 `<script>` 执行第一行就把自身从 DOM 移除，页面扫描 `document.scripts` 或挂 MutationObserver 都看不到注入节点
  - 只在页面导航（iframe / 顶层文档）时改 HTML；页面自己 `fetch` / XHR 请求 `index.html` 时原样放行，注入响应加 `no-store` 防止被缓存；同时让页面以 `cache: 'force-cache'` 拉 index.html 时强制回源，拿到未修改的原版 HTML，SHA-256 完整性哈希能对上
  - 移除所有全局痕迹：不再使用 `window.__toyBypass` / `__tbS_*` / `__toyEruda`，状态改为不可枚举 Symbol；`window.toy` 赋值接管后立刻恢复普通数据属性描述符；伪造的 `fetch` 与 Toy 方法 `toString()` 伪装成 `[native code]`（`Function.prototype.toString.call` 同样有效）
  - `getAuthorVideos` 等伪造方法保持不可枚举；eruda 改为拉取脚本后间接 eval，不再向 `<head>` 插入 `<script>` 节点
  - 已针对「土豆史诗」`potatoepic` 的 `js/integrity.js`（扫描 `document.scripts` + 对 `index.html` / 脚本做 SHA-256 哈希，联机握手时上报）验证规避
- 代理抓取页面时转发原请求头（Accept / Accept-Language / Referer 等），与 WebView 直连返回内容保持一致

### 1.4.6
- 兼容「土豆史诗」`potatoepic` 这类走自建 RPC（iframe → 外层 toy-host → `api.bilibili.com`）的 Toy：其 `getVideoUserActions` 传的是 `videos: ["BV..."]` 字符串数组，伪造项现在支持字符串 / 数字形式的视频参数并回填 `bvid` / `aid`
- 该类 Toy 外层 host 用 `window.fetch` 调 `/x/toy/sdk/*`，模块注入同样覆盖外层页面，实测关注与三连接口返回伪造数据

### 1.4.5
- 细化免责声明：明确非官方、非商业，与哔哩哔哩、酷安及其关联公司无关联；写明仅在本机模拟互动状态与广告跳过、不改账号数据；提示账号封禁与平台规则风险、禁止商业售卖 / 付费代刷 / 批量操作；补充跳广告逻辑的上游许可说明与「按现状提供」条款
- 同一份免责声明同步到 README、B 站内「模块设置 → 关于」与模块本体主页

### 1.4.4
- 适配新 Toy（如「胡闹教室」`hunaojiaoshi`）：新增伪造 `getAuthorVideos` 与 `/x/toy/sdk/author/videos` 拦截，返回请求的视频属于当前作者，修复「视频与本作作者关系未确认」导致点赞 / 投币 / 收藏一直不通过的问题
- `isSupport` 同步放行 `getAuthorVideos`
- 配合 1.4.3 的 `getVideoUserActions` 修复，该类 Toy 的点赞 1/1、投币 2/2、收藏 1/1、关注 1/1 全部可过

### 1.4.3
- 修复部分新 Toy（如 `6jiNhcyxyDyyprt9`）三连校验提示「返回的视频不匹配，请重新校验」：`getVideoUserActions` 伪造项现在只回填请求里实际给出的 `bvid` / `aid`，请求只带 `bvid` 时不再伪造 `aid: 0`，也不再带空的 `ref.aid`
- 兼容该 Toy 对 `items[0]` 的严格校验（要求 `bvid` 与请求一致、`liked` / `favorited` 为布尔、`coinCount` 为整数）
- 不传任何标识的请求仍返回原有字段，旧 Toy 行为不变

### 1.4.2
- 新增启动自动检查更新：模块本体启动时并发查询 GitHub 主仓库 Release、LSPosed 收录仓库 Release，以及 jsDelivr / fastly / gcore / testingcf、raw.githubusercontent、gh-proxy、ghproxy.net、gitmirror、statically 镜像上的 `update.json`，取其中最高版本
- 有新版本才弹窗，弹窗可「去下载」或「关闭」；点「关闭」后该版本不再提示，下个新版本会再弹；无新版本不弹任何东西
- 哔哩哔哩进程启动时也会静默校验版本并写入诊断日志，不弹窗
- 仓库根目录新增 `update.json` 作为版本信息与下载地址清单，后续发版同步更新
- 模块 App 增加 `INTERNET` 权限

### 1.4.1
- 跟进 BiliAdSkip 上游更新（至 v2.5.34 / 2026-12-26）：核对确认 B 站（`tv.danmaku.bili`）相关 hook 逻辑自 v2.5.21 起没有变化，上游新改动集中在微信、抖音小游戏
- 同步上游许可证变更说明：BiliAdSkip 自 v2.5.28 之后改为非商用许可，本模块移植的是 MIT 时期的 B 站部分，同样仅限个人学习、禁止商用
- 修正 README 与设置页中过时的「模块 App 与 B 站内两套入口同步」描述

### 1.4.0
- 适配 2026-12 新一类 Toy（如「卡包修仙」`xyf7ne48CPsaEgBN`）：`window.toy` 一创建就立刻接管，不再等 250ms 轮询，页面首次查询即为伪造状态
- 伪造 `getAuthorRelation` 补充 `privilege_type` / `privilegeType` / `remain_days`，兼容按充电档位判断的 Toy
- 包月充电开关默认开启：18 元档 / 6 元档等 `getChargeUnlock(minPrice)` 判定直接解锁（仍可在 B 站模块设置里手动关闭）
- 验证：新 Toy 初始进入即显示「充电中 · 不限重数」、关注已关注、三连已达成、充电已解锁/已开通

### 1.3.3
- 模块本体改为单主页结构：顶部激活 / 未激活状态，中间列出借鉴的开源项目（Xposed API、BiliAdSkip、eruda），底部单独一个「日志」入口
- 点击「日志」进入日志界面，可刷新 / 复制 / 导出 / 清空，返回回到主页；不再使用标签页

### 1.3.2
- 模块本体大幅精简：只保留「日志」与「关于」两个标签页，移除 Toy 三连 / 脚本注入 / 跳广告全部开关与编辑器
- 所有功能配置只在哔哩哔哩内的「模块设置」中保存与修改；模块本体不再写入任何功能开关，避免两套入口不同步
- 本体日志读取 Provider 中的日志，清空日志时同时广播通知 B 站清空其本地日志；B 站写日志改为 commit 落盘

### 1.3.1
- 修复两边同时打开时界面不刷新：B 站内修改后广播通知模块 App 实时重载列表；模块 App 修改后广播通知 B 站实时刷新；B 站每次读取状态前先与 Provider 对齐一次
- 模块 App 增加动态广播接收器（仅设置页存在时注册），收到更新立即刷新脚本列表 / 开关

### 1.3.0
- 改为「写入即落盘」的双向同步：B 站内改开关 / 导入脚本时，同步写入 B 站本地配置并同步提交到 `ConfigProvider`（commit），划掉 B 站后直接打开模块 App 即可看到刚导入的脚本
- 模块 App 改配置同样同步提交到 `ConfigProvider`；B 站冷启动时在 `Application.onCreate` 就拉取最新配置，划掉模块 App 后直接打开 B 站也立即生效
- B 站内修改与模块 App 修改不再依赖对方进程挂在后台，也不再依赖异步推送或同步广播作为主通道

### 1.2.9
- 修复 B 站内修改开关 / 导入脚本后模块 App 看不到：B 站进程与模块 App 增加显式同步广播，模块 App 回到前台立即拉取 B 站本地配置并刷新，B 站内修改也会立即推回模块 App
- 模块 App 写入配置后同步通知 B 站进程，B 站内设置面板和注入配置即时更新
- 同步线程改为独立守护线程池，避免某次 Provider 调用卡住后续同步

### 1.2.8
- 不再依赖模块 App 后台存活：B 站进程本地保存一份完整配置，B 站内设置、脚本注入、跳广告只读写本地配置，模块 App 被清理/冻结时照常生效
- 模块 App 与 B 站配置通过 ContentProvider 按时间戳双向同步（开关、脚本、广告设置）；日志仍两边可见
- 修复模块 App 一被系统杀掉、B 站内就看不到也注入不了脚本的问题

### 1.2.7
- 修复 B 站内嵌设置页与模块 App 设置不同步：两处统一通过同一配置 Provider 读写，开关、脚本、日志完全一致
- 修复在 B 站内点「导入 .user.js」/ 导出日志没反应：文件选择结果回调改为所有 Activity 兜底（之前只监听 B 站设置页 Activity）
- B 站内设置面板切回前台时自动刷新状态与脚本列表；激活状态和版本号统一读取自配置文件

### 1.2.6
- 修复依赖 `toy.isSupport()` 探测的 Toy（如「珠峰模拟器：8848」）里关注 / 三连 / 包月充电核验不生效：伪造 `isSupport` 对 `getAuthorRelation`、`getVideoUserActions`、`getChargeUnlock` 返回 true

### 1.2.5
- 适配范围收紧：仅加载 `tv.danmaku.bili`（哔哩哔哩手机版 9.21.0），不再尝试 HD 平板版与国际版

### 1.2.4
- 关于页移除已不再使用的 Miuix、Jetpack Compose / AndroidX 开源项目条目

### 1.2.3
- 修复 eruda 网页调试不生效：原 jsdelivr / unpkg 地址已 404，改为 BootCDN、baomitu、jsdelivr 三路回退，并增加加载后轮询初始化

### 1.2.2
- 模块 App 与 B 站内设置统一为同一套内置 HTML 设置页，读写同一份配置，状态同步
- 模块 App 启动进入设置首页（不再直接进关于页），回到前台自动刷新状态
- 移除 Compose / Miuix 实现，APK 从 8.1MB 降到约 716KB
- 新增「关于」标签页（激活状态、版本、开源项目、免责声明）

### 1.2.1
- 修复设置入口每次切后台回来重复增加：递归查重不再依赖类名（B 站分组类为 `BLPreferenceCategory`）

### 1.2.0
- B 站内入口改为内嵌 WebView 设置面板，不再跳转外部 App，取消跨应用确认弹窗
- 入口移动到「账号资料」所在分组最上方
- 日志新增记录开关、清空、复制、导出
- 模块 App 启动进入设置首页

### 1.1.3
- 修正入口排序：AndroidX 1.2.x 内部列表字段为 `mPreferences`（旧字段 `mPreferenceList` 导致排序失效）

### 1.1.2
- 动态解析被 R8 混淆的 `Preference$OnPreferenceClickListener` 接口，修复设置入口插入失败

### 1.1.1
- 修复模块整体未加载：不再直接引用 B 站内置的 `androidx.preference` 类，改用反射 + 动态代理
- 充电校验：新增 `getChargeUnlock` 与 `/x/toy/sdk/charge/unlock` 伪造
- 脚本注入：支持 Toy iframe 的 HTML 响应注入；eruda + 用户脚本同时注入 iframe
- 脚本编辑优化：等宽代码编辑器、多行匹配规则；新增导入 `.user.js`、粘贴导入
- 关于页新增诊断日志

### 1.1.0
- 新增 MIUIX 风格设置页、B 站设置页入口、脚本注入、跳广告（移植 BiliAdSkip 的 B 站部分，去除微信相关）、关于页
- 包名调整为 `io.github.yumiao_dev.toybypass`

### 1.0.0 / 1.0.1
- 首个版本：Toy 三连（关注 / 点赞 / 投币 / 收藏）前端伪造，WebView 注入
- 修复包名以通过 Xposed-Modules-Repo 收录

## 原理

Toy 的三连 / 充电检查是纯前端判断：模块在页面里覆盖 `window.fetch` 与 `window.toy` 对应方法，返回伪造结果，没有服务端二次校验，也不会真的去点赞投币，你的账号不会多出任何互动记录。

## 构建

需要 JDK 17+、Android SDK（platform `android-37.2`、build-tools 34+）：

```bash
ANDROID_HOME=/path/to/android-sdk ./build.sh
```

依赖仅需 Xposed API（编译期）；界面为内置 HTML。

## 说明

- 跳广告部分基于 B 站 9.21.0 的类名适配，其他版本可能部分失效
- 模块只影响页面判断与 WebView 注入，不会修改 B 站服务端数据
- 包名 `io.github.yumiao_dev.toybypass`，从 1.0.x 升级或更换签名后需卸载旧版重装

## 免责声明

- 本项目为个人学习、技术研究和本机体验优化工具，非商业、非官方，与哔哩哔哩、上海幻电信息科技有限公司、酷安及其关联公司无任何关联。
- 仅在本机页面内模拟 Toy 互动状态与广告跳过流程，不涉及付费内容破解、账号数据篡改、数据窃取、攻击、商业代刷、批量刷奖励或绕过平台风控；不会真的点赞、投币、收藏、关注或充电。
- 使用后可能违反哔哩哔哩的用户协议或活动规则，导致账号被限流、互动数据异常、功能限制、活动资格取消或封禁；账号和平台风险自行承担。
- 请勿用于商业售卖、付费代刷、批量操作、恶意分发或其他不当用途。
- 广告跳过逻辑移植自 BiliAdSkip（MIT 时期版本），该部分保留原始 MIT 许可，版权归原作者；本项目其余代码与文档采用 CC BY-NC-SA 4.0 协议，详见下方「许可证」。
- 本项目按「现状」提供，不构成任何明示或默示担保；作者不对使用或分发产生的直接或间接损失承担责任。
- 不同地区的法律和平台规则不同，具体问题请咨询当地专业人士；请在确认所在地规则后再使用或传播。
- 如有侵权或不当之处，请联系 birew83538@gmail.com，核实后会尽快处理或删除。

## 许可证

除非另有说明，本项目（代码、脚本与文档）采用 [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans) 协议：

- **署名（BY）**：使用、修改、分发时须注明来源与作者，并附上协议链接
- **非商业性使用（NC）**：禁止任何商业用途，包括售卖、付费代刷、商业分发、商业集成等
- **相同方式共享（SA）**：基于本项目的修改或衍生作品必须以相同协议（CC BY-NC-SA 4.0）开源发布

完整条款见 [LICENSE](LICENSE)。移植自 BiliAdSkip 的广告跳过部分保留其原始 MIT 许可，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
