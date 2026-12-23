# OppoPods 虚拟耳机测试

从项目根目录运行 `python tools/virtual_earbuds.py`。Windows 默认使用 WSL Ubuntu-24.04、/opt/androidsdk、WSL 用户的 JDK 22 和离线 Gradle 缓存。脚本使用独立临时目录，包含未跟踪的 app、melody-core 源码，仅在副本中跳过指定 Oracle JDK 25 的守护进程配置。关闭脚本前请等临时目录清理完成。

已配置项目原生 Gradle 环境时可用 `python tools/virtual_earbuds.py --native`。Linux 默认走原生构建，需满足仓库的 Gradle JVM 和 Android SDK 配置。Python 要求 3.10 或更高，无第三方包。

- 成功后打开 [离线报告](../outputs/virtual-earbuds/index.html)。搜索支持名称、六位产品编号和带 0x 前缀的编号。筛选器支持仅失败、固件门槛、SPP、资料来源和部分功能。固件选择器展示本次实际跑过的模拟数据，不会向耳机发送指令。
- 同目录 `results.csv` 用于表格筛选，`results.json` 包含每组版本的具体结果。若测试失败并产出报告，新报告在 `outputs/virtual-earbuds-failed/`。以命令退出状态为准，编译失败不会刷新报告。
- 也可以在原生 Gradle 环境直接执行 `bash gradlew :app:testDebugUnitTest --tests 'moe.chenxy.oppopods.virtual.*Test' --rerun`。产物在 `app/build/reports/virtual-earbuds/`。常规单测包含该批次。单独修改 JSON 资产后用脚本强制重跑，避免复用 Gradle 缓存。

## 如何看覆盖范围

测试源码在 `app/src/test/java/moe/chenxy/oppopods/virtual/`，数据和离线模板在 `app/src/test/resources/virtual/`。它们只用于本地 JVM 测试。无需安装 APK、连接手机或启用模块。

1. `VirtualEarbudsTest` 遍历 device_models.json，按产品编号查项目内欢律白名单，使用 DeviceModelRegistry 合并配置。读取 2026-12-16 机型表冻结的 29 列 TSV，逐项比较，并报告新增、重复、缺失或不一致。每个编号独立记录，先导出报告，再由 Gradle 判失败。
2. `LabScenarios` 执行 App 和 MiLink 的功能判断、智能音量声明与回读组合、LC3/双连策略、合成 BLE 身份及配色校验。T1、T2、O1 额外执行开合盖和窗口标识检查。OnePlus 按项目现行规则单独检查合盖判断。广播使用合成的标准字段，配色包括默认回退值，未下载或渲染远程图片。
3. 仅声明 SPP 的条目使用 `VirtualEarbud` 和真实 MelodySessionManager。模拟端分块返回 OPOv1 帧，测试身份、MTU、开关写入与回读、未知开关拒绝、适用的降噪、空间模式、EQ、合成电量及断开清理。有盒机型另测佩戴和合盖。这里主动按场景发送指令，不执行完整的手机系统连接流程。未声明 SPP 的设备仍检查软件配置，报告不会将跳过的控制项目记为通过。
4. `FirmwareScenarios` 以项目中的 EQ、个性化降噪和多设备管理门槛为准。包含耳机版本未知、低版本、高版本、门槛前后、左右耳一高一低及盒版本干扰。X3 与 Clip2 另有已知版本号组合。未声明 SPP 的型号只走能力筛选，不伪造控制链路。

## 维护

调整配置或支持新机型时，先查看失败报告中的字段、原值和新值。核实资料后仅更新 `baseline.tsv` 中应变的部分，保留原始列序。测试不会根据现行源码重写预期。新协议需要在模拟端明确实现，未知指令默认拒绝。若单独增加新的检查组，同时更新报告中的检查名称和文档。

每个编号通过代表软件在指定输入下符合预期。模拟端按项目能力生成部分响应。模型资料若本身有误，仍需对照真实协议样本。该阶段不覆盖 Android 蓝牙栈、真实 RFCOMM 连接、系统窗口渲染、物理传感器、射频延迟、声学效果或固件特有行为。

## X3 和 Clip2 实录回放

同一脚本还会运行 `RecordedProtocolTest`。打开 [真实协议回放](../outputs/virtual-earbuds/replay.html) 或读取同目录的 `replay.json`。页面支持切换设备、筛选推送、按命令或帧内容搜索、跳转配对帧、逐帧和变速播放。各报告仅通过相对链接互通，所有数据已内嵌，直接用浏览器打开即可。运行和浏览均无需手机。

