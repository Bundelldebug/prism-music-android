$ErrorActionPreference = 'Stop'
# Self-contained dependency bootstrap for the Robolectric UI tests.
# Downloads the test classpath (JUnit + Robolectric 4.14.1 closure) from Maven Central
# into tests/ui/.cache (git-ignored). No sibling project or Gradle required.
#
# Usage:  powershell -ExecutionPolicy Bypass -File tests\ui\bootstrap-deps.ps1
# Then:   powershell -ExecutionPolicy Bypass -File build.ps1
#         powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1

$UiRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$Cache = Join-Path $UiRoot '.cache'
$DepDir = Join-Path $Cache 'dependencies'
$AarDir = Join-Path $Cache 'aars'
$Repo = 'https://repo.maven.apache.org/maven2'
$GoogleRepo = 'https://dl.google.com/dl/android/maven2'

New-Item -ItemType Directory -Force -Path $DepDir, $AarDir, "$Cache\home", "$Cache\m2" | Out-Null

# group:artifact:version[:jar] — plain Maven jars
$Jars = @(
    'junit:junit:4.13.2',
    'org.hamcrest:hamcrest-core:1.3',
    'org.robolectric:robolectric:4.14.1',
    'org.robolectric:annotations:4.14.1',
    'org.robolectric:junit:4.14.1',
    'org.robolectric:pluginapi:4.14.1',
    'org.robolectric:resources:4.14.1',
    'org.robolectric:sandbox:4.14.1',
    'org.robolectric:shadowapi:4.14.1',
    'org.robolectric:shadows-framework:4.14.1',
    'org.robolectric:utils:4.14.1',
    'org.robolectric:utils-reflector:4.14.1',
    'org.robolectric:plugins-maven-dependency-resolver:4.14.1',
    'org.robolectric:nativeruntime:4.14.1',
    'org.robolectric:nativeruntime-dist-compat:1.0.16',
    'javax.inject:javax.inject:1',
    'javax.annotation:javax.annotation-api:1.3.2',
    'org.ow2.asm:asm:9.7.1',
    'org.ow2.asm:asm-commons:9.7.1',
    'org.ow2.asm:asm-tree:9.7.1',
    'org.ow2.asm:asm-util:9.7.1',
    'com.google.guava:guava:33.3.1-jre',
    'com.google.guava:failureaccess:1.0.2',
    'com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava',
    'com.google.auto.value:auto-value-annotations:1.11.0',
    'org.bouncycastle:bcprov-jdk18on:1.78.1',
    'org.conscrypt:conscrypt-openjdk-uber:2.5.2',
    'org.yaml:snakeyaml:2.3',
    'com.google.testparameterinjector:test-parameter-injector:1.18',
    'com.almworks.sqlite4java:sqlite4java:1.0.392',
    'com.ibm.icu:icu4j:75.1'
)

# AARs whose classes.jar Robolectric needs on the classpath
$Aars = @(
    'androidx.test:monitor:1.7.2',
    'androidx.test.espresso:espresso-idling-resource:3.6.1'
)

function Get-File([string]$Url, [string]$Dest, [string]$RepoBase = $Repo) {
    if (Test-Path -LiteralPath $Dest) {
        $size = (Get-Item -LiteralPath $Dest).Length
        if ($size -gt 0) { Write-Host ("cached  {0}" -f (Split-Path -Leaf $Dest)); return }
    }
    Write-Host ("download {0}" -f (Split-Path -Leaf $Url))
    $tmp = "$Dest.part"
    Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile $tmp
    Move-Item -Force -LiteralPath $tmp -Destination $Dest
}

# Compile-only android.jar for API 34 (@Config(sdk = 34)). Newer platform android.jar
# files dropped deprecated classes (e.g. android.hardware.fingerprint.FingerprintManager)
# that Robolectric 4.14.1's shadows still reference, so tests compile against android-all.
$CompileJarDir = Join-Path $Cache 'compile'
New-Item -ItemType Directory -Force -Path $CompileJarDir | Out-Null
Get-File "$Repo/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar" (Join-Path $CompileJarDir 'android-all.jar')

foreach ($spec in $Jars) {
    $p = $spec.Split(':')
    $g, $a, $v = $p[0], $p[1], $p[2]
    $groupPath = $g.Replace('.', '/')
    $file = "$a-$v.jar"
    Get-File "$Repo/$groupPath/$a/$v/$file" (Join-Path $DepDir $file)
}

foreach ($spec in $Aars) {
    $p = $spec.Split(':')
    $g, $a, $v = $p[0], $p[1], $p[2]
    $groupPath = $g.Replace('.', '/')
    $aarName = "$a-$v.aar"
    $aarPath = Join-Path $Cache $aarName
    Get-File "$GoogleRepo/$groupPath/$a/$v/$aarName" $aarPath $GoogleRepo
    $dest = Join-Path $AarDir $a
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    $classesJar = Join-Path $dest 'classes.jar'
    if (-not (Test-Path -LiteralPath $classesJar)) {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [IO.Compression.ZipFile]::OpenRead($aarPath)
        try {
            $entry = $zip.Entries | Where-Object { $_.FullName -eq 'classes.jar' }
            if (-not $entry) { throw "no classes.jar in $aarName" }
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $classesJar, $true)
        } finally { $zip.Dispose() }
        Write-Host ("extracted classes.jar from {0}" -f $aarName)
    }
}

$jarCount = (Get-ChildItem $DepDir -Filter '*.jar').Count
$aarCount = (Get-ChildItem $AarDir -Directory).Count
Write-Host ''
Write-Host ("bootstrap complete: {0} jars, {1} aar classpaths in {2}" -f $jarCount, $aarCount, $Cache)
