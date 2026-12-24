# Makes the folder that is copied to an update folder for one release:
#
#   <Output>\<version>\Fish-<version>-setup.exe    exactly the setup given, signed or not
#   <Output>\<version>\release-notes.md            optional; shown in Settings > Updates
#   <Output>\<version>\release.json                version, channel, and the size and SHA-256 of that setup
#
# Fish reads only these names, from a folder named by the version. release.json holds no path and no
# address, and Fish ignores anything in it that it does not know.
param(
    [Parameter(Mandatory=$true)][string]$Setup,
    [Parameter(Mandatory=$true)][string]$Output,
    # beta: offered to people whose update channel is "All releases (including betas)", the default. stable: to everyone.
    [ValidateSet('beta','stable')][string]$Channel='beta',
    [string]$Notes
)
$ErrorActionPreference='Stop'
$source=Get-Item -LiteralPath $Setup
$version=$source.VersionInfo.ProductVersion
if ($version -notmatch '^(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})$') { throw "'$($source.Name)' does not carry a Fish version (X.Y.Z)." }
if ($source.Name -cne "Fish-$version-setup.exe") { throw "Setup for Fish $version must be named Fish-$version-setup.exe, not $($source.Name)." }
if ($source.Length -gt 128MB) { throw "This setup is $($source.Length) bytes. Fish accepts an update of at most $(128MB) bytes." }
$check=Start-Process -FilePath $source.FullName -ArgumentList '--verify-payload' -Wait -PassThru
if ($check.ExitCode -ne 0) { throw 'This setup does not verify its own contents; it is damaged or is not a Fish setup.' }
if ($Notes) {
    $notesFile=Get-Item -LiteralPath $Notes
    if ($notesFile.Length -gt 65536) { throw 'Release notes may be at most 65,536 bytes.' }
}
$folder=Join-Path $Output $version
if (Test-Path -LiteralPath $folder) { throw "'$folder' already exists. Remove it first; a release is made once." }
New-Item -ItemType Directory -Force -Path $folder | Out-Null
$copy=Join-Path $folder $source.Name
Copy-Item -LiteralPath $source.FullName -Destination $copy
if ($Notes) { Copy-Item -LiteralPath $notesFile.FullName -Destination (Join-Path $folder 'release-notes.md') }
$signature=Get-AuthenticodeSignature -LiteralPath $copy
$manifest=[ordered]@{
    format=1
    product='Fish'
    version=$version
    channel=$Channel
    installer=$source.Name
    size=(Get-Item -LiteralPath $copy).Length
    sha256=(Get-FileHash -LiteralPath $copy -Algorithm SHA256).Hash.ToLowerInvariant()
    # For the people publishing. Fish decides nothing from these two.
    signature=[string]$signature.Status
    signer=$(if ($signature.SignerCertificate) { $signature.SignerCertificate.Subject } else { '' })
}
# Written last, so a folder without it is plainly unfinished. UTF-8 without a byte order mark.
[IO.File]::WriteAllText((Join-Path $folder 'release.json'),(($manifest | ConvertTo-Json)+"`r`n"),[Text.UTF8Encoding]::new($false))
Write-Host "Update drop for Fish $version ($Channel, $($manifest.signature)): $folder"
