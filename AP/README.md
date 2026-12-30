# MyMiJia Phone（手机版）

手表版 MyMiJia 的手机版本：通过**快速设置磁贴**一键开关米家里的「融富府灯泡」。

## 功能

- 首次打开：显示登录二维码，用米家 App 扫码登录（与手表版 / 米屋一致）；会话保存在本机，之后自动登录
- 登录后：只显示「融富府灯泡」，其他设备全部隐藏
  - 名字或所在家庭包含「融富府」的设备会被自动筛选出来并绑定为磁贴控制对象（优先灯泡类设备）
  - 顶部卡片可直接测试开关；长按顶部标题：刷新设备列表 / 退出登录
- **快速设置磁贴**：下拉通知栏 → 编辑 → 添加「融富府灯泡」
  - 点击磁贴：向云端读取灯泡当前状态后切换开关，并提示"已开启 / 已关闭"
  - 磁贴状态（亮/暗）跟随灯泡状态，打开通知栏时自动同步一次云端状态
  - 未登录 / 未绑定设备时磁贴显示不可用，点击会打开 App

## 添加磁贴

1. 安装并打开 App，扫码登录，确认顶部卡片显示已绑定的「融富府灯泡」
2. 下拉通知栏，点击编辑（铅笔图标），把「融富府灯泡」磁贴拖到常用区域
3. 之后点击磁贴即可开关灯

## 技术说明

- 普通 Android 手机 App（Kotlin + View），`minSdk 26`，`targetSdk 35`
- 登录、家庭 / 设备列表与设备属性读写复用自 [MiWu(米屋)](https://github.com/sky130/MiWu)
  的 MIT 许可代码（见 `miot/` 模块），与 `AW/` 手表版使用的是同一套裁剪后的 MIOT 客户端
- 开关灯直接调用 MIoT 设备属性接口：先用设备 spec 解析 `switch` 服务的 `on` 属性
  (siid / piid)，读状态后写入相反值；spec 不可用时回退到常见的 `siid=2, piid=1`
- serviceToken 过期时自动用 passToken 续期并重试一次（与手表版相同的逻辑）
- 磁贴为 `TileService`，与 App 共用同一个进程内的仓库和互斥锁，避免并发切换冲突

## 构建

使用 Android Studio 打开本目录，或命令行：

```bash
./gradlew :app:assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

构建需要 JDK 17+、Android SDK Platform 35。

## 安装

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 许可

本项目基于 MIT 许可发布。`miot/` 目录中的代码来自 MiWu，版权归原作者所有，
详见 [NOTICE.md](NOTICE.md)。
