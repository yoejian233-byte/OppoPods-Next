# 澎湃 OS 3 / 4 兼容性检测

适用 Xiaomi、Redmi 和 POCO，Android 15 起，LSPosed API 101 起。按系统主版本决定是否加载，再核对具体组件接口。系统组件可能独立升级，同一机型的旧报告不能证明升级后的兼容性。

## 手机端

首页「系统兼容性」可手动查询。只询问四个作用域中已经运行的进程，约 1.8 秒后汇总。未收到回执也可能表示进程尚未启动、仍在运行旧模块，或无法传递发送者身份。界面进程和主进程分开响应。「作用域已启用」、蓝牙服务响应、各组注册数量及实际设备行为是四种证据。注册数仅统计通用包装器，原生弹窗的专门回调另看窗口状态。

分享前可以查看文本。报告包含手机型号、系统和框架版本、模块及组件版本、作用域和进程注册摘要。没有自动上传，不附原始日志、蓝牙地址、耳机名称或用户账号。分享由用户通过系统分享面板完成。

## 电脑端复跑

在仓库根目录执行，Python 3.10 以上，无需连接手机。

```sh
python -B -X utf8 tools/hyperos_compat.py
python -B -X utf8 tools/test_hyperos_compat.py
```

[HTML 报告](../outputs/hyperos-compat/index.html)和 [JSON 明细](../outputs/hyperos-compat/results.json)分别用于浏览和自动检查。默认命令读取 [20 份经过筛选的接口快照](hyperos-samples.json)，不下载固件，不运行 APK。快照仅保留检查涉及的定义、继承关系、资源名、组件版本、机型信息及 SHA-256。状态偏离预期、样本不全或有未匹配项时返回非零。工具测试覆盖错误参数、返回类型、静态方法、继承字段、部分组件缺失及错误降级。

## 天玑与跨版本样本

2026-12-21 新增 15 份固件，其中 13 份为天玑机型。含原有样本，澎湃 3 和 4 各 10 组。每个固件算一组，共用固件的销售型号不重复计数。机型、原始包链接、回退范围见[分机型记录](../outputs/OppoPods-HyperOS34-MTK.md)。

- LE 回调检查断开请求、ACL 状态、组音量、地址映射、组控制和启动入口。按实际声明区分两套 ACL 参数与两套音量参数。不要仅按 Android 或芯片型号推断。
- MiLink 17.1 旧版及 17.2.0 过渡版走 HeadSetsDetail。缺少专用控件时，仅在已确认的布局上补充模块控件。17.2.0 的通用卡片和内部控件必须成对出现。
- MiLink Lite 检查 BluetoothCardView、设备类型、绑定方法、标题、图片及更多设置。精简卡片不提供完整的原生耳机面板。17.1 Lite 的图片资源名原文为 circulate_bluetooth_card_iamge，17.2 Lite 为 circulate_bluetooth_card_image。未确认设备类型与唯一地址时保留系统行为。
- 快照只记录被检查的声明和少量元数据。不同地区可能使用相同 APK，详情报告列出每个文件的 SHA-256。查验结果按固件统计，不把 APK 数量解释为独立设备数量。

## 加入新版本

准备一个系统版本的四个 APK，命名为 `com.android.bluetooth.apk`、`com.xiaomi.bluetooth.apk`、`com.milink.service.apk` 和 `com.android.settings.apk`。APEX 需要先取出内层 Bluetooth.apk。保留小米蓝牙 APK 内的 Qigsaw 插件。使用本机 Android SDK 的 aapt2。

```sh
python tools/hyperos_compat.py --apk-dir /tmp/xiaomi15 --model "Xiaomi 15" --os OS4.0.5.0.XOCCNXM --aapt2 /opt/androidsdk/build-tools/37.0.0/aapt2 --snapshot /tmp/new-sample.json
```

新扫描结果在 `outputs/hyperos-scan/`，也可用 `--out` 指定目录。操作系统版本与型号由采样者填写，需与固件元数据核对。新增快照使用独占创建，避免覆盖已审核样本。核对缺失项和源码后手动添加 expected 状态，再加入快照库。更新检查项时需重新扫描相关原件，旧快照未收录的符号无法判定。原件仅保存在本机，不纳入补丁。

本轮 80 个原件位于 Windows 的 %LOCALAPPDATA%\OppoPods\HyperOS-samples，每个版本号对应一个目录。全量复查须在有原件的一端运行。将 WSL 中的样本目录设为 HYPEROS_SAMPLE_DIR，将 SDK 目录设为 ANDROID_HOME。四个组件按包名读取，重新计算包摘要并对比快照，改变文件或替换同版本 APK 都会报错。

```sh
python3 tools/hyperos_compat.py --verify-library "$HYPEROS_SAMPLE_DIR" --aapt2 "$ANDROID_HOME/build-tools/37.0.0/aapt2"
```

Windows 映射盘在 WSL 不可见时，可把 tools 下的 hyperos_compat.py 与 hyperos-samples.json 一起复制到独立临时目录，再在该目录运行并指定 --out。

## 证据边界

- 扫描器从 DEX 的类定义读取实际声明，区分静态和实例方法、参数及返回类型。原生弹窗同时检查预加载插件、父类字段和资源名。仅检查列出的核心入口，不覆盖全部反射路径、动态下载插件、Android Framework 行为或渲染结果。
- 匹配表示所选声明存在。模块回退表示系统 FastConnect 服务缺少所需接口。部分接口表示旧版 MiLink 缺少部分状态或控制入口。旧版控件依赖运行中的实际视图层级与唯一耳机地址。无样本和未匹配均需复核。
- 兼容保护只覆盖模块自身的接入点和已包装的异步任务。连续三次异常会在本进程暂停对应回调，进程重启后重新探测。无法捕获 native 崩溃、系统进程被杀或所有异步异常。原生弹窗不按超时盲目补弹，桌面限制无法确定时不展示。
- 进一步验收需观察开合盖与重开、两副耳机切换、详情页滚动、非目标设备、真实音频和重启恢复。LC3、LHDC、双耳音量和双设备策略都需要相应硬件。耳机协议另跑 [虚拟耳机测试](virtual-earbuds.md)。
