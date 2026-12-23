<div align="center">

# OPPOPods Next

**为 HyperOS 设备提供系统级 OPPO 耳机控制**

[![Platform](https://img.shields.io/badge/Platform-Android-green?style=flat-square&logo=android)](https://android.com)
[![LSPosed](https://img.shields.io/badge/Framework-LSPosed-blueviolet?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![HyperOS](https://img.shields.io/badge/ROM-澎湃OS3%2F4-orange?style=flat-square)](https://hyperos.mi.com)


[下载正式版](https://github.com/yoejian233-byte/OppoPods-Next/releases/latest) · [English](README_EN.md) · 简体中文

</div>


为小米 HyperOS 设备提供系统级 OPPO 耳机控制的 Xposed 模块。


### 耳机功能

- **降噪控制** — 在关闭 / 降噪 / 自适应 / 通透模式之间切换
- **游戏模式** — 低延迟音频开关，支持连接时自动开启
- **电量显示** — 实时显示左耳、右耳、充电盒电量

### 澎湃集成
- **超级岛** — 支持官方超级岛或模块内建超级岛
- **融合设备中心** — 支持融合设备中心控制
- **设置集成** — 支持系统蓝牙设置控制
- **设备流转** — 支持融合设备中心内多设备一键流转
- **型号伪装** — 伪装受支持的小米耳机

### 模块功能
- **快捷弹窗** — 点击通知或控制中心耳机卡片，弹出浮窗显示电量、降噪、游戏模式控制；点击「更多」进入完整页面
- **快捷跳转** — 通知或控制中心耳机卡片，支持快速跳转欢律/模块设置/系统设置
- **自定义耳机图片** — 支持从本机欢律导入图片、选择自定义图片，并使用已缓存的本地动画

### 系统要求

- Xiaomi、Redmi 或 POCO，运行 **澎湃 OS 3 或 4**（Android 15+）。未识别或不在范围内时不加载系统 Hook。
- [系统兼容性与离线检测](tools/hyperos-compat.md)。首页「诊断与反馈」可检查进程回执、预览并自选上传脱敏报告，或导出 JSON。上传前可先检查内容。
- **LSPosed** API版本>=101

### 使用

1. 安装 APK
2. 在 LSPosed 中启用模块并勾选推荐作用域
3. 软件右上角一键重启作用域
4. 通过蓝牙连接你的 OPPO 耳机

### 覆盖升级

覆盖安装后，模块会查询正在运行的作用域。从 2.4.1 起，已加载新机制的宿主也会监听本应用的覆盖更新，独立核对安装包中属于自己的代码标识。若系统推迟升级广播，首次进入 App 也会安排检查。「诊断与反馈」中的「系统兼容性」可查看宿主加载的版本和蓝牙处理结果。

- App 界面、音频选择流程和机型表等变化可复用兼容的蓝牙进程。配置在完成身份核对后同步，机型表在下一次查询时重新加载。
- 蓝牙底层代码变化时，默认在空闲时自动重载一次，全部蓝牙设备会短暂断连。通话或媒体播放期间延后检查。未收到进程回执时不强制重载。
- 从 2.3.8 等尚未支持版本协商的版本首次过渡时，若旧蓝牙模块已响应，App 会请求一次 Root 授权用于重载。未授权时可使用原手动入口。旧版非蓝牙宿主会在自然重启后接入新机制。首次安装仍需启用作用域。

### 音频协议

在「耳机 → 耳机详情 → 音频协议」选择系统为这副耳机提供的编码，如 AAC、LHDCv5 或 LC3。勾选项表示实际媒体输出。当前使用 LHDC 且机型支持时，页面才显示独立的 Hi-Res 开关。选择 LHDC 不会自动开启 Hi-Res。若已开启 Hi-Res，切换到 AAC 或 LC3 前会先请求关闭并等待耳机确认。

选择 LC3 时，若双设备连接已开启，模块会先关闭双设备连接并等待耳机确认，另一台设备会断开。使用 LC3 期间无法开启双设备连接。需要恢复双设备时，先选回经典蓝牙编码，再手动开启双设备连接。在 LC3 下重新进入协议页，可直接选择这副耳机上次在本机确认过的经典编码。切回时会重新核对系统支持的编码。只有本机从未获取过这副耳机的编码列表或记录不可用时，才显示 A2DP 作为返回经典蓝牙的入口。采样率、位深、声道和其他音频选项在「高级参数」中。

### OPPO LE Audio（LC3）

入口：**设置 → 独立「OPPO LE Audio」卡片**。顶部为总开关，下方按延迟、连接策略、稳定性、OPPO 私有协议分组。

总开关默认关闭；关闭时，设备选择、全部高级选项、参数编辑及恢复默认按钮均禁用。开启后才能配置，已有保存的总开关状态会保留。

总开关下的「选择介入设备」打开配对设备多选窗口，点击「保存」写入 MAC 白名单；取消不修改。默认名单为空。直接从「音频协议」选择 LC3 时，App 会临时加入当前耳机，等待蓝牙进程确认后再切换。切回经典编码后，App 会移除自动添加的条目，保留手动选择的设备。匹配不再依赖 OPPO/OnePlus/Enco 名称，经典地址与双耳 LE 地址只通过系统地址映射和同组关系关联。移除设备时释放其模块 GATT 持有者；恢复高级默认值保留设备选择。

链路不是只有 AT 应答：先保护/修复经典 A2DP、HFP 策略，让主耳能够建立 HFP 和厂商初始化通道，再优先尝试 LE Audio，补齐同组耳机、保留两只耳的 GATT 链路并激活主耳。单独打开系统 LC3 可能让 HyperOS 禁用经典/HFP，AT 根本不会进入；Java 层显示 LE 已连接也不能证明双耳都有稳定音频。

| 开关 | 用途与说明 |
| --- | --- |
| 修复连接策略锁死 | 默认开启；拦内部 FORBIDDEN 回写，在连接前恢复经典策略。本进程识别用户主动关闭的 profile；跨蓝牙进程重启的历史禁用无法可靠区分，可能被修复。 |
| LE Audio 连接优先 / 主动发起 LE 握手 | 默认开启；来向事件只给 LE 一轮机会，失败后放行经典，不全局强制 dual mode。 |
| 蓝牙重启后补拨经典 | 默认开启；服务就绪和系统回连时每启动周期补一次，保留 HFP 初始化机会；不在合盖后的 LE 断开事件里拨经典。 |
| LE 优先时拦截 HFP | **默认关闭，请保持关闭**；Enco X3 主耳依赖 HFP/AT 协调双耳，开启可能导致无握手或单耳出声。 |
| 保持 GATT 链路持有 | 默认开启；实际 LE ACL 建立后挂 direct 持有者，覆盖服务发现，避免闲置拆链。可能增加功耗；主动断开和关闭功能会释放。 |
| 补齐双耳 LE Audio 连接 | 默认开启；同组仍有在线成员时，对缺失成员补一次 direct 连接。服务发现失败但 ACL 仍在线时，首次会话前最多刷新一次 GATT 缓存并重试。 |
| 补全可用音频上下文 | 默认开启；恢复参考模块的空值修复，按该组 native 事件取掩码，不覆盖系统非零值，并在双耳就绪后尝试激活主耳。 |
| 全局低延迟 | **默认关闭**；宣告游戏状态以参与低延迟协商，可能降低码率与音质，实际参数取决于系统配置，播放后可能被系统复位。 |
| 应答厂商 AT / 下发 +VDSP | 默认开启；回答 VDID/VDSF/OESF/VDSP，并在 HFP 连接后下发初始化。默认 Vendor ID=1946、OESF 掩码=0x3f。 |

首次安装或更新蓝牙进程内的模块代码时，需要重载蓝牙进程才能加载新代码。若蓝牙进程已加载 2.3.7 起的名单同步逻辑，兼容版本之间覆盖安装可继续使用原进程切换 LC3。蓝牙端按版本号处理设置，过期的回调不会覆盖新名单。基础日志包含 hook 安装、策略修复、AT 收发、LE 状态、双耳补连及 GATT 持有/释放，标签为 `OppoPods-LEAudio`。

当前移植恢复连接/稳定性链路，尚未移植参考项目的 BLE/SIRK 跨手机归属协调和 HCI 0x13 自动整组让位。用户主动断开会暂停本机整组补连并释放持有者，重新手动连接恢复。

### 上游与致谢

OPPOPods Next 是社区维护的衍生版本，开发基线为 [OppoPods-Enhanced v2.3.1](https://github.com/1812z/OppoPods/tree/a0bd667a404e3a6254211bdc8db12901eb6345b3)。

| 项目 | 在本项目中的角色 |
| --- | --- |
| [OppoPods-Enhanced](https://github.com/1812z/OppoPods) · 1812z | 直接上游，提供 HyperOS 集成和耳机控制基础 |
| [HyperPods](https://github.com/Art-Chen/HyperPods) · Art-Chen | 原始 Xposed 项目 |
| [OPPOPods](https://github.com/Leaf-lsgtky/OppoPods) · Leaf-lsgtky | 上游 OPPO 耳机适配项目 |
| [OPPOLeaConnect](https://github.com/Leaf-lsgtky/OPPOLeaConnect) · Leaf-lsgtky | LE Audio 连接、连接策略与双耳稳定性参考 |
| [Miuix](https://github.com/YuKongA/miuix) · YuKongA | Compose UI 组件库 |
| HyperIsland · 1812z | 液态玻璃和外观组件参考 |
| [PairFree](https://github.com/Omega-Destroyer/PairFree) 与 [QuickBuds](https://github.com/MageshwarSV/QuickBuds) | 七款 realme 耳机的公开互操作资料 |

### 许可证

[GNU General Public License v3.0](LICENSE)。各上游项目及其贡献者保留相应的版权。
