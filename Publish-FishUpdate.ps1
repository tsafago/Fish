<#
.SYNOPSIS
Publishes a Fish release to an update folder.

.DESCRIPTION
Copies one release folder (made by the build as update-share\<version>) to the update folder under a temporary name,
checks the copy against release.json, and only then gives it its real name. Fish ignores every folder that is not
named exactly by a version, so nobody is offered a release that is still being copied.

Run it as someone who may write to the update folder. Everyone else needs read access only.

.PARAMETER Drop
The folder made by the build: either update-share (holding one <version> folder) or the <version> folder itself.

.PARAMETER Share
The update folder to publish to: the one Fish has been pointed at (Settings > Updates, or updates.folder in a
deployed settings file). It must exist already.

.PARAMETER Replace
Publish over a release of the same version that is already there with different contents.

.EXAMPLE
.\Publish-FishUpdate.ps1 -Share '\\server\share\Fish updates'

.EXAMPLE
.\Publish-FishUpdate.ps1 -Share 'D:\Fish updates' -WhatIf
#>
[CmdletBinding(SupportsShouldProcess=$true)]
param(
    [string]$Drop = (Join-Path $PSScriptRoot 'update-share'),
    [Parameter(Mandatory=$true)][string]$Share,
    [switch]$Replace
)
$ErrorActionPreference='Stop'

function Read-Release([string]$Folder) {
    $file=Join-Path $Folder 'release.json'
    if (-not (Test-Path -LiteralPath $file)) { return $null }
    $release=[IO.File]::ReadAllText($file) | ConvertFrom-Json
    $name=Split-Path -Leaf $Folder
    if ($release.format -ne 1 -or $release.product -cne 'Fish' -or $release.channel -cnotin @('beta','stable') -or
            $release.version -notmatch '^(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})$' -or
            $release.installer -cne "Fish-$($release.version)-setup.exe" -or $release.sha256 -notmatch '^[0-9a-fA-F]{64}$') {
        throw "'$file' is not a Fish release description."
    }
    $release
}
function Test-Installer([string]$Folder,$Release) {
    $installer=Join-Path $Folder $Release.installer
    (Test-Path -LiteralPath $installer) -and ((Get-Item -LiteralPath $installer).Length -eq [long]$Release.size) -and
        ((Get-FileHash -LiteralPath $installer -Algorithm SHA256).Hash -ieq $Release.sha256)
}

$Drop=(Resolve-Path -LiteralPath $Drop).Path
if (-not (Test-Path -LiteralPath (Join-Path $Drop 'release.json'))) {
    $found=@(Get-ChildItem -LiteralPath $Drop -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'release.json') })
    if ($found.Count -ne 1) { throw "'$Drop' must hold exactly one release folder with a release.json; it holds $($found.Count). Pass the release folder as -Drop." }
    $Drop=$found[0].FullName
}
$release=Read-Release $Drop
$version=$release.version
if ((Split-Path -Leaf $Drop) -cne $version) { throw "The folder '$Drop' must be named $version, the version in its release.json." }
if (-not (Test-Installer $Drop $release)) { throw "$($release.installer) in '$Drop' does not match the size and SHA-256 in its release.json. Build the release again." }

if (-not (Test-Path -LiteralPath $Share)) { throw "Cannot reach '$Share'. Connect to the network, or check that you may open that folder." }
$target=Join-Path $Share $version
$existing=$null
if (Test-Path -LiteralPath $target) {
    try { $existing=Read-Release $target } catch { $existing=$null }
    if ($existing -and $existing.sha256 -ieq $release.sha256 -and (Test-Installer $target $existing)) {
        Write-Host "Fish $version is already published in '$target' with this same setup. Nothing to do."
        return
    }
    if (-not $Replace) { throw "'$target' already exists with different or incomplete contents. Publish a new version, or pass -Replace to put this one in its place." }
}
if (-not $PSCmdlet.ShouldProcess($target,"Publish Fish $version ($($release.channel), $([long]$release.size) bytes)")) { return }

$stamp=[guid]::NewGuid().ToString('N').Substring(0,8)
$incoming=Join-Path $Share ".publishing-$version-$stamp"
$outgoing=Join-Path $Share ".replaced-$version-$stamp"
$published=$false
try {
    New-Item -ItemType Directory -Path $incoming | Out-Null
    Write-Host "Copying $($release.installer) to the update folder..."
    Copy-Item -LiteralPath (Join-Path $Drop $release.installer) -Destination $incoming
    $notes=Join-Path $Drop 'release-notes.md'
    if (Test-Path -LiteralPath $notes) { Copy-Item -LiteralPath $notes -Destination $incoming }
    Copy-Item -LiteralPath (Join-Path $Drop 'release.json') -Destination $incoming
    Write-Host 'Checking the copy...'
    if (-not (Test-Installer $incoming $release)) { throw 'The copy in the update folder does not match release.json. Nothing was published; try again.' }
    if (Test-Path -LiteralPath $target) { Rename-Item -LiteralPath $target -NewName (Split-Path -Leaf $outgoing) }
    Rename-Item -LiteralPath $incoming -NewName $version
    $published=$true
} finally {
    if (-not $published) {
        if (Test-Path -LiteralPath $incoming) { Remove-Item -LiteralPath $incoming -Recurse -Force -ErrorAction SilentlyContinue }
        if ((Test-Path -LiteralPath $outgoing) -and -not (Test-Path -LiteralPath $target)) { Rename-Item -LiteralPath $outgoing -NewName $version }
    }
}
if (Test-Path -LiteralPath $outgoing) { Remove-Item -LiteralPath $outgoing -Recurse -Force -ErrorAction SilentlyContinue }
$audience=if ($release.channel -ceq 'beta') { 'people whose update channel includes betas (the default)' } else { 'everyone' }
Write-Host "Published Fish $version to '$target'. Fish offers it to $audience at their next update check."
