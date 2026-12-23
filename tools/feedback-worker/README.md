# OppoPods 兼容性反馈

用户从首页进入「诊断与反馈」，点击「预览反馈报告」即可生成快照，再确认上传或导出 JSON。收到上传回执后预览自动关闭，最近的反馈编号及复制入口显示在系统兼容性卡片上。重新检测会生成新的快照和请求编号。同一次上传的重试使用原快照和编号。

报告包含系统、框架、模块和四个目标组件的版本，以及作用域、进程回执、Hook 注册量和已知接口状态。新版的 `diagnostics` 附带最多八条最近七天的错误记录。Java 闪退可在重开 App 后带上异常类型、直接原因和受限堆栈。系统记录到的原生闪退和 ANR 提供退出分类。模块 Hook 异常记录异常类、方法和行号。RFCOMM 连接及收发异常、受覆盖的功能控制拒绝、超时和读回异常记录操作编号与可用的返回码。正在运行的宿主通过现有的身份验证回执提供记录。每个宿主在自己的应用私有目录保留少量事件供重启后查询。

报告排除异常消息、堆栈文件名、原始系统日志和协议帧、蓝牙地址、用户自定义设备名及配置。采集事件留在本地，只有用户确认后才发送。若宿主未运行或未加载支持反馈的模块版本，预览仍显示查询状态。报告没有诊断事件时，`diagnostics` 为空数组。

## 电脑端验证

在本目录执行以下命令，需要 Node.js 和 npm。

```sh
node --test worker.test.mjs
npx wrangler@4.177.0 deploy --dry-run
npx wrangler@4.177.0 dev --local --ip 127.0.0.1 --port 8787
```

在另一个终端将反馈 JSON 发送到本地。每份报告生成一个去掉连字符的小写 UUID v4 放入 `X-Report-Id`。重复提交同一份报告时复用该值，可以确认客户端超时前已经写入的报告。

```sh
curl --data-binary @OppoPods-feedback.json -H 'Content-Type: application/json' \
  -H 'X-Report-Id: 123456781234423482341234567890ab' http://127.0.0.1:8787/v1/reports
npx wrangler@4.177.0 r2 object get oppopods-feedback/OP-123456781234423482341234567890AB.json --local
```

在仓库根目录用项目对应的 Gradle 与 Android SDK 环境运行 App 和核心库单测。

```sh
./gradlew :app:testDebugUnitTest :melody-core:testDebugUnitTest :app:assembleDebug
```

## 启用线上接收

1. 验证 Cloudflare 上的 `rivet.xin` 区域已启用。在同一账户创建私有 R2 桶 `oppopods-feedback`。关闭 `r2.dev` 和桶自定义域名，为存储桶的 `OP-` 前缀设置 30 天的生命周期。 [R2 访问设置](https://developers.cloudflare.com/r2/buckets/public-buckets/) · [生命周期](https://developers.cloudflare.com/r2/buckets/object-lifecycles/)
2. 进入本目录登录 Wrangler 并部署。配置仅绑定 `https://feedback.rivet.xin`，关闭 `workers.dev` 和预览地址。 [Worker 自定义域名](https://developers.cloudflare.com/workers/configuration/routing/custom-domains/)

```sh
npx wrangler@4.177.0 login
npx wrangler@4.177.0 deploy
```

3. 回到仓库根目录，把真实的 HTTPS 地址传给 Gradle。未设置时 App 保留导出功能，上传按钮禁用。Windows 原生构建可把 `./gradlew` 换成 `./gradlew.bat`。

```sh
./gradlew :app:assembleDebug -POPPOPODS_FEEDBACK_ORIGIN=https://feedback.rivet.xin
```

客户端只需要接收地址，Cloudflare 账号和存储凭据保留在维护端。一次请求最多 16 KiB。Worker 按来源限流，仅接受 `POST /v1/reports`，兼容报告格式 v1 和 v2，并校验字段后将 JSON 写入私有 R2。限流只在接收端使用请求来源，R2 对象不附带 IP。反馈编号只是对象名，公开接口没有按编号读取或列出报告的权限。升级线上格式前，先让 fnOS 收件脚本兼容两个版本。

## fnOS 归档

将 `fnos/` 中的文件装到专用运行目录 `~/.local/share/oppopods-feedback`。在同目录以 `python3 -m venv venv` 建立环境并用 `venv/bin/python -m pip install -r requirements.txt` 安装依赖。服务单元和定时器放入 `~/.config/systemd/user/`。

以仅归档用户可读的权限 `0600` 在 `~/.config/oppopods-feedback/r2.env` 配置 `OPPOPODS_R2_ENDPOINT`、`AWS_ACCESS_KEY_ID`、`AWS_SECRET_ACCESS_KEY`。R2 凭据仅限 `oppopods-feedback` 的 **Object Read only**，端点使用 Cloudflare 给出的账户级 S3 HTTPS 地址。凭据文件不随源码、发布产物或运行日志共享。[R2 凭据](https://developers.cloudflare.com/r2/api/tokens/)

```sh
systemctl --user daemon-reload
systemctl --user start oppopods-feedback.service
systemctl --user enable --now oppopods-feedback.timer
journalctl --user -u oppopods-feedback.service -n 20
```

服务每 5 分钟主动拉取，按编号归档至运行目录 `reports/`，保留 90 天。只连接 R2，不提供监听端口。可用 `python3 tools/feedback-worker/smoke_test.py --diagnostics` 从仓库根目录提交一份合成故障报告，再核对该编号在 R2 和 fnOS 的 SHA-256。省略 `--diagnostics` 验证旧格式，加 `--local` 测试本机 Wrangler。

## 按编号查报告

在飞牛登录归档账号，用完整反馈编号查找对应文件。将命令中的示例编号替换为用户提供的编号。

```sh
python3 -m json.tool ~/.local/share/oppopods-feedback/reports/OP-123456781234423482341234567890AB.json
```

`components` 用来确认宿主版本和回执，`diagnostics` 用来查定位信息。事件带有产生它的模块 `versionCode`，可用对应签名版本的私有 R8 映射还原混淆后的栈帧。命令号与状态码均为 JSON 十进制整数。

登录 Cloudflare 控制台，打开 **R2 → oppopods-feedback**，按完整的 `<反馈编号>.json` 对象键定位并下载。也可从已登录的维护电脑直接取回。 [R2 下载对象](https://developers.cloudflare.com/r2/objects/download-objects/)

```sh
npx wrangler@4.177.0 r2 object get oppopods-feedback/OP-123456781234423482341234567890AB.json --remote
```
