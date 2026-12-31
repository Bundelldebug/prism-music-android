param([switch]$Installer)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
# version.txt: 버전 이름, 안드로이드 빌드 번호, 그 번호에 더해 PC 숫자를 만드는 값 (B1E8 = 329 + 1852 = 9.5.2181.0)
$version, $code, $pcOffset = Get-Content (Join-Path $root '..\version.txt') -TotalCount 3 | ForEach-Object Trim
if (-not $pcOffset) { throw 'version.txt needs three lines' }
$asmVer = "$(($version -split ' ')[0]).$([int]$code + [int]$pcOffset).0"
$dist = Join-Path $root 'dist'
$build = Join-Path $root 'build'
$sdk = Join-Path $root 'sdk'
$ico = Join-Path $root 'assets\icon.ico'
$manifest = Join-Path $root 'app.manifest'
$utf8 = New-Object Text.UTF8Encoding($false)

New-Item -ItemType Directory -Force $build | Out-Null
Get-Process -Name 'Prism' -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$dist*" } | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 250
if (Test-Path $dist) { Remove-Item $dist -Recurse -Force }
New-Item -ItemType Directory -Force $dist | Out-Null

$asmInfo = @"
[assembly: System.Reflection.AssemblyTitle("프리즘 for Windows")]
[assembly: System.Reflection.AssemblyProduct("프리즘")]
[assembly: System.Reflection.AssemblyCompany("Bundelldebug")]
[assembly: System.Reflection.AssemblyVersion("$asmVer")]
[assembly: System.Reflection.AssemblyFileVersion("$asmVer")]
[assembly: System.Reflection.AssemblyInformationalVersion("$version")]
"@
$asmFile = Join-Path $build 'AssemblyInfo.g.cs'
[IO.File]::WriteAllText($asmFile, $asmInfo, $utf8)

$sysRuntime = Get-ChildItem 'C:\Windows\Microsoft.NET\assembly\GAC_MSIL\System.Runtime' -Recurse -Filter System.Runtime.dll | Select-Object -First 1 -ExpandProperty FullName
$irw = Get-ChildItem 'C:\Windows\Microsoft.NET\assembly\GAC_MSIL' -Recurse -Filter 'System.Runtime.InteropServices.WindowsRuntime.dll' | Select-Object -First 1 -ExpandProperty FullName
$wm = 'C:\Windows\System32\WinMetadata'
$winrt = @(
    "/r:$sysRuntime",
    "/r:$irw",
    "/r:$wm\Windows.Foundation.winmd",
    "/r:$wm\Windows.Media.winmd",
    "/r:$wm\Windows.Storage.winmd",
    "/r:$wm\Windows.Devices.winmd",
    '/r:C:\Windows\Microsoft.NET\Framework64\v4.0.30319\System.Runtime.WindowsRuntime.dll'
)

