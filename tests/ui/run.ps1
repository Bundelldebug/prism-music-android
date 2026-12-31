$ErrorActionPreference = 'Stop'
# Robolectric native-graphics screenshots. Uses the shared dependency cache in tools/robolectric-cache.
# Run build.ps1 first (uses its staged classes + resource APK). Not a substitute for a real device.
$UiRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$ProjectRoot = [IO.Path]::GetFullPath((Join-Path $UiRoot '../..'))
$ViewerCache = [IO.Path]::GetFullPath((Join-Path $ProjectRoot '../tools/robolectric-cache'))
$Toolchain = $env:PRISM_TOOLCHAIN
$ToolchainFile = Join-Path $ProjectRoot 'toolchain.path'
if (-not $Toolchain -and (Test-Path -LiteralPath $ToolchainFile)) { $Toolchain = (Get-Content -LiteralPath $ToolchainFile -TotalCount 1).Trim() }
if (-not $Toolchain) { throw 'Set PRISM_TOOLCHAIN or create toolchain.path (see README)' }
$JavaHome = Join-Path $Toolchain 'jdk21/jdk-21.0.13+9'
$Stage = Join-Path $env:LOCALAPPDATA 'Temp\PrismMusic_Android_Build'
$Work = Join-Path $env:TEMP 'PrismMusicUiTest'
if (Test-Path -LiteralPath $Work) { Remove-Item -LiteralPath $Work -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$Work\test-classes", "$Work\out", "$Work\cfg\com\android\tools" | Out-Null

$Deps = @(Get-ChildItem (Join-Path $ViewerCache 'dependencies') -Filter '*.jar' | ForEach-Object FullName)
# androidx.test aars (monitor, core…) were extracted next to the dependency folder by the viewer harness
$Deps += @(Get-ChildItem $ViewerCache -Directory | ForEach-Object { Join-Path $_.FullName 'classes.jar' } | Where-Object { Test-Path $_ })
# B1B4: the Wear tile / complication libraries, last so the test framework's own copies win
$Deps += @(Get-ChildItem (Join-Path $Stage 'build\gms') -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -notlike 'play-services*' } | ForEach-Object { Join-Path $_.FullName 'classes.jar' } | Where-Object { Test-Path $_ })
$Deps += @(Get-ChildItem (Join-Path $Toolchain 'wear') -Filter '*.jar' -ErrorAction SilentlyContinue | Where-Object { $Deps -notcontains $_.FullName } | ForEach-Object FullName)
$AndroidJar = Join-Path $Toolchain 'platforms-android-35/android-35/android.jar'
$AppClasses = Join-Path $Stage 'build\classes'
$Manifest = Join-Path $Stage 'app\src\main\AndroidManifest.xml'
$ResApk = Join-Path $Stage 'build\unsigned.apk'
if (-not (Test-Path $ResApk)) { throw 'Run build.ps1 first' }

$props = "android_merged_manifest=$($Manifest.Replace('\','/'))`nandroid_resource_apk=$($ResApk.Replace('\','/'))`nandroid_custom_package=com.oneuibook.prism`n"
[IO.File]::WriteAllText("$Work\cfg\com\android\tools\test_config.properties", $props)

& (Join-Path $JavaHome 'bin/javac.exe') --release 11 -encoding UTF-8 -cp ((@($AppClasses, $AndroidJar) + $Deps) -join ';') -d "$Work\test-classes" (Join-Path $UiRoot 'PrismUiTest.java') (Join-Path $UiRoot 'Doubles.java') (Join-Path $UiRoot 'ShardRunner.java')
if ($LASTEXITCODE -ne 0) { throw 'test compile failed' }
$Cp = (@($AppClasses, "$Work\test-classes", "$Work\cfg") + $Deps) -join ';'
# B1C3: the tests share nothing on disk but the read-only Robolectric cache, so they run in several JVMs at once
$Shards = if ($env:PRISM_TEST_SHARDS) { [int]$env:PRISM_TEST_SHARDS } else { [Math]::Max(1, [Math]::Min(5, [int]([Environment]::ProcessorCount / 3))) }
$runs = @()
$env:CLASSPATH = $Cp   # too long for the command line
for ($i = 0; $i -lt $Shards; $i++) {
    New-Item -ItemType Directory -Force -Path "$Work\tmp$i" | Out-Null
    $list = @('--add-opens=java.base/java.io=ALL-UNNAMED', "-Duser.home=$ViewerCache/home", "-Dmaven.repo.local=$ViewerCache/m2", "-Djava.io.tmpdir=$Work\tmp$i",
        '-Drobolectric.dependency.repo.url=https://repo.maven.apache.org/maven2', "-Dprism.output=$Work\out", "-Dprism.version=$ProjectRoot\version.txt", 'com.oneuibook.prism.ShardRunner', "$i", "$Shards")
    if ($env:PRISM_TEST_ONLY) { $list += $env:PRISM_TEST_ONLY }
    $quoted = ($list | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }) -join ' '
    $runs += Start-Process (Join-Path $JavaHome 'bin/java.exe') -ArgumentList $quoted -PassThru -NoNewWindow -RedirectStandardOutput "$Work\log$i.txt" -RedirectStandardError "$Work\err$i.txt"
}
$runs | ForEach-Object { $null = $_.Handle }
$runs | Wait-Process
$code = 0
for ($i = 0; $i -lt $Shards; $i++) {
    Get-Content -LiteralPath "$Work\log$i.txt" | Select-String -Pattern '^(OK|FAIL|RUN|  )' | ForEach-Object Line
    if ($runs[$i].ExitCode -ne 0) { $code = 1; Get-Content -LiteralPath "$Work\err$i.txt" -Tail 20 }
}
New-Item -ItemType Directory -Force -Path (Join-Path $UiRoot 'output') | Out-Null
Copy-Item "$Work\out\*" (Join-Path $UiRoot 'output') -Force
if ($code -ne 0) { throw 'UI checks failed' }
