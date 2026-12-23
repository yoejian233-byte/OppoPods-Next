# Run with PowerShell 7 under the Windows account that owns the signing key.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string] $UnsignedApk,
    [Parameter(Mandatory)][string] $OutputApk,
    [Parameter(Mandatory)][string] $ApkSignerJar
)
$ErrorActionPreference = 'Stop'
$vault = Join-Path $env:LOCALAPPDATA 'OppoPods\Signing'
$key = Join-Path $vault 'OppoPods-release.p12'
$pin = (Get-Content -Raw -LiteralPath "$PSScriptRoot/release-cert.sha256").Trim()
$src = (Get-Item -LiteralPath $UnsignedApk).FullName
$jar = (Get-Item -LiteralPath $ApkSignerJar).FullName
$dest = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
if (Test-Path -LiteralPath $dest) { throw "Refusing to overwrite $dest" }
if ($pin -notmatch '^[a-f0-9]{64}$') { throw 'Invalid release certificate pin' }
$stage = "$dest.$([guid]::NewGuid().ToString('N')).tmp"
try {
    $secret = Get-Content -LiteralPath "$vault/password.dpapi" | ConvertTo-SecureString
    try {
        $env:OPPOPODS_SIGN_PASS = [Net.NetworkCredential]::new('', $secret).Password
        $options = @('sign', '--ks', $key, '--ks-type', 'PKCS12', '--ks-key-alias', 'oppopods-release',
            '--ks-pass', 'env:OPPOPODS_SIGN_PASS', '--v4-signing-enabled', 'false',
            '--v2-signing-enabled', 'true', '--v3-signing-enabled', 'true', '--out', $stage, $src)
        & java.exe -jar $jar @options
        if ($LASTEXITCODE) { throw 'Signing failed' }
    } finally {
        Remove-Item Env:OPPOPODS_SIGN_PASS -ErrorAction SilentlyContinue
        $secret.Dispose()
    }
    $check = & java.exe -jar $jar verify --verbose --print-certs $stage
    if ($LASTEXITCODE -or $check -notcontains "Signer #1 certificate SHA-256 digest: $pin" -or
        $check -notcontains 'Number of signers: 1' -or
        !($check -match '^Verified using v3 scheme .*: true$')) {
        throw 'Invalid APK signature, unexpected signer or missing v3 signature'
    }
    [IO.File]::Move($stage, $dest)
    $check
    Get-FileHash -LiteralPath $dest -Algorithm SHA256
} finally {
    if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage }
}
