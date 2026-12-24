# BiliToyBypass

你受够了 B 站 Toy 的三连检查了吗？

关注、点赞、投币、收藏，四项缺一不可，少一项就不给解锁。这个 LSPosed 模块让你不用再为一个小玩具交出一枚硬币——装上之后，Toy 的检测直接放行，点一下「重新检测」就过了。

## 原理

Toy 的三连检查是纯前端判断。模块在页面里把 `window.fetch` 的返回值改了一下，没有服务端校验，也不会真的去点赞投币，你的账号不会多出任何互动记录。

## 支持

- 覆盖 Toy 的 `getAuthorRelation` / `getVideoUserActions` 两个 SDK 接口，以及几个同源兜底接口
- 模块里可以逐项开关：关注 / 点赞 / 投币 / 收藏 / 充电
- 只注入 `/toy/` 页面，B 站其他页面不受影响

## 安装

1. 安装 Release 里的 APK
2. LSPosed 里启用模块，作用域勾选「哔哩哔哩」
3. 强行停止 B 站后重开，进 Toy 点「重新检测」

## 构建

```bash
ANDROID_HOME=/path/to/android-sdk ./build.sh
```

需要 Android SDK 的 build-tools 和 platform 34；也可以用 Android Studio 直接打开工程（Gradle）。

## 免责声明

本项目仅供学习与技术交流，请勿用于商业用途，也请支持你喜欢的 UP 主。如有侵权或不当之处，请联系 birew83538@gmail.com，核实后会尽快处理或删除。
