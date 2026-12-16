param([string]$UnsignedApk = "$PSScriptRoot/app/build/outputs/apk/release/app-release-unsigned.apk")
$ErrorActionPreference = "Stop"
if (!(Test-Path -LiteralPath $UnsignedApk)) { throw "Build :app:assembleRelease first." }
$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = "$env:LOCALAPPDATA/Android/Sdk" }
$buildTools = Get-ChildItem "$sdk/build-tools" -Directory | Where-Object {
    (Test-Path "$($_.FullName)/apksigner.bat") -and $_.Name -match '^\d+\.\d+\.\d+$'
} | Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (!$buildTools -or !$env:JAVA_HOME) { throw "Set JAVA_HOME and install Android build-tools." }
$keys = Join-Path $PSScriptRoot ".signing"
$out = Join-Path $PSScriptRoot "releases"
$null = New-Item -ItemType Directory -Force -Path $keys,$out
$keystore = Join-Path $keys "mymv.p12"
$protectedPass = Join-Path $keys "mymv-password.dpapi"
try {
    if (!(Test-Path $protectedPass)) {
        if (Test-Path $keystore) { throw "Restore the password for the existing signing key." }
        $random = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($random) } finally { $rng.Dispose() }
        $secret = ConvertTo-SecureString ([Convert]::ToBase64String($random)) -AsPlainText -Force
        ConvertFrom-SecureString $secret | Set-Content -Encoding ascii -LiteralPath $protectedPass
    } elseif (!(Test-Path $keystore)) { throw "Restore the existing keystore before signing an update." }
    $secret = ConvertTo-SecureString (Get-Content -Raw $protectedPass).Trim()
    $env:MYMV_SIGN_PASS = [Net.NetworkCredential]::new("",$secret).Password
    if (!(Test-Path $keystore)) {
        & "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -alias mymv -keyalg RSA -keysize 3072 -validity 10000 -storetype PKCS12 -keystore $keystore -storepass:env MYMV_SIGN_PASS -dname "CN=MyMV Development"
        if ($LASTEXITCODE) { throw "Key generation failed." }
    }
    $gradleFile = Join-Path $PSScriptRoot "app/build.gradle.kts"
    $versionMatch = Select-String -LiteralPath $gradleFile -Pattern 'versionName\s*=\s*"([^"]+)"' | Select-Object -First 1
    if (!$versionMatch) { throw "Cannot read versionName from app/build.gradle.kts." }
    $version = $versionMatch.Matches[0].Groups[1].Value
    $apk = Join-Path $out "MyMV-$version.apk"
    & "$($buildTools.FullName)/apksigner.bat" sign --ks $keystore --ks-key-alias mymv --ks-pass env:MYMV_SIGN_PASS --out $apk $UnsignedApk
    if ($LASTEXITCODE) { throw "Signing failed." }
    & "$($buildTools.FullName)/apksigner.bat" verify --verbose --print-certs $apk
    if ($LASTEXITCODE) { throw "Verification failed." }
} finally {
    Remove-Item Env:MYMV_SIGN_PASS -ErrorAction SilentlyContinue
}
