# OppoPods 正式版构建

先核对 `app/build.gradle.kts` 中的版本号和版本代码。以下流程适用于当前维护者的证书。正式包保留原应用 ID，旧 Debug 版和其他证书签发的包无法直接覆盖升级。

## 构建与校验

从对应 Git 标签检出源码，使用 Android SDK 和项目 Gradle Wrapper。正式反馈地址通过 Gradle 属性注入，未提供时保留本地导出。默认构建生成未签名 APK，Debug 和 releaseFast 不使用正式签名。四个 Gradle 属性 KEYSTORE_FILE、KEYSTORE_PASSWORD、KEY_ALIAS、KEY_PASSWORD 仅供已有安全注入环境使用，缺项会中止配置。下列独立签名流程不需要配置这些属性。

```sh
./gradlew clean :app:testDebugUnitTest :melody-core:testDebugUnitTest \
  :app:testReleaseUnitTest :melody-core:testReleaseUnitTest \
  :app:assembleRelease :app:lintRelease :melody-core:lintRelease :app:assembleDebug \
  -POPPOPODS_FEEDBACK_ORIGIN=https://feedback.rivet.xin
python3 -B tools/test_hyperos_compat.py
python3 -B tools/hyperos_compat.py
```

Windows 上在原签名账户内运行 PowerShell 7，使用可信 Android SDK Build Tools 的 apksigner.jar。目标文件必须尚不存在。如果网络共享上的脚本受执行策略限制，请先将审核过的 sign_release.ps1 和 release-cert.sha256 一起复制到本地目录，核对文件摘要后从本地执行。

```powershell
./tools/sign_release.ps1 -UnsignedApk ./app/build/outputs/apk/release/app-release-unsigned.apk -OutputApk ./OppoPods-2.4.3-release.apk -ApkSignerJar "$env:ANDROID_HOME/build-tools/36.0.0/lib/apksigner.jar"
```

在装有 SDK 的 Linux 或 WSL 中复核。版本变化时同步调整参数。工具验证证书、签名、APK 和原生库对齐、版本、ABI、资源、组件和模块入口。证书指纹在 `tools/release-cert.sha256`，不得为绕过验签而更新。每版私下归档 `app/build/outputs/mapping/release`，其中的 mapping.txt 用于还原对应版本崩溃堆栈。

```sh
python3 -B tools/verify_release.py OppoPods-2.4.3-release.apk \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" --version 2.4.3 --code 34
```

## 签名保管

本机密钥库和 DPAPI 密文在 Windows 当前用户的 `%LOCALAPPDATA%\OppoPods\Signing`。仅复制这两个文件不能保证重装后可用。迁移或重装前，在原账户本地交互式 PowerShell 中运行以下示例，将路径改为自己的离线保管位置。keytool 会提示设置独立的备份口令。将口令在密码管理器中单独保管，切勿将密钥、密文或口令上传到仓库。验证备份证书的 SHA-256 与上述指纹相同。

```powershell
$vault = Join-Path $env:LOCALAPPDATA 'OppoPods\Signing'
$backup = 'E:\OppoPods-offline.p12'
if (Test-Path -LiteralPath $backup) { throw '目标已存在' }
$secret = Get-Content -LiteralPath "$vault/password.dpapi" | ConvertTo-SecureString
try {
    $env:OPPOPODS_SIGN_PASS = [Net.NetworkCredential]::new('', $secret).Password
    keytool.exe -importkeystore -srckeystore "$vault/OppoPods-release.p12" -srcstoretype PKCS12 -srcstorepass:env OPPOPODS_SIGN_PASS -destkeystore $backup -deststoretype PKCS12
    if ($LASTEXITCODE) { throw '导出失败' }
} finally {
    Remove-Item Env:OPPOPODS_SIGN_PASS -ErrorAction SilentlyContinue
    $secret.Dispose()
}
keytool.exe -list -v -keystore $backup -alias oppopods-release
```
