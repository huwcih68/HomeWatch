# Sign an already-built APK with the existing private Windows release key.
# Never generate a replacement key when the original is unavailable.
[CmdletBinding()]
param(
    [string]$SigningDirectory = (Join-Path $HOME '.android\homewatch-signing'),
    [string]$Sdk = (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $root 'app\build\outputs\apk\release\app-release-unsigned.apk'
$store = Join-Path $SigningDirectory 'follow-release.p12'
$password = Join-Path $SigningDirectory 'keystore-password.txt'
$tools = Join-Path $Sdk 'build-tools\36.0.0'
$signer = Join-Path $tools 'apksigner.bat'
$align = Join-Path $tools 'zipalign.exe'
$dir = Join-Path $root 'build'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
$output = Join-Path $dir 'Follow.apk'
$temp = Join-Path $dir ('Follow-' + [guid]::NewGuid().ToString('N') + '.apk')
foreach ($file in $apk, $store, $password, $signer, $align) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing file $file" }
}
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr' }
try {
    & $signer sign --ks $store --ks-key-alias follow-release --ks-pass "file:$password" --v4-signing-enabled false --out $temp $apk
    if ($LASTEXITCODE) { throw 'APK signing failed' }
    $result = & $signer verify --verbose --print-certs $temp
    if ($LASTEXITCODE) { throw 'APK verification failed' }
    $expected = '97ef60306270b57f70c834002fe3c347d5f4396ca11192c2eec1cd855e63d576'
    if (-not ($result -match "^Signer #1 certificate SHA-256 digest: $expected$")) {
        throw 'APK signer does not match the release certificate registered in Firebase.'
    }
    & $align -c -P 16 4 $temp
    if ($LASTEXITCODE) { throw 'APK alignment check failed' }
    Move-Item -LiteralPath $temp -Destination $output -Force
    Get-FileHash -LiteralPath $output -Algorithm SHA256
} finally {
    if (Test-Path -LiteralPath $temp -PathType Leaf) { Remove-Item -LiteralPath $temp }
}
