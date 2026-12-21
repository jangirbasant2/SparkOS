param(
    [switch]$NoPause,
    [switch]$SkipAdbInstall
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $RepoRoot

function Write-Banner([string]$Text) {
    Write-Host ""
    Write-Host "=== $Text ===" -ForegroundColor Green
}

try {
    Write-Banner "DeskBot One-Click Release Builder"

    # 1. Locate JDK
    $javaCandidates = @(
        $env:JAVA_HOME,
        "C:\Program Files\Android\Android Studio\jbr",
        "${env:ProgramFiles}\Eclipse Adoptium\jdk-17*",
        "${env:ProgramFiles}\Java\jdk-17*"
    ) | Where-Object { $_ }

    $resolvedJavaHome = $null
    foreach ($candidate in $javaCandidates) {
        $matched = Resolve-Path $candidate -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($matched -and (Test-Path (Join-Path $matched.Path "bin\java.exe"))) {
            $resolvedJavaHome = $matched.Path
            break
        }
    }
    if (-not $resolvedJavaHome) {
        $javaCmd = Get-Command java -ErrorAction SilentlyContinue
        if ($javaCmd) {
            $resolvedJavaHome = Split-Path (Split-Path $javaCmd.Source -Parent) -Parent
        }
    }
    if (-not $resolvedJavaHome) {
        throw "JDK not found. Install Android Studio or JDK 17+ and set JAVA_HOME."
    }
    $env:JAVA_HOME = $resolvedJavaHome
    $keytool = Join-Path $resolvedJavaHome "bin\keytool.exe"
    Write-Host "Using JAVA_HOME: $resolvedJavaHome"

    # 2. Ensure Android SDK in local.properties
    $sdkDir = $env:ANDROID_HOME
    if (-not $sdkDir) { $sdkDir = $env:ANDROID_SDK_ROOT }
    if (-not $sdkDir -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) {
        $sdkDir = "$env:LOCALAPPDATA\Android\Sdk"
    }
    if (-not (Test-Path "local.properties") -and $sdkDir) {
        $escapedSdk = $sdkDir.Replace("\", "\\").Replace(":", "\:")
        "sdk.dir=$escapedSdk" | Set-Content -Path "local.properties" -Encoding Ascii
        Write-Host "Generated local.properties -> $sdkDir"
    } elseif (Test-Path "local.properties") {
        $sdkLine = Get-Content "local.properties" | Where-Object { $_ -match "^sdk\.dir=" } | Select-Object -First 1
        if ($sdkLine) {
            $sdkDir = $sdkLine.Substring("sdk.dir=".Length).Replace("\:", ":").Replace("\\", "\")
        }
    }

    # 3. Ensure MediaPipe model asset exists offline
    $modelPath = Join-Path $RepoRoot "app\src\main\assets\face_landmarker.task"
    if (-not (Test-Path $modelPath) -or (Get-Item $modelPath).Length -lt 3000000) {
        Write-Banner "Downloading MediaPipe Face Landmarker Model"
        New-Item -ItemType Directory -Force -Path (Split-Path $modelPath -Parent) | Out-Null
        $modelUrl = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"
        (New-Object System.Net.WebClient).DownloadFile($modelUrl, $modelPath)
    }

    # 4. Generate local gitignored release keystore on first run
    $keystoreProps = Join-Path $RepoRoot "keystore.properties"
    $keystoreFile = Join-Path $RepoRoot "release-keystore.jks"
    if (-not (Test-Path $keystoreProps)) {
        Write-Banner "Generating Local Release Signing Keystore"
        if (-not (Test-Path $keytool)) {
            throw "keytool.exe not found at $keytool"
        }
        $bytes = New-Object byte[] 24
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        $rng.GetBytes($bytes)
        $rng.Dispose()
        $pass = [Convert]::ToBase64String($bytes) -replace '[+/=]', 'A'

        if (Test-Path $keystoreFile) {
            Remove-Item $keystoreFile -Force
        }
        & $keytool -genkeypair `
            -v `
            -keystore $keystoreFile `
            -alias "deskbot" `
            -keyalg RSA `
            -keysize 2048 `
            -validity 10000 `
            -storepass $pass `
            -keypass $pass `
            -dname "CN=DeskBot, OU=Mobile, O=DeskBot, L=Local, ST=NA, C=US"
        if ($LASTEXITCODE -ne 0) {
            throw "keytool failed to create release keystore."
        }

        @(
            "storeFile=release-keystore.jks"
            "storePassword=$pass"
            "keyAlias=deskbot"
            "keyPassword=$pass"
        ) | Set-Content -Path $keystoreProps -Encoding Ascii
        Write-Host "Created gitignored keystore.properties and release-keystore.jks"
    } else {
        Write-Host "Using existing keystore.properties for release signing."
    }

    # 5. Run unit tests and build R8-optimized signed release APK
    Write-Banner "Running Tests & Building Signed Release APK"
    & "$RepoRoot\gradlew.bat" testDebugUnitTest assembleRelease --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle release build failed."
    }

    $builtApk = Join-Path $RepoRoot "app\build\outputs\apk\release\app-release.apk"
    if (-not (Test-Path $builtApk)) {
        throw "Expected release APK not found at $builtApk"
    }

    New-Item -ItemType Directory -Force -Path (Join-Path $RepoRoot "dist") | Out-Null
    $distApk = Join-Path $RepoRoot "dist\DeskBot-Phase1-Release.apk"
    Copy-Item $builtApk $distApk -Force

    # 6. Verify APK signature when apksigner is available
    if ($sdkDir -and (Test-Path (Join-Path $sdkDir "build-tools"))) {
        $apksigner = Get-ChildItem (Join-Path $sdkDir "build-tools") -Recurse -Filter "apksigner.bat" -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending |
            Select-Object -First 1
        if ($apksigner) {
            Write-Banner "Verifying Release APK Signature"
            & $apksigner.FullName verify --verbose $distApk
            if ($LASTEXITCODE -ne 0) {
                throw "apksigner verification failed."
            }
        }
    }

    $apkInfo = Get-Item $distApk
    Write-Banner "Release APK Ready"
    Write-Host "File: $($apkInfo.FullName)" -ForegroundColor Cyan
    Write-Host ("Size: {0:N2} MB" -f ($apkInfo.Length / 1MB)) -ForegroundColor Cyan

    # 7. Attempt USB ADB install if an authorized device is attached
    if (-not $SkipAdbInstall -and $sdkDir) {
        $adb = Join-Path $sdkDir "platform-tools\adb.exe"
        if (Test-Path $adb) {
            $devicesOut = & $adb devices
            $online = $devicesOut | Where-Object { $_ -match "\tdevice$" }
            if ($online) {
                Write-Banner "Installing Release APK on Connected USB Device"
                & $adb install -r $distApk
                if ($LASTEXITCODE -ne 0) {
                    Write-Warning "ADB install did not complete (check device USB install permission), but release APK is ready at $distApk"
                }
            }
        }
    }
} finally {
    if (-not $NoPause) {
        Write-Host ""
        Read-Host "Press Enter to close"
    }
}
