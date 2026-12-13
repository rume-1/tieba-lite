param(
    [switch]$SetupOnly,
    [switch]$BuildOnly
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$ProjectDir = $PSScriptRoot
$ParentToolchain = Join-Path (Split-Path $ProjectDir -Parent) ".toolchain"
$Toolchain = if (Test-Path (Join-Path $ParentToolchain "jdk17\bin\java.exe")) {
    $ParentToolchain
} else {
    Join-Path $ProjectDir ".toolchain"
}
$JdkDir = Join-Path $Toolchain "jdk17"
$SdkDir = Join-Path $Toolchain "android-sdk"
$GradleHome = Join-Path $Toolchain ".gradle"
$AndroidUserHome = Join-Path $Toolchain ".android"
$TmpDir = Join-Path $Toolchain "tmp"
$DownloadDir = Join-Path $Toolchain "downloads"
$ReleaseDir = Join-Path $ProjectDir "release_apk"

foreach ($d in @($Toolchain, $GradleHome, $AndroidUserHome, $TmpDir, $DownloadDir, $ReleaseDir)) {
    if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}

# Isolate JDK / Android SDK / Gradle caches inside $Toolchain
$env:JAVA_HOME = $JdkDir
$env:ANDROID_HOME = $SdkDir
$env:ANDROID_SDK_ROOT = $SdkDir
$env:ANDROID_USER_HOME = $AndroidUserHome
Remove-Item Env:ANDROID_PREFS_ROOT -ErrorAction SilentlyContinue
Remove-Item Env:ANDROID_SDK_HOME -ErrorAction SilentlyContinue
$env:GRADLE_USER_HOME = $GradleHome
$env:TEMP = $TmpDir
$env:TMP = $TmpDir
$env:GRADLE_OPTS = "-Duser.home=$Toolchain -Djava.io.tmpdir=$TmpDir"

if (-not $BuildOnly) {
    # 1. Portable Temurin JDK 17
    $javaExe = Join-Path $JdkDir "bin\java.exe"
    if (-not (Test-Path $javaExe)) {
        Write-Host "[1/4] Fetching Temurin JDK 17 metadata..."
        $jdkApi = Invoke-RestMethod -Uri "https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse" -Headers @{"User-Agent"="Mozilla/5.0"}
        $jdkUrl = $jdkApi[0].binary.package.link
        $jdkZip = Join-Path $DownloadDir "temurin-jdk17.zip"
        Write-Host "[1/4] Downloading JDK 17 from $jdkUrl ..."
        Invoke-WebRequest -Uri $jdkUrl -OutFile $jdkZip
        $extractTmp = Join-Path $TmpDir "jdk_extract"
        if (Test-Path $extractTmp) { Remove-Item $extractTmp -Recurse -Force }
        Expand-Archive -Path $jdkZip -DestinationPath $extractTmp -Force
        $inner = Get-ChildItem -Path $extractTmp -Directory | Select-Object -First 1
        if (Test-Path $JdkDir) { Remove-Item $JdkDir -Recurse -Force }
        Move-Item -Path $inner.FullName -Destination $JdkDir -Force
        Remove-Item $extractTmp -Recurse -Force -ErrorAction SilentlyContinue
        Write-Host "[1/4] JDK 17 ready at $JdkDir"
    } else {
        Write-Host "[1/4] JDK 17 already present at $JdkDir"
    }

    # 2. Android SDK cmdline-tools
    $sdkManager = Join-Path $SdkDir "cmdline-tools\latest\bin\sdkmanager.bat"
    if (-not (Test-Path $sdkManager)) {
        Write-Host "[2/4] Downloading Android cmdline-tools..."
        $cmdZip = Join-Path $DownloadDir "commandlinetools-win-latest.zip"
        Invoke-WebRequest -Uri "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" -OutFile $cmdZip
        $cmdTmp = Join-Path $TmpDir "cmd_extract"
        if (Test-Path $cmdTmp) { Remove-Item $cmdTmp -Recurse -Force }
        Expand-Archive -Path $cmdZip -DestinationPath $cmdTmp -Force
        $latestDir = Join-Path $SdkDir "cmdline-tools\latest"
        New-Item -ItemType Directory -Path (Split-Path $latestDir) -Force | Out-Null
        if (Test-Path $latestDir) { Remove-Item $latestDir -Recurse -Force }
        Move-Item -Path (Join-Path $cmdTmp "cmdline-tools") -Destination $latestDir -Force
        Remove-Item $cmdTmp -Recurse -Force -ErrorAction SilentlyContinue
        Write-Host "[2/4] Android cmdline-tools ready at $latestDir"
    } else {
        Write-Host "[2/4] Android cmdline-tools already present"
    }

    $env:Path = "$JdkDir\bin;$SdkDir\cmdline-tools\latest\bin;$SdkDir\platform-tools;$env:Path"

    # 3. Android SDK 36 + Build Tools 36.0.0 + platform-tools
    $platform36 = Join-Path $SdkDir "platforms\android-36"
    $buildTools36 = Join-Path $SdkDir "build-tools\36.0.0"
    if ((-not (Test-Path $platform36)) -or (-not (Test-Path $buildTools36))) {
        Write-Host "[3/4] Accepting Android SDK licenses & installing platforms;android-36, build-tools;36.0.0, platform-tools..."
        $yesInput = (1..40 | ForEach-Object { "y" }) -join "`n"
        $yesInput | & $sdkManager --sdk_root="$SdkDir" --licenses | Out-Null
        $yesInput | & $sdkManager --sdk_root="$SdkDir" "platform-tools" "platforms;android-36" "build-tools;36.0.0"
        if ($LASTEXITCODE -ne 0) { throw "sdkmanager failed with exit code $LASTEXITCODE" }
    } else {
        Write-Host "[3/4] Android SDK 36 & Build Tools 36.0.0 already installed"
    }

    # 4. Write local.properties and optional self-signed release keystore
    $escapedSdk = $SdkDir.Replace("\", "\\").Replace(":", "\:")
    Set-Content -Path (Join-Path $ProjectDir "local.properties") -Value "sdk.dir=$escapedSdk" -Encoding ASCII

    $ksDir = Join-Path $ProjectDir "keystore"
    $ksFile = Join-Path $ksDir "cs_shield_release.jks"
    $ksProps = Join-Path $ProjectDir "keystore.properties"
    if (-not (Test-Path $ksDir)) { New-Item -ItemType Directory -Path $ksDir -Force | Out-Null }
    if (-not (Test-Path $ksFile)) {
        $genPass = [guid]::NewGuid().ToString("N").Substring(0, 16)
        Write-Host "[4/4] Generating release signing keystore..."
        & (Join-Path $JdkDir "bin\keytool.exe") -genkeypair -v `
            -keystore $ksFile `
            -storepass $genPass `
            -alias "tiebalite_release" `
            -keypass $genPass `
            -keyalg RSA -keysize 2048 -validity 10000 `
            -dname "CN=TiebaLite"
        if ($LASTEXITCODE -ne 0) { throw "keytool failed with exit code $LASTEXITCODE" }
        $propsContent = @(
            "keystore.file=keystore/cs_shield_release.jks",
            "keystore.password=$genPass",
            "keystore.key.alias=tiebalite_release",
            "keystore.key.password=$genPass"
        ) -join "`n"
        Set-Content -Path $ksProps -Value $propsContent -Encoding ASCII
    }
    Write-Host "[4/4] local.properties & signing setup checked."
} else {
    $env:Path = "$JdkDir\bin;$SdkDir\cmdline-tools\latest\bin;$SdkDir\platform-tools;$env:Path"
}

if ($SetupOnly) {
    Write-Host "SetupOnly complete."
    & (Join-Path $JdkDir "bin\java.exe") -version
    exit 0
}

Push-Location $ProjectDir
try {
    Write-Host "[BUILD] Running gradlew.bat assembleRelease --no-daemon ..."
    & .\gradlew.bat assembleRelease --no-daemon -x lintVitalRelease -x lintVitalAnalyzeRelease
    if ($LASTEXITCODE -ne 0) { throw "Gradle assembleRelease failed with exit code $LASTEXITCODE" }

    $apk = Get-ChildItem -Path (Join-Path $ProjectDir "app\build\outputs\apk\release") -Filter "*.apk" |
           Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $apk) { throw "No release APK found!" }

    $destApk = Join-Path $ReleaseDir "百度贴吧Lite.apk"
    Copy-Item -Path $apk.FullName -Destination $destApk -Force

    Write-Host "[VERIFY] Verifying APK signature via apksigner..."
    $apksigner = Join-Path $SdkDir "build-tools\36.0.0\apksigner.bat"
    & $apksigner verify --verbose --print-certs $destApk
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed with exit code $LASTEXITCODE" }

    $hash = Get-FileHash -Path $destApk -Algorithm SHA256
    $sizeMB = [math]::Round((Get-Item $destApk).Length / 1MB, 2)
    Write-Host "=== BUILD SUCCESS ==="
    Write-Host "APK: $destApk"
    Write-Host "Size: $((Get-Item $destApk).Length) bytes ($sizeMB MB)"
    Write-Host "SHA256: $($hash.Hash)"
} finally {
    Pop-Location
}
