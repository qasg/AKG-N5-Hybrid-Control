# AKG N5 Hybrid Full-Platform Control Suite

<p align="center">
  <img src="docs/images/00_apk_icon.png" width="120" alt="N5 Accessory Panel Icon" />
</p>

<p align="center">
  <strong>AKG N5 Hybrid 全平台第三方控制套件：Windows 3D 控制中心 · Android ColorOS 原生 3D 模块 · BtRemix（MelodyLinkNeo）独立设备适配包</strong>
</p>

所有电量、佩戴、耳机固件版本、2.4G 接收器固件版本与序列号均从耳机实时读取，无任何硬编码设备信息。

---

## 快速下载（Releases）

前往 **[Releases 页面](https://github.com/qasg/AKG-N5-Hybrid-Control/releases/latest)** 获取开箱即用安装包：

| 平台 / 方案 | 安装包 | 说明 |
| --- | --- | --- |
| **Windows PC 版** | `N5Control-3.2.zip` | 解压即用（支持 2.4G USB 接收器 + 蓝牙双通道） |
| **Android 手机自研原生 3D 版** | `N5-Accessory-Native-1.0.90.apk` | ColorOS / 一加 LSPosed 原生 3D 弹窗与耳机面板（含自定义 10 段 EQ） |
| **BtRemix (`MelodyLinkNeo`) 独立设备包** | `akg.n5_hybrid-1.0.3.dcpkg` | 导入 BtRemix 即可接入 OPPO 原生欢律（Melody）页与流体云胶囊（[上游 PR #2](https://github.com/jerry-2009/BtRemix/pull/2)） |

---

## 一、Windows PC 版：`N5Control v3.2`

- **2.4G USB 接收器 + 蓝牙双通道智能切换**：支持 HID 分片协议直连，**仅连 2.4G 接收器即可使用完整 10 段均衡器与双耳触控手势**。
- **防手机与电脑抢连接**：隐藏到托盘或闲置自动释放蓝牙控制通道，需要时毫秒级重连。
- **实时 WebGL 3D 渲染**：主界面、置顶迷你卡片（模式联动抽屉）与右下角 2.4G 快速开盖弹窗全部实时 3D 呈现。
- **视觉优先丝滑交互**：乐观更新、缓动过渡、外部变更自动同步、Windows 11 Fluent 托盘菜单。

| 设备概览 | 3D 开盖弹窗 | 置顶迷你卡片 |
| :---: | :---: | :---: |
| ![PC 主界面](docs/images/01_pc_home.png) | ![PC 弹窗](docs/images/02_pc_popup.png) | ![PC 迷你卡片](docs/images/03_pc_mini.png) |

| 2.4G 直连 10 段均衡器 | 触控手势设置 |
| :---: | :---: |
| ![PC 均衡器](docs/images/04_pc_eq.png) | ![PC 手势](docs/images/05_pc_gestures.png) |

### PC 本地构建
Windows x64 环境运行（需提前在 `Desktop/` 放置 `unicorn.dll` 或直接下载 Release 中的 `N5Control-3.2.zip`）：
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\Build-Desktop.ps1
```

---

## 二、Android 手机自研原生 3D 版：`N5 Accessory Panel` (`local.n5panel`)

专为 ColorOS / 一加定制的独立 LSPosed 原生模块：
- 底部连续实时 3D 开盖 / 取出 / 佩戴收仓 / 合盖消失弹窗；
- 深色/浅色原生 3D 耳机面板，支持 **降噪 / 关闭 / 通透 / 对话** 完整 4 模式；
- 音量条降噪快捷开关、完整 10 段自定义 EQ、佩戴贴合检测、配对设备管理。

| 底部实时 3D 开盖弹窗 | 原生深色 3D 耳机面板 |
| :---: | :---: |
| ![手机 3D 开盖弹窗](docs/images/06_android_daily_popup.png) | ![手机深色 3D 面板](docs/images/07_android_native_panel.png) |

---

## 三、BtRemix (`MelodyLinkNeo`) 独立生态适配包：`akg.n5_hybrid` v1.0.3

源码位于 [`BtRemix-Pack/akg.n5_hybrid/`](BtRemix-Pack/akg.n5_hybrid/)，已按 BtRemix SOP 规范提交至上游仓库 **[jerry-2009/BtRemix PR #2](https://github.com/jerry-2009/BtRemix/pull/2)**：
- Schema v7 / Format-2 独立设备包（内联 QuickJS 沙箱驱动，不修改任何 BtRemix 核心代码）；
- 无缝接入 OPPO 原生欢律（Melody）无线耳机页与顶部流体云电量胶囊，内置 `768×768` 透明 AKG N5 Hybrid 双耳图标；
- 全中文界面 + 3 个原生 COUI 半屏抽屉（降噪通透与设备 / 音效与通话优化 / 触控手势）。

| OPPO 原生欢律页 | 设备卡片 + 流体云胶囊 | 原生 COUI 半屏控制 |
| :---: | :---: | :---: |
| ![BtRemix Melody](docs/images/08_btremix_melody.png) | ![BtRemix 卡片与流体云](docs/images/09_btremix_card_fluid.png) | ![BtRemix COUI 半屏](docs/images/10_btremix_coui_sheet.png) |

> **使用提示**：`local.n5panel` 与 `BtRemix` 在 LSPosed 中均挂接 `com.heytap.mydevices`（设备服务），请按需**二选一启用**，避免同时勾选冲突。另外 AKG N5 Hybrid 固件要求**双耳佩戴**后才能开启主动降噪，单耳或未戴稳时仅支持环境声/对话/关闭。

---

## 许可协议
本项目按 [GNU General Public License v3.0](LICENSE) 开源发布。仅供个人学习与硬件互通测试。
