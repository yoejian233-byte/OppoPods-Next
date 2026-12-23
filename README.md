<div align="center">

# OPPOPods Next

**在小米手机上开盒看电量，从控制中心调降噪、通透和游戏模式**

[![HyperOS 3 / 4](https://img.shields.io/badge/HyperOS-3%20%2F%204-ff6900?style=flat-square)](docs/hyperos.md)
![Android 15+ ARM64](https://img.shields.io/badge/Android-15%2B%20%C2%B7%20ARM64-257650?style=flat-square&logo=android&logoColor=white)
[![LSPosed API 101+](https://img.shields.io/badge/LSPosed-API%20101%2B-6745ad?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![GPL v3](https://img.shields.io/badge/License-GPLv3-3966ae?style=flat-square)](LICENSE)

**[下载 v2.4.4 正式版 APK](https://github.com/yoejian233-byte/OppoPods-Next/releases/download/v2.4.4/OppoPods-2.4.4-release.apk)**　·　[最新版与更新记录](https://github.com/yoejian233-byte/OppoPods-Next/releases/latest)　·　[SHA-256](https://github.com/yoejian233-byte/OppoPods-Next/releases/download/v2.4.4/SHA256SUMS.txt)　·　[English](README_EN.md)

[查耳机型号与功能](docs/devices.md)　·　[查澎湃 OS 兼容性](docs/hyperos.md)　·　[提交问题](https://github.com/yoejian233-byte/OppoPods-Next/issues/new)

</div>

OPPOPods Next 是面向小米澎湃 OS 的开源 Xposed 模块。连接 OPPO 耳机后，常用操作可以在系统卡片里完成。点「更多设置」，就能给这副耳机调 EQ、改手势、选音频编码，或管理手机和电脑的双设备连接。

<div align="center">
  <img src="docs/releases/2.4.3/enco-x3-controls.jpg" width="38%" alt="小米 15 控制中心的 Enco X3 卡片，通透与人声增强已开启">
  <img src="docs/releases/2.4.3/enco-x3-equalizer.jpg" width="38%" alt="Enco X3 六段自定义均衡器">
  <br>
  <sub>小米 15 × OPPO Enco X3 · 控制中心耳机卡片与六段自定义 EQ · 2.4.3 测试版截图</sub>
</div>

## 先看自己的设备

- **手机**　Xiaomi、Redmi 或 POCO，澎湃 OS 3 / 4，Android 15 及以上，ARM64。需要已配置好支持 Xposed API 101 的 LSPosed。未识别到目标系统时，模块不会加载系统 Hook。
- **耳机**　重点实测 OPPO Enco X3 和 Enco Clip2。OnePlus、realme 等机型可按名称或产品编号[查看功能表](docs/devices.md)。同名产品的地区版本和固件可能不同，页面会根据耳机实际回报调整选项。
- **系统组件**　小米蓝牙和融合设备中心（MiLink）可以独立更新。部分旧版使用模块弹窗或精简卡片，详见[逐版本对照](docs/hyperos.md)。

## 安装与升级

1. 下载上方的正式版 APK 并安装。打开 LSPosed，启用 **OPPOPods Next**，勾选推荐的四个作用域。
2. 打开模块，按提示允许访问附近设备。首次使用时进入「诊断与反馈 → 调试工具 → 重启作用域」，按提示授权 Root。重启蓝牙会短暂断开所有蓝牙设备，请先结束通话和播放。
3. 在系统蓝牙中配对或连接耳机。打开控制中心的耳机卡片，点「更多设置」进入这副耳机的详情。首页「诊断与反馈」可以检查各进程是否已加载模块。

<details>
<summary>四个作用域分别做什么？如何从旧版升级？</summary>

| 推荐作用域 | 模块在这里处理的功能 |
| --- | --- |
| 系统蓝牙 `com.android.bluetooth` | 耳机连接、电量、状态栏、A2DP 参数与 LE Audio |
| 小米蓝牙 `com.xiaomi.bluetooth` | 原生开盖弹窗、电量与连接提示 |
| 融合设备中心 `com.milink.service` | 控制中心卡片、耳机图片和详情入口 |
| 设置 `com.android.settings` | 蓝牙详情的高清音频 / LHDC 入口及版本选择 |

覆盖安装要求签名一致。若旧版使用其他签名，请先备份需要保留的数据，再卸载旧版并安装正式版。

覆盖安装后，模块会查询正在运行的作用域。从 2.4.1 起，已加载新机制的宿主也会监听本应用的覆盖更新，独立核对安装包中属于自己的代码标识。若系统推迟升级广播，首次进入 App 也会安排检查。「诊断与反馈」中的「系统兼容性」可查看宿主加载的版本和蓝牙处理结果。

- App 界面、音频选择流程和机型表等变化可复用兼容的蓝牙进程。配置在完成身份核对后同步，机型表在下一次查询时重新加载。
- 蓝牙底层代码变化时，默认在空闲时自动重载一次，全部蓝牙设备会短暂断连。通话或媒体播放期间延后检查。未收到进程回执时不强制重载。
- 从 2.3.8 等尚未支持版本协商的版本首次过渡时，若旧蓝牙模块已响应，App 会请求一次 Root 授权用于重载。未授权时可使用原手动入口。旧版非蓝牙宿主会在自然重启后接入新机制。首次安装仍需启用作用域。

</details>

## 日常能做什么

| 使用场景 | 操作与效果 |
| --- | --- |
| **开盒看电量** | 查看左耳、右耳和充电盒电量。可选小米原生半屏弹窗或模块 3D 弹窗，也能限制为仅桌面显示、横屏不弹。 |
| **在控制中心切模式** | 切换降噪、通透、关闭，按机型调节降噪深度、人声增强、游戏模式或空间音频。支持的耳机还可选自适应降噪或头部追踪。 |
| **调音和佩戴** | 在「大师调音」切预设，支持自定义 EQ 的机型可以编辑、保存和删除曲线。部分机型提供低音增强、黄金听感、耳塞贴合度检测和个性化降噪。 |
| **自定义手势** | 分别设置左右耳播放、切歌、语音助手和通话按键。可以把长按循环限定为常用的降噪、关闭和通透。 |
| **摘戴与日常操作** | 佩戴检测可控制暂停和恢复。另有可选的「自动切换输出设备」，摘下双耳会转为手机外放。部分机型提供查找耳机、遥控拍照（需要 Root）或智能免摘对话。 |
| **手机和电脑双连** | 在「设备列表」查看已连设备。按机型选择优先设备、连接、断开或取消配对。两副耳机同时连手机时，可从各自卡片进入对应详情。 |
| **提醒和外观** | 官方超级岛在连接时提示，模块超级岛还可选择佩戴、摘下或入盒时提示。支持焦点通知、状态栏耳机图标、自动游戏模式、机型伪装、主题、壁纸与模糊效果。 |
| **耳机图片与官方应用** | 可通过 Root 从本机欢律导入图片、选择自定义图片，或使用已有的本地模型和动画。需要官方功能时可让出控制通道给欢律或 realme Link。固件升级由官方应用完成。 |

<details>
<summary>展开查看开盒动画 · 24 个产品编号，57 组型号与配色</summary>

[![OPPO Enco 与 OnePlus 开盒动画合集](docs/releases/2.4.3/oppopods-earbud-animation-grid.gif)](docs/releases/2.4.3/oppopods-earbud-animation-grid.gif)

动图汇总了已有的本地帧动画。实际显示取决于设备、配色与本机可用素材，安装包不附带整套动画。

</details>

## 音频协议怎么选

在 **耳机 → 耳机详情 → 音频协议** 查看实际媒体输出。可选项由手机与耳机共同决定。采样率、位深、声道和 LHDC 质量等设置在「高级参数」里。

| 目标 | 操作 |
| --- | --- |
| 保持手机和电脑双连 | 使用可用的经典蓝牙编码，如 SBC、AAC、LHDC。切回经典蓝牙后，再手动打开双设备连接。 |
| 使用 Hi-Res | 先选 LHDC。确认当前输出为 LHDC 且耳机支持后，再单独开启 Hi-Res。切换到 AAC 或 LC3 前，模块会请求关闭已开启的 Hi-Res 并等待耳机确认。 |
| 打开空间音频 | 如果这副耳机的空间音频与 Hi-Res 互斥，先在 App 确认关闭 Hi-Res。耳机可能短暂断开再重连。 |
| 试用 LE Audio | 选择 LC3。模块会临时加入当前耳机，切回经典编码后移除自动加入的记录，保留手动选择的设备。 |

> [!IMPORTANT]
> **选择 LC3 会关闭已开启的双设备连接，第二台设备会断开。** 模块会等待耳机确认，再继续切换。LC3 期间双连开关不可用，这是本项目的切换策略。返回时可选之前确认过的经典编码，列表暂不可用时选 A2DP。

<details>
<summary>OPPO LE Audio 高级设置、默认值与连接限制</summary>

打开 **设置 → OPPO LE Audio**。顶部为总开关，下方按延迟、连接策略、稳定性、OPPO 私有协议分组。

总开关默认关闭。关闭时，设备选择、全部高级选项、参数编辑及恢复默认按钮均禁用。开启后才能配置，已有保存的总开关状态会保留。

总开关下的「选择介入设备」打开配对设备多选窗口，点击「保存」写入 MAC 白名单。取消不修改。默认名单为空。直接从「音频协议」选择 LC3 时，App 会临时加入当前耳机，等待蓝牙进程确认后再切换。切回经典编码后，App 会移除自动添加的条目，保留手动选择的设备。匹配不再依赖 OPPO/OnePlus/Enco 名称，经典地址与双耳 LE 地址只通过系统地址映射和同组关系关联。移除设备时释放其模块 GATT 持有者。恢复高级默认值保留设备选择。

模块先保护或修复经典 A2DP、HFP 策略，让主耳能够建立 HFP 和厂商初始化通道，再优先尝试 LE Audio，补齐同组耳机、保留两只耳的 GATT 链路并激活主耳。只打开系统 LC3 时，HyperOS 可能禁用 HFP，导致厂商 AT 初始化无法完成。即使系统显示 LE 已连接，也需要实际播放确认双耳声音。

| 开关 | 用途与说明 |
| --- | --- |
| 修复连接策略锁死 | 默认开启。阻止系统在连接期间把经典蓝牙设为禁用。当前进程会记录用户主动关闭的协议，蓝牙重启后可能无法区分旧设置并重新启用。 |
| LE Audio 连接优先 / 主动发起 LE 握手 | 默认开启。收到连接请求后先尝试一次 LE Audio，失败则继续经典蓝牙连接。 |
| 蓝牙重启后补拨经典 | 默认开启。服务就绪和系统回连时每启动周期补一次，保留 HFP 初始化机会。不在合盖后的 LE 断开事件里拨经典。 |
| LE 优先时拦截 HFP | **默认关闭，请保持关闭**。Enco X3 主耳依赖 HFP/AT 协调双耳，开启可能导致无握手或单耳出声。 |
| 保持 GATT 链路持有 | 默认开启。实际 LE ACL 建立后挂 direct 持有者，覆盖服务发现，避免闲置拆链。可能增加功耗。主动断开和关闭功能会释放。 |
| 补齐双耳 LE Audio 连接 | 默认开启。同组仍有在线成员时，对缺失成员补一次 direct 连接。服务发现失败但 ACL 仍在线时，首次会话前最多刷新一次 GATT 缓存并重试。 |
| 补全可用音频上下文 | 默认开启。恢复参考模块的空值修复，按该组 native 事件取掩码，不覆盖系统非零值，并在双耳就绪后尝试激活主耳。 |
| 全局低延迟 | **默认关闭**。宣告游戏状态以参与低延迟协商，可能降低码率与音质，实际参数取决于系统配置，播放后可能被系统复位。 |
| 应答厂商 AT / 下发 +VDSP | 默认开启。回答 VDID/VDSF/OESF/VDSP，并在 HFP 连接后下发初始化。默认 Vendor ID=1946、OESF 掩码=0x3f。 |

首次安装或更新蓝牙进程内的模块代码时，需要重载蓝牙进程才能加载新代码。若蓝牙进程已加载 2.3.7 起的名单同步逻辑，兼容版本之间覆盖安装可继续使用原进程切换 LC3。蓝牙端按版本号处理设置，过期的回调不会覆盖新名单。基础日志包含 hook 安装、策略修复、AT 收发、LE 状态、双耳补连及 GATT 持有/释放，标签为 `OppoPods-LEAudio`。

暂未实现参考项目的 BLE/SIRK 跨手机归属协调和 HCI 0x13 自动整组让位。用户主动断开会暂停本机整组补连并释放持有者，重新手动连接恢复。

</details>

## Next 在上游基础上做了什么

项目基于 [1812z/OppoPods v2.3.1](https://github.com/1812z/OppoPods/tree/a0bd667a404e3a6254211bdc8db12901eb6345b3) 继续开发。下面是这一分支集中改动的部分。

- **开合盖与重连**　合盖时撤销还在排队的弹窗，快速重开时区分新旧窗口。双耳入盒后暂停重连，仍有一耳在外时保留连接。音质切换引起的重连单独处理，减少重复弹窗。
- **控制中心**　保留小米外层和设备列表图标，在详情显示对应机型大图。长卡片滚动时固定标题、电量和图片。游戏模式按耳机回报更新，可直接在同一卡片反复切换。切换耳机后从对应详情顶部打开。
- **按型号适配**　根据产品编号、耳机声明和固件筛选功能，分别处理降噪档位、空间音频、EQ 与按键。为七款 realme 耳机增加直控配置，按机型覆盖音量增强、动态音效、抗风噪和长按模式循环，仍待真机验证。
- **音频与双耳连接**　把编码选择、Hi-Res 和双连状态放到同一个切换流程。适配不同系统的蓝牙接口，补充 LE Audio 双耳连接、厂商初始化和断开后的处理。
- **后台与升级**　减少后台页面查询、重复日志和卡片刷新。弹窗出现后逐步降低扫描强度。覆盖升级时分别检查各作用域，尽量保留正在使用的蓝牙连接。尚无可靠的整机节电比例。
- **诊断与回归**　增加进程版本检查、脱敏反馈、虚拟耳机和实录回放工具。可以在电脑上检查不同固件的功能开关、协议应答和双耳机状态隔离。

## 验证到哪一步

| 范围 | 已有结果 |
| --- | --- |
| 小米 15 × Enco X3 | 前序版本实测开盖、控制中心、游戏模式、六段 EQ、空间音频、音频编码切换及诊断反馈。LC3 连接和编码回读已验证，仍需补充双耳播放、通话和冷启动体验。 |
| 小米 15 × Enco Clip2 | 前序版本实测反复开合、单耳在外合盖、手机与电脑双音源及跨耳机切换。空间音效显示沉浸声与关闭，隐藏头部追踪。 |
| [虚拟耳机与协议回放](tools/virtual-earbuds.md) | 141 个产品编号，520 组固件条件，11,833 次模拟请求。118 个编号声明 SPP，另 23 个未声明。735 帧协议实录来自 X3 和 Clip2。 |
| [澎湃 OS 离线检查](tools/hyperos-compat.md) | 澎湃 3 和 4 各 10 组固件，含天玑机型。14 组所查接口全部匹配，6 组有弹窗或卡片限制。 |
| [v2.4.3（34）正式包](https://github.com/yoejian233-byte/OppoPods-Next/releases/tag/v2.4.3) | Debug 和 Release 各 357 项单测通过，完成 Release Lint、R8 优化与正式签名校验。此构建在电脑端验收，以上真机记录来自此前版本。 |

## 常见问题与反馈

**有蓝牙声音，为什么卡片没有按钮？**

确认当前媒体输出是这副耳机，检查是否已让出控制通道。结束官方应用操作后，关闭「让出连接给欢律」或「暂停模块控制」。非当前输出设备和部分 MiLink 版本只显示精简卡片，可以试试「更多设置」。

**为什么没有弹窗，或者合盖后还在显示？**

检查「设置 → 弹窗」里的桌面、横屏和显示权限，再到「诊断与反馈」检测兼容性。进程尚未启动或仍在使用旧模块时也可能没有回执。长时间待机后首次快速开合再开，偶尔会沿用旧状态，可等连接稳定后再合盖重开。

**如何报告问题？**

在首页打开「诊断与反馈」，预览系统信息和最近的脱敏故障记录。报告排除原始系统日志、蓝牙地址和自定义设备名，仅在你确认后上传。可导出 JSON 自留，也可确认上传后复制反馈编号。[提交 Issue](https://github.com/yoejian233-byte/OppoPods-Next/issues/new) 时请写明手机型号、完整系统版本、耳机型号和固件、模块版本、操作步骤、预期与实际结果。有反馈编号时附上即可，公开截图请遮挡蓝牙地址、账号与通知内容。

## 构建与测试

仓库的 Gradle Daemon 配置指定 Oracle JDK 25。准备 Android SDK 37.2 和 Python 3.10+，在项目根目录执行以下命令。Windows 原生构建可将 `./gradlew` 换成 `gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :melody-core:testDebugUnitTest :app:assembleDebug
python tools/virtual_earbuds.py --native
python tools/hyperos_compat.py
```

[正式版构建与验签](tools/release.md) · [耳机协议录制](tools/earbud_capture/README.md) · [反馈服务](tools/feedback-worker/README.md)

## 上游与致谢

| 项目 | 在本项目中的角色 |
| --- | --- |
| [OppoPods-Enhanced](https://github.com/1812z/OppoPods) · 1812z | 直接上游，提供 HyperOS 集成和耳机控制基础 |
| [HyperPods](https://github.com/Art-Chen/HyperPods) · Art-Chen | 原始 Xposed 项目 |
| [OPPOPods](https://github.com/Leaf-lsgtky/OppoPods) · Leaf-lsgtky | 上游 OPPO 耳机适配项目 |
| [OPPOLeaConnect](https://github.com/Leaf-lsgtky/OPPOLeaConnect) · Leaf-lsgtky | LE Audio 连接、连接策略与双耳稳定性参考 |
| [Miuix](https://github.com/YuKongA/miuix) · YuKongA | Compose UI 组件库 |
| HyperIsland · 1812z | 液态玻璃和外观组件参考 |
| [PairFree](https://github.com/Omega-Destroyer/PairFree) 与 [QuickBuds](https://github.com/MageshwarSV/QuickBuds) | 七款 realme 耳机的公开互操作资料 |

## 许可证

[GNU General Public License v3.0](LICENSE)。各上游项目及其贡献者保留相应的版权。