- 真实输入在 `app/src/test/resources/virtual/x3-clip2.tsv`。首帧从 0 毫秒算起，列为相对时间、产品编号、方向、OPOv1 应用帧。时间取自 App 接收广播，TX 来自模块发送日志，RX 经模块重新编码。样本经过筛选，只覆盖本次录到的命令与固件，不用于计算链路延迟。
- `RecordedLink` 通过内存传输接入 MelodySessionManager，关闭客户端自动握手，按录制的 TX 包发送并逐字节校验编码。按设备、命令和序号匹配真实响应，使用回调推进，不依赖睡眠。接收端另外经过 App 解析器和机型规则断言。重新协商 MTU 时重新建立对应会话，断开时检查未决请求。
- 第一遍按原始顺序处理，第二遍人为交错两副耳机并逐字节送入 RX。交错顺序用于隔离测试，不代表同一时刻的实机操作。另测截断帧、错误序号及正确响应恢复。页面展示第一遍的事件，播放控件仅供浏览，真正的协议断言在 JVM 上运行。
- `0x8200` 两机均返回 9 种通知，App 过滤高位扩展事件后注册 6 种。核心库会自动生成一次 9 项注册，回放时独立检查并隔离，未计入实录，未伪造响应。回放检验既有请求与解析结果，无法证明手机会主动发出相同的完整指令序列。
- 新样本请参考 [临时录制组件](earbud_capture/README.md)。先审核再以新的文件名保存。新增录制需要相应的设备、时间线与固件断言，不能直接用新文件替换当前基准。

## 实际控制写入与回读

运行同一脚本后打开 [控制与回读](../outputs/virtual-earbuds/controls.html)。默认仅显示写入及其应答、相关推送和查询。下拉列表可选单次操作或完整录制。每个型号仅代表本次固件。`controls.json` 保存完整的本轮时间线，`step` 为所属操作。控制和握手是两段独立录制，各自从 0 计时。

`RecordedControlTest` 读取 `x3-clip2-controls.tsv`，按录制顺序和逐字节两种方式经过内存链路。用 App 的机型降噪配置、协议构造函数和实际操作顺序检查 TX，关联每次写入的应答及后续专门查询，校验实际回读。推送可以早于应答。对 X3 智能降噪，实际强度推送单独处理。音质切换后的 MTU 协商会建立新会话。拒绝应答须与场景相符并且回读仍为关闭。故意修改一条 Clip2 EQ 回读的反例，检查成功应答无法掩盖错误状态。

2026-12-21 录制有 X3 21 次和 Clip2 11 次写入，包含空间音频互斥引发的 4 次 Hi-Res 写入。双设备仅录制连接功能开关，不含向具体主机切换音频。未向 Clip2 发送降噪、通透或头部跟踪命令。再次录制必须复核初始状态、恢复结果、固件、实际操作及机型能力，不得把这次的默认值当成其他用户或固件的默认值。

## 通用虚拟耳机引擎

仍使用项目根目录的 `python tools/virtual_earbuds.py`。型号页、CSV 和 JSON 现在包含本次握手模板、协议位图、实际经过的控制路径、写入和拒绝次数。可以筛选有本机实录、跨型号模拟、用过写入模板、仅配置写入、无写入路径、降噪位不同及未声明 SPP。各筛选条件可能交叉。

- `ProtocolSamples.kt` 从两份 TSV 加载应用帧。按设备和写入边界提取控制应答，使用命令、序号匹配关联查询和应答，并保留应答前后的推送。X3 与 Clip2 的 32 组控制样本保持独立，不从报告反向读取测试结果。增加采样设备时需要审核动作划分、载荷、事件以及各自的拒绝条件。
- `VirtualEarbud.kt` 为每一条会话维护固件、开关、EQ、空间和降噪状态，响应当前序号，通过真实编解码器和分块内存管道传输。按空间和降噪能力选择握手格式，按具体指令选择控制模板。产品编号、配色、合法 EQ、可用项及最低固件来自目标型号。录制机型保留实际位图，其余只按模拟范围生成，未确认的 0x001C 不声明。通知注册仅选用本轮会产生的已录事件类别。目标缺少该能力时拒绝写入。降噪状态值根据目标的主模式、档位和别名转换。个别机型关闭和开启的选择位与 X3 相反。
- `EngineScenarios.kt` 通过会话监听器核对 EQ、降噪和空间推送、单耳局部电量、互斥及拒绝后状态。拒绝计数包括无效参数、不支持的指令、固件不满足、在盒限制及配置互斥。真正录到的在盒拒绝为 X3 的 0x0E，跨型号复用属于假设。一般非法输入使用模拟状态 1，未声称固件也会返回 1。
- `SampleEngineTest.kt` 逐操作比较 32 次输出的命令、载荷和推送顺序，并检验两副设备并发时的状态隔离。此检查用于确认引擎与来源样本一致，独立的硬件验证仍需真机。原始顺序回放、单字节分包及错误回读反例仍独立运行。
- `results.json` 中的 `engine` 仅在运行虚拟 SPP 会话时存在。`recorded` 表示有该编号的独立实录，`sampleWrites` 与 `generatedWrites` 分别为模板和纯配置生成的成功写入，`denied` 另计。`routes` 展示实际走过的模板，`noiseBits` 按关闭、降噪、通透、自适应、智能、轻度、中度、深度排列，-1 代表未配置。来源为“配置”的命令包括游戏、佩戴开关及自适应降噪。没有正向写入的设备仍检验身份、查询、推送、非法输入和断开。
- 该引擎仅在 JVM 单测中使用。协议形状来自 X3、Clip2，其他型号的实际固件行为未知。不会更新手机模块，也不模拟 Android 射频时序、音质、物理传感器或专有硬件行为。

