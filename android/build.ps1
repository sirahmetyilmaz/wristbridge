# Builds the wristbridge Android app ("Saat Paneli.apk") without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Uses only the Android SDK (platform 35, build-tools 35.0.0) and Android Studio's bundled JDK.
# -Public: leave out the pairing key and personal defaults (for an APK you share, e.g. a GitHub release).
param([switch]$Public, [string]$Version = "1.0")
$ErrorActionPreference = "Continue"   # tools print notes on stderr; failures are caught via exit codes
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\35.0.0"
$jar = "$sdk\platforms\android-35\android.jar"
$jdk = "C:\Program Files\Android\Android Studio\jbr\bin"
$env:JAVA_HOME = Split-Path -Parent $jdk
$env:PATH = "$jdk;$env:PATH"

function Invoke-Step($name, [scriptblock]$cmd) {
    Write-Host "== $name"
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$name failed ($LASTEXITCODE)" }
}

$b = "$here\build"
if (Test-Path $b) { Remove-Item -Recurse -Force $b }
New-Item -ItemType Directory -Force "$b\classes", "$b\dex", "$b\assets" | Out-Null

if ($Public) {
    Write-Host "== public build: no pairing key, no personal defaults"
} else {
    # Huawei pairing key from the PC panel (so the phone is recognised by the watch); kept out of the source tree
    $state = "$here\..\app\huawei_state.json"
    if (Test-Path $state) { Copy-Item $state "$b\assets\huawei_state.json" }
    # personal defaults (watch MAC, home location); not in the repository, see local_defaults.example.json
    $local = "$here\assets\local_defaults.json"
    if (Test-Path $local) { Copy-Item $local "$b\assets\local_defaults.json" }
}

Invoke-Step "aapt2 compile" { & "$bt\aapt2.exe" compile --dir res -o "$b\res.zip" }
# the source manifest has no package= (Gradle uses namespace); aapt2 needs it
(Get-Content AndroidManifest.xml -Raw) -replace '<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.saatpaneli">' |
    Set-Content "$b\AndroidManifest.xml" -Encoding utf8
Invoke-Step "aapt2 link" { & "$bt\aapt2.exe" link -o "$b\base.apk" -I $jar --manifest "$b\AndroidManifest.xml" -A "$b\assets" `
        --min-sdk-version 31 --target-sdk-version 34 --version-code 1 --version-name $Version "$b\res.zip" }

$src = Get-ChildItem -Recurse -Filter *.java src | ForEach-Object { $_.FullName }
Invoke-Step "javac" { & "$jdk\javac.exe" -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$jar;$bt\core-lambda-stubs.jar" -d "$b\classes" $src }

$classes = Get-ChildItem -Recurse -Filter *.class "$b\classes" | ForEach-Object { $_.FullName }
Invoke-Step "d8" { & "$bt\d8.bat" --release --min-api 31 --lib $jar --output "$b\dex" $classes }

Copy-Item "$b\base.apk" "$b\unsigned.apk"
Invoke-Step "add dex" { & "$jdk\jar.exe" uf "$b\unsigned.apk" -C "$b\dex" classes.dex }
Invoke-Step "zipalign" { & "$bt\zipalign.exe" -p -f 4 "$b\unsigned.apk" "$b\aligned.apk" }

# signing key: created once, reuse it so later builds install as updates
$ks = "$here\saatpaneli.jks"
$pwFile = "$here\keystore-parola.txt"
if (-not (Test-Path $ks)) {
    $pw = -join ((48..57) + (65..90) + (97..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    Set-Content -Path $pwFile -Value $pw -Encoding ascii
    Invoke-Step "keytool" { & "$jdk\keytool.exe" -genkeypair -keystore $ks -alias saat -keyalg RSA -keysize 2048 -validity 10000 `
            -storepass $pw -keypass $pw -dname "CN=Saat Paneli" -noprompt }
}
$pw = (Get-Content $pwFile -Raw).Trim()
Invoke-Step "apksigner" { & "$bt\apksigner.bat" sign --ks $ks --ks-pass "pass:$pw" --key-pass "pass:$pw" --out "$b\Saat Paneli.apk" "$b\aligned.apk" }
Invoke-Step "verify" { & "$bt\apksigner.bat" verify "$b\Saat Paneli.apk" }
Write-Host "OK -> $b\Saat Paneli.apk"
