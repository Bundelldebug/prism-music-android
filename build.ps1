$ErrorActionPreference = "Stop"

# Pure Java + aapt2/d8 build (no Gradle).
$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$DistDir = Join-Path $ProjectRoot "dist"
$ApkName = "PrismMusic_Android.apk"

# ASCII-only staging path so native SDK tools never see the Korean project folder name
$StageRoot = [IO.Path]::GetFullPath((Join-Path $env:LOCALAPPDATA 'Temp\PrismMusic_Android_Build'))
if ((Split-Path $StageRoot -Leaf) -ne 'PrismMusic_Android_Build') { throw 'Unsafe staging path' }
if (Test-Path -LiteralPath $StageRoot) { Remove-Item -LiteralPath $StageRoot -Recurse -Force }
New-Item -ItemType Directory -Force -Path $StageRoot | Out-Null
Copy-Item -Recurse -Force (Join-Path $ProjectRoot "app") (Join-Path $StageRoot "app")
$AppDir = Join-Path $StageRoot "app\src\main"
$BuildDir = Join-Path $StageRoot "build"

# Toolchain folder (jdk21, build-tools-35.0.0, platforms-android-35): $env:PRISM_TOOLCHAIN, or the first line of
# toolchain.path next to this script (not committed). See README.
$ToolchainBase = $env:PRISM_TOOLCHAIN
$ToolchainFile = Join-Path $ProjectRoot "toolchain.path"
if (-not $ToolchainBase -and (Test-Path -LiteralPath $ToolchainFile)) { $ToolchainBase = (Get-Content -LiteralPath $ToolchainFile -TotalCount 1).Trim() }
if (-not $ToolchainBase) { throw "Set PRISM_TOOLCHAIN or create toolchain.path (see README)" }
$JavaHome = Join-Path $ToolchainBase "jdk21\jdk-21.0.13+9"
$BuildTools = Join-Path $ToolchainBase "build-tools-35.0.0\android-15"
$AndroidJar = Join-Path $ToolchainBase "platforms-android-35\android-35\android.jar"
$env:JAVA_HOME = $JavaHome
$env:PATH = "$JavaHome\bin;$BuildTools;$env:PATH"
$Javac = Join-Path $JavaHome "bin\javac.exe"
$JarTool = Join-Path $JavaHome "bin\jar.exe"
$KeyTool = Join-Path $JavaHome "bin\keytool.exe"
$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$ZipAlign = Join-Path $BuildTools "zipalign.exe"
$ApkSigner = Join-Path $BuildTools "apksigner.bat"

# Google Play services (phone <-> watch): the .aar files and collection-1.0.0.jar in <toolchain>\gms, see README
$GmsDir = Join-Path $ToolchainBase "gms"
$GmsNames = @("play-services-wearable-20.0.1.aar", "play-services-base-18.5.0.aar", "play-services-basement-18.9.0.aar", "play-services-tasks-18.2.0.aar")

foreach ($d in @("compiled_res", "gen", "classes", "dex", "gms")) { New-Item -ItemType Directory -Force -Path "$BuildDir\$d" | Out-Null }
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$GmsJars = @(Join-Path $GmsDir "collection-1.0.0.jar")
$ShrinkRules = @("--pg-conf", (Join-Path $ProjectRoot "shrink.pro"))
$GmsResDirs = @()
foreach ($name in $GmsNames) {
    $lib = Join-Path "$BuildDir\gms" ($name -replace '\.aar$', '')
    [System.IO.Compression.ZipFile]::ExtractToDirectory((Join-Path $GmsDir $name), $lib)
    $GmsJars += Join-Path $lib "classes.jar"
    if (Test-Path "$lib\proguard.txt") { $ShrinkRules += @("--pg-conf", "$lib\proguard.txt") }
    if (Test-Path "$lib\res") { $GmsResDirs += $lib }
}

