# 澎湃 OS 组件兼容性 · HyperOS compatibility

[中文首页](../README.md) · [English](../README_EN.md) · [耳机机型 / Earbuds](devices.md)

这里对照的是各版系统中蓝牙、小米蓝牙、MiLink 与设置的接口。20 组固件中，14 组的所选接口全部匹配，6 组在弹窗或卡片上有限制。系统组件可以独立更新，即使手机版本号相同，结果也可能变化。请在模块首页打开「诊断与反馈」并检测兼容性。

These are static checks of selected Bluetooth, Xiaomi Bluetooth, MiLink and Settings interfaces. Of 20 builds, 14 matched all selected interfaces and six have limitations. Component updates can change the result. Check **Diagnostics and feedback** on your phone.

- **匹配 / Match** 表示所查接口存在，实际显示、连接和播放仍需真机验证。Matching signatures do not establish runtime behavior.
- **模块 / Fallback** 表示缺少所查原生弹窗接口，符合弹窗设置时可回退到模块弹窗。The module can show its own pop-up when permitted by your settings.
- **旧版 / Legacy** 仅有部分控制接口。**精简 / Lite** 主要适配耳机详情图和「更多设置」。Legacy layouts offer partial controls. Lite support focuses on artwork and the shortcut to settings.

## HyperOS 3

| 设备 / Device | 系统 / Build | MiLink | 弹窗 / Pop-up | 卡片 / Card |
| --- | --- | --- | --- | --- |
| Xiaomi Civi 3 | `OS3.0.10.0.VMICNXM` | 17.1.1.3.2511131847 | 模块 / Fallback | 旧版 / Legacy |
| Xiaomi 15 | `OS3.0.307.0.WOCCNXM` | 17.2.2.0.2603231034 | 匹配 / Match | 匹配 / Match |
| POCO F8 Pro | `OS3.0.302.0.WPKMIXM` | 17.2.2.1.2604211938-global | 匹配 / Match | 匹配 / Match |
| Redmi Note 13 5G / 13R Pro | `OS3.0.11.0.VNQCNXM` | 17.1.2.0.liteV1.2512032112 | 模块 / Fallback | 精简 / Lite |
| REDMI Note 14 5G 国际版 | `OS3.0.304.0.WOQMIXM` | 17.2.2.0.liteV1.2604211936-global | 匹配 / Match | 精简 / Lite |
| Redmi Note 13 Pro+ 5G | `OS3.0.305.0.WNOCNXM` | 17.2.0.1.2601081906 | 匹配 / Match | 旧版 / Legacy |
| Redmi Note 12T Pro | `OS3.0.3.0.VLHCNXM` | 17.1.1.3.2511131847 | 模块 / Fallback | 旧版 / Legacy |
| POCO X6 Pro 国际版 | `OS3.0.10.0.WNLMIXM` | 17.1.1.1.2510132013-global | 模块 / Fallback | 旧版 / Legacy |
| Redmi K60 至尊版 | `OS3.0.305.0.WMLCNXM` | 17.2.2.0.2603231034 | 匹配 / Match | 匹配 / Match |
| Xiaomi 14T Pro 国际版 | `OS3.0.304.0.WNNMIXM` | 17.2.1.0.2603182041-global | 匹配 / Match | 匹配 / Match |

## HyperOS 4

| 设备 / Device | 系统 / Build | MiLink | 弹窗 / Pop-up | 卡片 / Card |
| --- | --- | --- | --- | --- |
| Xiaomi 15 | `OS4.0.5.0.XOCCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| REDMI K90 | `OS4.0.5.0.XPKCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| REDMI Turbo 4 | `OS4.0.5.0.XOJCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| REDMI K80 至尊版 | `OS4.0.4.0.XONCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| REDMI K Pad 平板 | `OS4.0.4.0.XAOCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| Xiaomi 15T Pro 欧版 | `OS4.0.7.0.XOSEUXM` | 18.2.0.11.2608151637-global | 匹配 / Match | 匹配 / Match |
| REDMI Turbo 5 Max | `OS4.0.5.0.XPLCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| REDMI K90 Max | `OS4.0.7.0.XAACNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| REDMI K90 至尊版 | `OS4.0.11.0.XHPCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |
| Xiaomi MIX Fold 4 | `OS4.0.2.0.XNVCNXM` | 18.2.0.12.2608172246 | 匹配 / Match | 匹配 / Match |

[接口快照 / Snapshots](../tools/hyperos-samples.json) · [离线检查 / Reproduce the checks](../tools/hyperos-compat.md)
