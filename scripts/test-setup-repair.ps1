param([Parameter(Mandatory=$true)][string]$Distribution,[string[]]$OlderPackages=@(),[string[]]$ServicedPackages=@())
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$dist=(Resolve-Path -LiteralPath $Distribution).Path
$image=Join-Path $dist 'Fish'
$setup=(Get-Item (Join-Path $dist 'Fish-*-setup.exe')).FullName
$version=(Get-Item $setup).VersionInfo.ProductVersion
$temp=New-Item -ItemType Directory -Path (Join-Path $root ('build\repair-fixture-'+[guid]::NewGuid().ToString('N').Substring(0,8)))
$environment=@{}
foreach ($key in @('TEMP','TMP','ZIG_LOCAL_CACHE_DIR','ZIG_GLOBAL_CACHE_DIR')) {
    $environment[$key]=[Environment]::GetEnvironmentVariable($key)
}
$junctions=[Collections.Generic.List[string]]::new()
try {
    $env:TEMP=$env:TMP=$temp.FullName
    & "$PSScriptRoot\setup-image.ps1" -Image $image -Output (Join-Path $temp 'fish-image.generated.h')
    [IO.File]::WriteAllText((Join-Path $temp 'fish-setup-version.h'),"#define FISH_VERSION L`"$version`"`n#define FISH_VERSION_A `"$version`"`n")
    $tools=Import-PowerShellDataFile (Join-Path $root 'tools.psd1')
    $zig=Join-Path $root ('.tools\'+$tools.Native.Directory+'\zig.exe')
    $env:ZIG_LOCAL_CACHE_DIR=Join-Path $temp 'zig-local'
    $env:ZIG_GLOBAL_CACHE_DIR=Join-Path $root '.tools\zig-cache'
    $probe=Join-Path $temp 'repair-test.exe'
    & $zig cc -Wall -Wextra -Werror -O2 -municode -target x86_64-windows-gnu ("-I"+$temp.FullName) `
        (Join-Path $root 'tests\native\setup-repair.c') -luser32 -lgdi32 -lshell32 -lole32 -loleaut32 -luuid -lmsi -lversion -lbcrypt -ldwmapi -lcomctl32 -ladvapi32 -o $probe
    if ($LASTEXITCODE) {throw 'Could not build repair fixture'}
    Copy-Item -LiteralPath $image -Destination (Join-Path $temp 'image') -Recurse
    $link=Join-Path $temp 'link'
    $junctions.Add($link)
    $junctions.Add((Join-Path $temp 'cache\Fish\app\linked'))
    $linkTarget=New-Item -ItemType Directory -Path (Join-Path $temp 'untouched')
    $marker=Join-Path $linkTarget.FullName 'marker.txt'
    [IO.File]::WriteAllText($marker,'unchanged')
    New-Item -ItemType Junction -Path $link -Target $linkTarget.FullName | Out-Null
    $junctions.Add((Join-Path $temp 'image\app\local-notes.txt'))
    foreach ($serviced in $ServicedPackages) {
        $serviced=(Resolve-Path -LiteralPath $serviced).Path
        & $probe --servicing $serviced (Join-Path $temp 'image') $link
        if ($LASTEXITCODE) {throw "Direct servicing fixture failed ($LASTEXITCODE): $serviced"}
    }
    foreach ($older in $OlderPackages) {
        $older=(Resolve-Path -LiteralPath $older).Path
        $inventoryDir=(New-Item -ItemType Directory -Path (Join-Path $temp ([guid]::NewGuid().ToString('N').Substring(0,8)))).FullName
        $xml=Join-Path $inventoryDir 'extract.wxs'
        $extract=Join-Path $inventoryDir 'extract'
        $dark=Join-Path $root ('.tools\'+$tools.Installer.Directory+'\dark.exe')
        & $dark -nologo -x $extract -o $xml $older
        if ($LASTEXITCODE) {throw 'Could not extract offline MSI inventory fixture'}
        $doc=[xml][IO.File]::ReadAllText($xml)
        $olderVersion=$doc.SelectSingleNode("//*[local-name()='Product']").GetAttribute('Version')
        $tree=Join-Path $inventoryDir 'image'
        $dir=New-Item -ItemType Directory -Path (Join-Path $tree 'app\source\src\fish\ui')
        $junctions.Add((Join-Path $dir 'SavedLayoutsDialog.java'))
        foreach ($name in @('SavedLayoutsDialog.java','ThemeDesigner.java')) {
            $entry=$doc.SelectSingleNode("//*[local-name()='File' and @Name='$name']")
            if ($entry) {Copy-Item -LiteralPath ($entry.GetAttribute('Source')) -Destination (Join-Path $dir $name)}
        }
        & $probe --inventory $older $tree $link $olderVersion
        if ($LASTEXITCODE) {throw 'Older package inventory fixture failed'}
    }
    & $probe $setup (Join-Path $temp 'cache') (Join-Path $temp 'image') $link
    if ($LASTEXITCODE) {throw 'Repair fixture failed'}
    if ([IO.File]::ReadAllText($marker) -ne 'unchanged') {throw 'Junction target was modified'}
} finally {
    try {
        foreach ($candidate in $junctions) {
            $entry=Get-Item -LiteralPath $candidate -Force -ErrorAction SilentlyContinue
            if ($entry -and ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
                [IO.Directory]::Delete($candidate)
            }
        }
        Remove-Item -LiteralPath $temp.FullName -Recurse -Force
    } finally {
        foreach ($key in $environment.Keys) {[Environment]::SetEnvironmentVariable($key,$environment[$key])}
    }
}