# B1B4: AndroidX libraries for the Wear OS tile and complication, in <toolchain>\wear (getwear.py, see README)
$WearDir = Join-Path $ToolchainBase "wear"
$WearAars = @("tiles-1.1.0.aar", "watchface-complications-data-source-1.3.0.aar", "watchface-complications-data-1.3.0.aar",
    "watchface-complications-1.3.0.aar", "protolayout-expression-1.0.0.aar", "protolayout-expression-pipeline-1.0.0.aar")
$WearJars = @("tiles-proto-1.1.0.jar", "listenablefuture-1.0.jar", "protolayout-proto-1.0.0.jar", "concurrent-futures-1.1.0.jar",
    "kotlin-stdlib-2.0.21.jar", "kotlinx-coroutines-core-jvm-1.9.0.jar", "kotlinx-coroutines-android-1.9.0.jar", "annotation-jvm-1.8.0.jar")
$ExtraPackages = @("com.google.android.gms.base", "com.google.android.gms.common")
foreach ($name in $WearJars) {
    $jar = Join-Path $WearDir $name
    if (-not (Test-Path -LiteralPath $jar)) { throw "Missing $jar - run getwear.py (see README)" }
    $GmsJars += $jar
}
foreach ($name in $WearAars) {
    $aar = Join-Path $WearDir $name
    if (-not (Test-Path -LiteralPath $aar)) { throw "Missing $aar - run getwear.py (see README)" }
    $lib = Join-Path "$BuildDir\gms" ($name -replace '\.aar$', '')
    [System.IO.Compression.ZipFile]::ExtractToDirectory($aar, $lib)
    $GmsJars += Join-Path $lib "classes.jar"
    if (Test-Path "$lib\proguard.txt") { $ShrinkRules += @("--pg-conf", "$lib\proguard.txt") }
    if (Test-Path "$lib\res") {
        $GmsResDirs += $lib
        $pkg = ([xml](Get-Content -LiteralPath "$lib\AndroidManifest.xml" -Raw)).manifest.package
        if ($pkg) { $ExtraPackages += $pkg }
    }
}

Write-Host "[1/5] aapt2 compile + link"
# version.txt is the only place that names the version
$VersionName, $VersionCode = Get-Content (Join-Path $PSScriptRoot 'version.txt') -TotalCount 2 | ForEach-Object Trim
$ManifestFile = Join-Path $AppDir "AndroidManifest.xml"
$ManifestText = [System.IO.File]::ReadAllText($ManifestFile).Replace('package="com.oneuibook.prism"', "package=`"com.oneuibook.prism`" android:versionCode=`"$VersionCode`" android:versionName=`"$VersionName`"")
[System.IO.File]::WriteAllText($ManifestFile, $ManifestText, (New-Object System.Text.UTF8Encoding($false)))
$ResZip = Join-Path $BuildDir "compiled_res\res.zip"
& $Aapt2 compile --dir "$AppDir\res" -o $ResZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
# the Google library looks its messages and icons up in its own R classes
$GmsRes = @()
foreach ($lib in $GmsResDirs) {
    $out = Join-Path $BuildDir "compiled_res\$(Split-Path $lib -Leaf).zip"
    & $Aapt2 compile --dir "$lib\res" -o $out
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed: $lib" }
    $GmsRes += $out
}
$UnsignedApk = Join-Path $BuildDir "unsigned.apk"
& $Aapt2 link -I $AndroidJar --manifest "$AppDir\AndroidManifest.xml" --java "$BuildDir\gen" -c en,ko,ja `
    --extra-packages ($ExtraPackages -join ':') -o $UnsignedApk $GmsRes $ResZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[2/5] javac"
$JavaFiles = @()
$JavaFiles += Get-ChildItem -Recurse -Filter "*.java" "$AppDir\java" | Select-Object -ExpandProperty FullName
$JavaFiles += Get-ChildItem -Recurse -Filter "*.java" "$BuildDir\gen" | Select-Object -ExpandProperty FullName
$SourceListFile = Join-Path $BuildDir "sources.txt"
[System.IO.File]::WriteAllLines($SourceListFile, $JavaFiles, (New-Object System.Text.UTF8Encoding($false)))
# app\stubs outlines classes that the watch's own system library provides; they are compiled against, never packaged
$StubClasses = Join-Path $BuildDir "stub_classes"
New-Item -ItemType Directory -Force -Path $StubClasses | Out-Null
$Stubs = Get-ChildItem -Recurse -Filter "*.java" (Join-Path $StageRoot "app\stubs") | Select-Object -ExpandProperty FullName
& $Javac --release 11 -encoding UTF-8 -Xlint:-options -cp $AndroidJar -d $StubClasses $Stubs
if ($LASTEXITCODE -ne 0) { throw "stub compilation failed" }
$ClassPath = (@($AndroidJar, $StubClasses) + $GmsJars) -join ';'
& $Javac --release 11 -encoding UTF-8 -Xlint:-options -cp $ClassPath -d "$BuildDir\classes" "@$SourceListFile"
if ($LASTEXITCODE -ne 0) { throw "javac compilation failed" }

Write-Host "[3/5] r8 (drops the unused parts of the Google library; Prism's own code stays as it is)"
$ClassesJar = Join-Path $BuildDir "classes.jar"
& $JarTool cf $ClassesJar -C "$BuildDir\classes" .
if ($LASTEXITCODE -ne 0) { throw "jar creation failed" }
$StubJar = Join-Path $BuildDir "stubs.jar"
& $JarTool cf $StubJar -C $StubClasses .
& "$JavaHome\bin\java.exe" -cp (Join-Path $BuildTools "lib\d8.jar") com.android.tools.r8.R8 --release --min-api 31 `
    --lib $AndroidJar --lib $StubJar @ShrinkRules --output "$BuildDir\dex" $ClassesJar $GmsJars
