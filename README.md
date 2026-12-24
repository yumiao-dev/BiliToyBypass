# BiliToyBypass

你受够了 B 站 Toy 的三连检查了吗？

关注、点赞、投币、收藏，四项缺一不可，少一项就不给解锁。这个 LSPosed 模块让你不用再为一个小玩具交出一枚硬币——装上之后，Toy 的检测直接放行，点一下「重新检测」就过了。

## 功能（1.2.1）

- **Toy 三连伪造**：覆盖 `getAuthorRelation` / `getVideoUserActions` / `getChargeUnlock` 三个 SDK 接口以及充电接口，可逐项开关关注 / 点赞 / 投币 / 收藏 / 充电，只注入 `/toy/` 页面
- **模块设置入口在 B 站里**：打开 B 站「设置」，在「账号资料」上方就是「模块设置」，点开直接在 B 站内弹出设置面板（WebView 实现，不跳转外部 App、不弹确认框），包含 Toy 三连、脚本、跳广告、日志四个分类；模块 APK 启动进入完整设置首页（MIUIX）
- **脚本注入**：内置 eruda 网页调试开关，可自己写用户脚本（按域名 / `*` 通配匹配，支持多行 `@match`），支持新建、导入 `.user.js` 文件、剪贴板粘贴；Toy 页面会同时注入到 iframe
- **跳广告**：移植自 BiliAdSkip 的 B 站逻辑（适配 9.21.0 / 9210300，已去除微信相关部分），支持激励视频跳过、自动关闭广告、开屏广告拦截、日志开关
- **关于 / 日志**：版本信息、激活状态、开源项目；诊断日志支持开关、查看、复制、导出文件、清空

## 原理

Toy 的三连检查是纯前端判断。模块在页面里把 `window.fetch` 的返回值改了一下，没有服务端校验，也不会真的去点赞投币，你的账号不会多出任何互动记录。

## 安装

1. 安装 Release 里的 APK（包名 `io.github.yumiao_dev.toybypass`，与 1.0.x 不同，**需要先卸载旧版**）
2. LSPosed 里启用模块，作用域勾选「哔哩哔哩」
3. 强行停止 B 站后重开
4. 进入 B 站「设置」→ 最上方的「模块设置」，即可打开配置页；Toy 页面点「重新检测」

## 构建

需要 JDK 17+、Android SDK（platform `android-37.2`、build-tools 34+）：

```bash
ANDROID_HOME=/path/to/android-sdk ./build.sh
```

也可以直接用 Android Studio 打开工程，执行 `./gradlew :app:assembleRelease`。依赖通过 Gradle 从 Maven 拉取（Kotlin、Compose、[Miuix](https://github.com/compose-miuix-ui/miuix)）。

## 说明

- 跳广告部分基于 B 站 9.21.0 的类名适配，其他版本可能部分失效
- 模块只影响页面判断与 WebView 注入，不会修改 B 站服务端数据

## 免责声明

本项目仅供学习与技术交流，请勿用于商业用途，也请支持你喜欢的 UP 主。如有侵权或不当之处，请联系 birew83538@gmail.com，核实后会尽快处理或删除。