$sources = @($asmFile) + (Get-ChildItem (Join-Path $root 'src') -Filter *.cs | ForEach-Object { $_.FullName })
Write-Host "[1/3] Compiling Prism.exe ($version)..."
& $csc /nologo /target:winexe /platform:x64 /codepage:65001 /optimize+ "/out:$dist\Prism.exe" "/win32icon:$ico" "/win32manifest:$manifest" `
    "/r:$sdk\Microsoft.Web.WebView2.Core.dll" "/r:$sdk\Microsoft.Web.WebView2.WinForms.dll" `
    /r:System.dll /r:System.Core.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.Web.Extensions.dll /r:System.Security.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll /r:Microsoft.CSharp.dll `
    @winrt $sources
if ($LASTEXITCODE -ne 0) { throw 'C# compile failed' }

Write-Host "[2/3] Staging WebView2 SDK, native scanner & Prism PC UI..."
foreach ($dll in 'Microsoft.Web.WebView2.Core.dll', 'Microsoft.Web.WebView2.WinForms.dll', 'WebView2Loader.dll') {
    Copy-Item (Join-Path $sdk $dll) $dist -Force
}
$rustManifest = Join-Path $root 'native\prism_scan\Cargo.toml'
if ((Test-Path $rustManifest) -and (Get-Command cargo -ErrorAction SilentlyContinue)) {
    & cargo build --release --manifest-path $rustManifest
    if ($LASTEXITCODE -ne 0) { throw 'Rust prism_scan build failed' }
    $rustDll = Join-Path $root 'native\prism_scan\target\release\prism_scan.dll'
    if (Test-Path $rustDll) { Copy-Item $rustDll (Join-Path $dist 'prism_scan.dll') -Force }
}
if (Test-Path (Join-Path $sdk 'LICENSE.txt')) { Copy-Item (Join-Path $sdk 'LICENSE.txt') (Join-Path $dist 'WebView2-LICENSE.txt') -Force }
foreach ($doc in 'LICENSE', 'NOTICE.md') { Copy-Item (Join-Path $root "..\$doc") $dist -Force }
Copy-Item (Join-Path $root 'app') (Join-Path $dist 'app') -Recurse -Force
New-Item -ItemType Directory -Force "$dist\app\assets" | Out-Null
Copy-Item (Join-Path $root 'assets\icon.png') "$dist\app\assets\icon.png" -Force
if (Test-Path $ico) { Copy-Item $ico "$dist\app\assets\icon.ico" -Force }
[IO.File]::WriteAllText("$dist\Prism.exe.config", '<?xml version="1.0"?><configuration><startup><supportedRuntime version="v4.0" sku=".NETFramework,Version=v4.8"/></startup></configuration>', $utf8)
Write-Host "[3/3] Built: $dist\Prism.exe ($version)"

if (-not $Installer) { return }
$parent = Split-Path $root -Parent
$grandParent = Split-Path $parent -Parent
$kitInstaller = Join-Path $parent 'OneUI_AppKit\installer.cs'
if (-not (Test-Path $kitInstaller)) { $kitInstaller = Join-Path $grandParent 'OneUI_AppKit\installer.cs' }
if (Test-Path $kitInstaller) {
    Write-Host "[setup 1/3] Compiling Prism_Setup.exe..."
    $iinfo = @"
[assembly: System.Reflection.AssemblyTitle("프리즘 설치")]
[assembly: System.Reflection.AssemblyProduct("프리즘")]
[assembly: System.Reflection.AssemblyCompany("Bundelldebug")]
[assembly: System.Reflection.AssemblyVersion("$asmVer")]
[assembly: System.Reflection.AssemblyFileVersion("$asmVer")]
static class InstallerInfo {
 public const string Id = "Prism", Exe = "Prism", Title = "프리즘", Version = "$version", Magic = "OUIPRS01", TrayText = "";
 public const bool Tray = false;
}
"@
    [IO.File]::WriteAllText((Join-Path $build 'InstallerInfo.g.cs'), $iinfo, $utf8)
    $setup = Join-Path $root 'Prism_Setup.exe'
    & $csc /nologo /target:winexe /platform:x64 /codepage:65001 /optimize+ "/out:$setup" "/win32icon:$ico" "/win32manifest:$manifest" `
        /r:System.dll /r:System.Core.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.Web.Extensions.dll /r:Microsoft.CSharp.dll `
        $kitInstaller (Join-Path $build 'InstallerInfo.g.cs')
    if ($LASTEXITCODE -ne 0) { throw 'installer compile failed' }
    Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
    $zip = Join-Path $build 'payload.zip'
    if (Test-Path $zip) { Remove-Item $zip -Force }
    [IO.Compression.ZipFile]::CreateFromDirectory($dist, $zip, [IO.Compression.CompressionLevel]::Optimal, $false)
    $payload = [IO.File]::ReadAllBytes($zip)
    $out = [IO.File]::Open($setup, [IO.FileMode]::Append, [IO.FileAccess]::Write)
    $out.Write($payload, 0, $payload.Length)
    $out.Write([BitConverter]::GetBytes([int64]$payload.Length), 0, 8)
    $m = [Text.Encoding]::ASCII.GetBytes('OUIPRS01'); $out.Write($m, 0, 8); $out.Flush(); $out.Dispose()
    $releaseDist = Join-Path $parent 'dist'
    New-Item -ItemType Directory -Force $releaseDist | Out-Null
    Copy-Item $setup (Join-Path $releaseDist 'Prism_Setup.exe') -Force
    $portable = Join-Path $releaseDist 'Prism_Windows_Portable.zip'
    Copy-Item $zip $portable -Force
    Write-Host ("[setup 3/3] {0} ({1:N2} MB) + portable zip" -f (Join-Path $releaseDist 'Prism_Setup.exe'), ((Get-Item $setup).Length / 1MB))
}
