# Exercises Install-Fish.ps1 against scratch folders only: no registry, and shortcuts go to a scratch folder.
param([Parameter(Mandatory=$true)][string]$Image)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$image=(Resolve-Path -LiteralPath $Image).Path
$temp=(New-Item -ItemType Directory -Path (Join-Path $root ('build\script-fixture-'+[guid]::NewGuid().ToString('N').Substring(0,8)))).FullName
$saved=@{}
foreach ($key in @('FISH_TEST_SKIP_REGISTRY','FISH_TEST_USER_PROGRAMS','FISH_TEST_USER_DESKTOP')) { $saved[$key]=[Environment]::GetEnvironmentVariable($key) }
$junction=$null; $stand=$null
function Require([bool]$Condition,[string]$What) { if (-not $Condition) { throw "Script installer fixture failed: $What" } }
function Install([string]$Destination) {
    $output=& powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $root 'Install-Fish.ps1') -Source $image -Destination $Destination -Quiet 2>&1
    if ($LASTEXITCODE) { throw "Install-Fish.ps1 stopped for '$Destination': $output" }
}
try {
    $env:FISH_TEST_SKIP_REGISTRY='1'
    $env:FISH_TEST_USER_PROGRAMS=Join-Path $temp 'programs'
    $env:FISH_TEST_USER_DESKTOP=Join-Path $temp 'desktop'
    $outside=New-Item -ItemType Directory -Path (Join-Path $temp 'outside')
    [IO.File]::WriteAllText((Join-Path $outside.FullName 'keep.txt'),'mine')

    # An empty destination, then the same destination again with leftovers, settings and a link in it.
    $dest=Join-Path $temp 'Fish'
    Install $dest
    Require (Test-Path -LiteralPath (Join-Path $dest 'Fish.exe')) 'a fresh installation has its launcher'
    [IO.File]::WriteAllText((Join-Path $dest 'leftover.txt'),'old')
    New-Item -ItemType Directory -Path (Join-Path $dest 'app\stale\deep') | Out-Null
    [IO.File]::WriteAllText((Join-Path $dest 'app\stale\deep\old.bin'),'old')
    (Get-Item -LiteralPath (Join-Path $dest 'leftover.txt')).IsReadOnly=$true
    New-Item -ItemType Directory -Path (Join-Path $dest 'portable\keys') | Out-Null
    [IO.File]::WriteAllText((Join-Path $dest 'portable\workspace.xml'),'<workspace/>')
    [IO.File]::WriteAllText((Join-Path $dest 'portable\keys\map.txt'),'mine')
    $junction=Join-Path $dest 'linked'
    New-Item -ItemType Junction -Path $junction -Target $outside.FullName | Out-Null
    Install $dest
    $junction=$null
    Require (Test-Path -LiteralPath (Join-Path $dest 'Fish.exe')) 'a mixed folder is replaced, not refused'
    Require (-not (Test-Path -LiteralPath (Join-Path $dest 'leftover.txt')) -and -not (Test-Path -LiteralPath (Join-Path $dest 'app\stale')) -and -not (Test-Path -LiteralPath (Join-Path $dest 'linked'))) 'leftovers, read-only files and links are removed'
    Require ([IO.File]::ReadAllText((Join-Path $dest 'portable\workspace.xml')) -eq '<workspace/>' -and
        [IO.File]::ReadAllText((Join-Path $dest 'portable\keys\map.txt')) -eq 'mine') 'Fish settings inside the folder are kept in place'
    Require ([IO.File]::ReadAllText((Join-Path $outside.FullName 'keep.txt')) -eq 'mine') 'a link is unlinked, never followed'
    Require (@(Get-ChildItem -LiteralPath $temp -Directory | Where-Object { $_.Name -notin @('Fish','outside','programs','desktop') }).Count -eq 0) 'no set-aside copy is left behind'

    # An earlier Fish with no inventory at all (for example a portable ZIP unpacked by hand).
    $bare=Join-Path $temp 'Bare'
    New-Item -ItemType Directory -Path (Join-Path $bare 'app') | Out-Null
    [IO.File]::WriteAllText((Join-Path $bare 'Fish.exe'),'old'); [IO.File]::WriteAllText((Join-Path $bare 'app\Fish.jar'),'old')
    [IO.File]::WriteAllText((Join-Path $bare 'notes.txt'),'old')
    Install $bare
    Require ((Get-Item -LiteralPath (Join-Path $bare 'Fish.exe')).Length -gt 1000 -and -not (Test-Path -LiteralPath (Join-Path $bare 'notes.txt'))) 'an unlisted earlier Fish is replaced'

    # Settings stored loose in the installation folder itself.
    [IO.File]::WriteAllText((Join-Path $bare 'workspace.xml'),'<workspace/>')
    [IO.File]::WriteAllText((Join-Path $bare 'my-keys.txt'),'mine')
    Install $bare
    Require ([IO.File]::ReadAllText((Join-Path $bare 'workspace.xml')) -eq '<workspace/>' -and (Test-Path -LiteralPath (Join-Path $bare 'my-keys.txt')) -and (Get-Item -LiteralPath (Join-Path $bare 'Fish.exe')).Length -gt 1000) 'settings loose in the folder survive an update'

    # Somebody else's folder.
    $documents=Join-Path $temp 'Documents'
    New-Item -ItemType Directory -Path $documents | Out-Null
    [IO.File]::WriteAllText((Join-Path $documents 'thesis.docx'),'mine')
    Install $documents
    Require ((Test-Path -LiteralPath (Join-Path $documents 'Fish\Fish.exe')) -and -not (Test-Path -LiteralPath (Join-Path $documents 'Fish.exe')) -and [IO.File]::ReadAllText((Join-Path $documents 'thesis.docx')) -eq 'mine') 'a foreign folder is left alone and Fish gets its own folder inside it'

    # A program running as this installation's Fish.exe is closed rather than reported.
    $launcher=Join-Path $dest 'Fish.exe'
    Remove-Item -LiteralPath $launcher -Force
    Copy-Item -LiteralPath (Join-Path $env:SystemRoot 'System32\cmd.exe') -Destination $launcher
    $stand=Start-Process -FilePath $launcher -ArgumentList '/k' -WindowStyle Hidden -PassThru
    Start-Sleep -Milliseconds 800
    Require (-not $stand.HasExited) 'the stand-in for a running Fish started'
    Install $dest
    Require ($stand.WaitForExit(5000)) 'a running Fish is closed by the installer'
    Require ((Get-FileHash -LiteralPath $launcher).Hash -eq (Get-FileHash -LiteralPath (Join-Path $image 'Fish.exe')).Hash) 'the installation is replaced after Fish closes'
    Write-Output 'Script installer: replaces a mixed or unlisted Fish folder, keeps Fish settings, unlinks links, leaves foreign folders alone, and closes a running Fish.'
} finally {
    if ($stand -and -not $stand.HasExited) { Stop-Process -Id $stand.Id -Force -ErrorAction SilentlyContinue }
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key,$saved[$key]) }
    Get-ChildItem -LiteralPath $temp -Recurse -Force -Attributes ReparsePoint -ErrorAction SilentlyContinue | ForEach-Object { [IO.Directory]::Delete($_.FullName) }
    Remove-Item -LiteralPath $temp -Recurse -Force -ErrorAction SilentlyContinue
}
