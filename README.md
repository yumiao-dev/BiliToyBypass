# BiliToyBypass

你受够了 B 站 Toy 的三连检查了吗？

关注、点赞、投币、收藏，四项缺一不可，少一项就不给解锁。这个 LSPosed 模块让你不用再为一个小玩具交出一枚硬币——装上之后，Toy 的检测直接放行，点一下「重新检测」就过了。

> 当前版本：**1.2.8**（versionCode 15）  
> 适配：仅哔哩哔哩手机版 `tv.danmaku.bili` 9.21.0（9210300）。其他版本、平板版、国际版 / 谷歌版均未适配，不保证可用；平板装移动版安装包即可。

## 功能

- **Toy 三连伪造**：拦截 Toy SDK 的 `getAuthorRelation` / `getVideoUserActions` / `getChargeUnlock` 及对应请求，可逐项开关关注 / 点赞 / 投币 / 收藏 / 充电，只注入 `/toy/` 页面
- **设置入口在 B 站里**：B 站「设置」中「账号资料」上方只有一个「模块设置」，点开直接在 B 站内弹出设置面板，不跳外部 App、不弹跨应用确认框
- **两处入口共用同一界面与配置**：模块 App 与 B 站内面板加载同一个内置 HTML 设置页、读写同一份配置，状态完全同步
- **脚本注入**：内置 eruda 网页调试开关（多 CDN 回退）；支持新建、编辑、启用/禁用、删除用户脚本，支持导入 `.user.js`（自动解析 `@name` / `@match` / `@include`）与剪贴板粘贴；匹配规则支持多行与 `*` 通配；Toy 页面会同时注入到 iframe
- **跳广告**：移植自 BiliAdSkip 的 B 站逻辑，支持激励视频跳过、自动关闭广告、开屏广告拦截、广告日志开关
- **日志**：诊断日志支持开关、查看、刷新、复制、导出文件、清空
- **关于**：版本、激活状态、开源项目与免责声明

## 使用

1. 安装 Release 里的 APK
2. LSPosed 中启用模块，作用域勾选「哔哩哔哩」
3. 强行停止 B 站后重开
4. 进入 B 站「设置」→「账号资料」上方的「模块设置」，即可打开设置面板
5. Toy 页面点「重新检测」即可通过；脚本/调试开关修改后重新打开页面生效
6. 模块 App 本身启动也进入同一套设置页，可从桌面图标打开

### 脚本匹配规则

每行一条，支持 `*` 通配，例如：

```
*://*.bilibili.com/*
*://*.bilibilitoy.com/*
```

Toy 页面（iframe 内的 `bilibilitoy.com`）也会按规则注入，因此建议同时写这两条；规则为 `*` 时匹配所有页面。

## 版本迭代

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

本项目仅供学习与技术交流，请勿用于商业用途，也请支持你喜欢的 UP 主。如有侵权或不当之处，请联系 birew83538@gmail.com，核实后会尽快处理或删除。