## 基础控制与原 29 个编号

在报告中选择「原 29 项复核」，再按「已补写入测试」「仅外部功能入口」「缺少写入依据」核对。清单 [basic-29.tsv](../app/src/test/resources/virtual/basic-29.tsv) 独立保存服务、白名单命中、查找、快门、双击掩码和外部入口的预期值。请对照资料人工维护，避免用实际输出覆盖预期。全库的 1107 服务筛选独立于这 29 个编号。

- `BasicProfilesTest` 校验清单、产品编号与名称选择、服务重试、旧款 OnePlus 功能码和外部入口边界。`BasicControlScenarios.kt` 检验查找和按键，快门开关沿用通用开关的设置与回读。全程在内存中处理，不调用相机、响铃或外部应用。
- `reviewed29` 表示进入过这次复核，`service` 表示首选服务。虚拟会话的 `engine.doubleTap` 是可写的双击功能码，`engine.realmeLink` 是国内版 realme Link 入口标志。仅有此入口的设备不会计为写入成功。查找、双击和快门设置使用配置生成应答，尚无对应写入实录。

## realme Link 直控适配

在交互报告筛选「realme Link 直控适配」可查看 7 个编号。`engine.linkProfile` 表示有专门的直控配置，`engine.realmeLink` 仅表示能展示跳转入口。原 29 个编号固定不变，`basic-29.tsv` 的首选服务与双击掩码以及 `baseline.tsv` 的能力预期仅更新了这 7 行。

依据为 [PairFree 对 realme Link 5.8.811.2814 的协议整理](https://github.com/Omega-Destroyer/PairFree/blob/29a89bfcad628f4bc7c57b6d9bae848be78d5055/docs/oneplus/PROTOCOL.md)、[其逐型号数据](https://github.com/Omega-Destroyer/PairFree/blob/29a89bfcad628f4bc7c57b6d9bae848be78d5055/data/oneplus/realme.json) 和 [QuickBuds 对 5.5.514 的说明](https://github.com/MageshwarSV/QuickBuds/blob/5152a957461c644097eacca5a76362ac341a3e05/docs/PROTOCOL.md) 及[型号对照](https://github.com/MageshwarSV/QuickBuds/blob/5152a957461c644097eacca5a76362ac341a3e05/app/src/main/assets/models.json)。仅参考公开的互操作参数，自行实现。以上资料来自社区，未取得这 7 款的本地真机录制。

- `RealmeLinkProfiles.kt` 仅处理 realme 品牌、SPP、更多功能标志和明确编号都符合的配置。5 款优先 1101，失败回退 079A。T110 和 T01 使用 079A。普通操作无需外部 App。跳转优先国内版，仅有国际版时不带地址打开。对 052052 和 065052 留意地区别名和同号不同名。
- `RealmeLinkProfilesTest` 独立核对目标设备、手势码、厂商查询、降噪位、双设备和 EQ 分档。`BasicControlScenarios` 还验证单耳按键与双耳长按不会串写、颈挂式不写右耳、6 频段自定义 EQ 的编辑和容量边界。槽号从 16 起仅为虚拟设备的分配策略，生产代码使用设备回读值。未模拟物理音效或实际 Bluetooth 连接。

## realme Link 音效与模式循环

- 报告按「抗风噪」筛出 051412、052052，按「realme 动态音效」再包括 050C12。全部 7 款有独立的「realme Link 音效与降噪循环」检查，CSV 末列保留该结果。其他型号记为不适用。
- `LinkAudioTest` 固定分组、固件门槛、写入权限和拒绝样例。`LinkAudioScenarios` 经内存会话检查音量增强、单段与三段写入、回读、负数范围、拒绝及模式隔离。虚拟三段按 3、1、2 顺序报告且各段范围不同。真实写入只使用对应设备本次回读的范围。
- 这些命令属于配置模拟。贴合度测试仅校验能力门槛。MiLink 只允许新增加的专用抗风噪动作，不开放通用音效、开关控制权限。完整记录见 [增强功能报告](../outputs/OppoPods-realme-link-audio.md)。