if ($LASTEXITCODE -ne 0) { throw "r8 dexing failed" }

Write-Host "[4/5] package + zipalign"
$Zip = [System.IO.Compression.ZipFile]::Open($UnsignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    Get-ChildItem -Filter "*.dex" "$BuildDir\dex" | ForEach-Object {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, $_.FullName, $_.Name, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
    foreach ($Doc in "LICENSE", "NOTICE.md") {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, (Join-Path $ProjectRoot $Doc), $Doc, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally { $Zip.Dispose() }
$AlignedApk = Join-Path $BuildDir "aligned.apk"
& $ZipAlign -f -P 16 4 $UnsignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[5/5] sign"
$Keystore = Join-Path $StageRoot "keystore.jks"
$PersistKeystore = Join-Path $ProjectRoot "keystore.jks"
$KeyPassword = Join-Path $ProjectRoot "keystore.pass"   # one line, never committed
if (Test-Path $PersistKeystore) {
    if (-not (Test-Path $KeyPassword)) { throw "keystore.jks is here but its password is not: write it into keystore.pass" }
    Copy-Item $PersistKeystore $Keystore -Force
} else {
    if (-not (Test-Path $KeyPassword)) {
        $Random = New-Object byte[] 24
        [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($Random)
        [System.IO.File]::WriteAllText($KeyPassword, [Convert]::ToBase64String($Random))
    }
    & $KeyTool -genkeypair -keystore $Keystore -alias prism -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass:file $KeyPassword -dname "CN=Prism Music, OU=Mobile, O=Independent, L=Seoul, C=KR"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
    Copy-Item $Keystore $PersistKeystore -Force
}
$SignedApk = Join-Path $BuildDir "signed.apk"
& $ApkSigner sign --ks $Keystore --ks-key-alias prism --ks-pass "file:$KeyPassword" --out $SignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
& $ApkSigner verify $SignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$FinalApk = Join-Path $DistDir $ApkName
Copy-Item $SignedApk $FinalApk -Force
Copy-Item $SignedApk (Join-Path $ProjectRoot $ApkName) -Force
$SizeMB = [Math]::Round((Get-Item $FinalApk).Length / 1MB, 2)
Write-Host "BUILD SUCCESSFUL: $FinalApk ($SizeMB MB)"
