param(
    [string]$Version = "1.0.0"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

Write-Host "==> Building Maven package..."
mvn -B clean package -DskipTests
if ($LASTEXITCODE -ne 0) {
    throw "Maven package failed with exit code $LASTEXITCODE"
}

$InputDir = Join-Path $RepoRoot "target\jpackage-input"
$DistDir = Join-Path $RepoRoot "target\dist"
$AppImageDir = Join-Path $DistDir "LinuxLogsReader"

if (Test-Path $DistDir) {
    Remove-Item -Recurse -Force $DistDir
}
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null

$MainJar = Get-ChildItem (Join-Path $RepoRoot "target\linux-logs-reader-*.jar") | Where-Object { $_.Name -notlike "*original*" } | Select-Object -First 1
if (-not $MainJar) {
    throw "Could not find built JAR in target/"
}
Copy-Item $MainJar.FullName -Destination $InputDir -Force

$JPackage = "jpackage"
if (-not (Get-Command $JPackage -ErrorAction SilentlyContinue)) {
    if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\jpackage.exe")) {
        $JPackage = "$env:JAVA_HOME\bin\jpackage.exe"
    } elseif (Test-Path "C:\Program Files\Java\jdk-21.0.12.1\bin\jpackage.exe") {
        $JPackage = "C:\Program Files\Java\jdk-21.0.12.1\bin\jpackage.exe"
    } else {
        throw "jpackage not found. Ensure JDK 21+ is installed and on PATH."
    }
}

$IconPath = Join-Path $RepoRoot "installer\app-icon.ico"
$JPackageArgs = @(
    "--type", "app-image",
    "--name", "LinuxLogsReader",
    "--app-version", $Version,
    "--vendor", "Ygtopher",
    "--description", "JavaFX desktop tool for reading and tailing Linux server logs over SSH/SFTP",
    "--input", $InputDir,
    "--main-jar", $MainJar.Name,
    "--main-class", "com.logsreader.Launcher",
    "--dest", $DistDir
)
if (Test-Path $IconPath) {
    $JPackageArgs += @("--icon", $IconPath)
}

Write-Host "==> Creating self-contained Windows app-image with jpackage..."
& $JPackage @JPackageArgs

if ($LASTEXITCODE -ne 0) {
    throw "jpackage failed with exit code $LASTEXITCODE"
}

$ZipPath = Join-Path $DistDir "LinuxLogsReader-$Version-win-x64.zip"
Write-Host "==> Creating portable ZIP: $ZipPath"
Compress-Archive -Path $AppImageDir -DestinationPath $ZipPath -Force

$AppZipPath = Join-Path $DistDir "LinuxLogsReader-$Version-app.zip"
Write-Host "==> Creating fast app-only update ZIP: $AppZipPath"
Compress-Archive -Path (Join-Path $AppImageDir "app") -DestinationPath $AppZipPath -Force

$Iscc = Get-Command "ISCC.exe" -ErrorAction SilentlyContinue
if (-not $Iscc) {
    $Candidates = @(
        "$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe",
        "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
        "C:\Program Files\Inno Setup 6\ISCC.exe"
    )
    $Iscc = $Candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
}

if ($Iscc) {
    Write-Host "==> Compiling Inno Setup installer..."
    & $Iscc "/DAppVersion=$Version" (Join-Path $RepoRoot "installer\LinuxLogsReader.iss")
    if ($LASTEXITCODE -ne 0) {
        throw "ISCC failed with exit code $LASTEXITCODE"
    }
} else {
    Write-Host "==> Inno Setup 6 (ISCC.exe) not found locally; skipped .exe setup compilation."
    Write-Host "    Portable self-contained app is ready at: $AppImageDir"
    Write-Host "    Portable ZIP is ready at: $ZipPath"
}
