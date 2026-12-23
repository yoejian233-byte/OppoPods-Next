# 临时录制组件

日常回归只需运行 `python tools/virtual_earbuds.py`。这里的 Android Instrumentation 专用于重新采集，启动时会短暂重启 OppoPods App。仅在已获用户同意的测试机上使用，使用与目标 Debug App 相同的调试签名、可用的 run-as 和模块已有的 RFCOMM 日志入口。无需开启 HCI snoop 或重载蓝牙。

## 录制步骤

1. Linux 或 WSL 下用 JDK 22、Android SDK 37.2 和 Build Tools 37.0.0，在项目根目录执行 `bash tools/earbud_capture/build.sh /tmp/oppopods-capture.apk`。签名来自该环境的 Android 调试密钥。下列命令在能访问 APK 和手机的 Bash 环境中执行。先将 `ANDROID_SERIAL` 指向目标测试机，确保未安装同名录制包且没有上次遗留的同名文件。
2. 先连接一副目标耳机，使蓝牙进程已注册日志接收器。仅识别蓝牙名称 OPPO Enco X3、OPPO Enco Clip2。启动后命令会持续等待。

```bash
adb install -t /tmp/oppopods-capture.apk
adb shell am instrument -w moe.chenxy.oppopods.capture/.Capture
```

3. 第二个终端选择同一台手机，执行下方命令，保持手机解锁及 App 前台。等至少两秒，再让目标耳机合盖、重新开盖，留出足够时间读到固件及产品编号。需要第二副时依次操作。采集仅接收指定类型的应用层帧，最多 3000 帧，最长 20 分钟。

```bash
adb shell am start -n moe.chenxy.oppopods/.LauncherActivity
```

4. 最后一副保持在线。触发结束，让组件关闭日志订阅。等第一终端收到成功结果和非零帧数后再导出，使用新的本地文件名避免覆盖。注意旧版 Windows PowerShell 的文本重定向可能产生 UTF-16，下例使用 Bash。

```bash
adb shell run-as moe.chenxy.oppopods touch files/oppo-lab-capture.tsv.stop
# 等待录制结束
adb exec-out run-as moe.chenxy.oppopods cat files/oppo-lab-capture.tsv > capture.tsv
python3 tools/earbud_capture/import_trace.py capture.tsv reviewed.tsv
```

5. 核对本地文件保存成功后，只清理本次生成的两份手机临时文件和测试组件。若录制中断，同样核实订阅、文件和卸载状态。保留 OppoPods 本体。

```bash
adb shell run-as moe.chenxy.oppopods rm -f files/oppo-lab-capture.tsv files/oppo-lab-capture.tsv.stop
adb uninstall moe.chenxy.oppopods.capture
```

## 样本审核

导入器拒绝订阅后前 1.5 秒内的可疑积压、非单帧、未审核命令、乱序时间、配对缺失及身份不符。若有积压，保留原始文件，在副本中只提取可确认来源的新会话后再审核。不要编造帧来补足录制。录制器与导入器均以本轮样本为范围，导入器更严格，新固件和新命令需要单独审核。输出文件必须不存在。

入库前人工检查仅包含预期状态、固件和协议数据。勿放入用户设备地址、主机列表、用户自定义名称、未筛选日志或签名文件。通过导入后仍需补充 JVM 回放断言。

## 控制样本

组件本身不发送控制命令。确认可操作手机、设备和恢复计划后，记录初始状态，在 App 内操作。双设备开关可能断开另一台音源，空间音频与 Hi-Res 互斥可能触发重连。每次切换都等应答与回读，最后检查原设置。X3 需区分在盒拒绝和佩戴成功。Clip2 仅操作其显示的功能。

控制样本使用 `python3 tools/earbud_capture/import_trace.py --controls capture.tsv reviewed-controls.tsv`。默认导入路径仍拒绝写入帧。新选项额外接收本轮审核过的降噪、EQ、空间、双设备及 Hi-Res 控制帧。遇到历史积压先单独核实边界，不要按本次旧帧数量固定截断。采集可以从已连接的设备开始，导入前确认各自至少有一次包含产品编号和固件的握手。完整日志和仅供排查的中间文件不放入项目。
