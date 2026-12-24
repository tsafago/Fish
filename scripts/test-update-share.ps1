# Rehearses publishing to an update folder and updating from it with the real build output, in a scratch folder:
# the drop made by new-update-drop.ps1, Publish-FishUpdate.ps1, and Fish's own folder reader, staging and Windows
# inspection. It reads and writes nothing outside that scratch folder and never runs setup.
param([Parameter(Mandatory=$true)][string]$Distribution)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$dist=(Resolve-Path -LiteralPath $Distribution).Path
$setup=(Get-Item (Join-Path $dist 'Fish-*-setup.exe')).FullName
$version=(Get-Item $setup).VersionInfo.ProductVersion
$publish=Join-Path $root 'Publish-FishUpdate.ps1'
$temp=(New-Item -ItemType Directory -Path (Join-Path $root ('build\update-share-fixture-'+[guid]::NewGuid().ToString('N').Substring(0,8)))).FullName
function Assert([bool]$Condition,[string]$Message) { if (-not $Condition) { throw "Update folder fixture: $Message" } }
function Refuses([scriptblock]$Action,[string]$Message) {
    $refused=$false
    try { & $Action *> $null } catch { $refused=$true }
    Assert $refused $Message
}
try {
    # 1. The drop the build makes.
    $drop=Join-Path $temp 'drop'
    & "$PSScriptRoot\new-update-drop.ps1" -Setup $setup -Output $drop -Channel beta -Notes (Join-Path $root 'RELEASE-NOTES.md') | Out-Null
    $release=Join-Path $drop $version
    $names=@(Get-ChildItem -LiteralPath $release | Sort-Object Name | ForEach-Object Name)
    Assert (($names -join '|') -ceq "Fish-$version-setup.exe|release.json|release-notes.md") "the drop holds exactly the setup, its notes and release.json: $names"
    $bytes=[IO.File]::ReadAllBytes((Join-Path $release 'release.json'))
    Assert ($bytes[0] -eq 0x7B) 'release.json starts with { and has no byte order mark'
    $json=[Text.Encoding]::UTF8.GetString($bytes) | ConvertFrom-Json
    Assert ($json.format -eq 1 -and $json.product -ceq 'Fish' -and $json.version -ceq $version -and $json.channel -ceq 'beta' `
        -and $json.installer -ceq "Fish-$version-setup.exe" -and [long]$json.size -eq (Get-Item $setup).Length `
        -and $json.sha256 -ceq (Get-FileHash $setup -Algorithm SHA256).Hash.ToLowerInvariant()) 'release.json describes exactly the built setup'
    Assert (-not ([Text.Encoding]::UTF8.GetString($bytes) -match 'https?:|\\\\\\\\|[A-Za-z]:\\\\')) 'release.json holds no address and no path'
    Refuses { & "$PSScriptRoot\new-update-drop.ps1" -Setup $setup -Output $drop } 'a release folder is not made twice'
    $renamed=Join-Path $temp 'Fish-setup.exe'; Copy-Item -LiteralPath $setup -Destination $renamed
    Refuses { & "$PSScriptRoot\new-update-drop.ps1" -Setup $renamed -Output (Join-Path $temp 'other') } 'a setup under another name is refused'

    # 2. Publishing it to a scratch update folder.
    $share=(New-Item -ItemType Directory -Path (Join-Path $temp 'share')).FullName
    Refuses { & $publish -Drop $drop -Share (Join-Path $temp 'no-such-share') } 'publishing to a folder that cannot be reached is refused'
    Assert (-not ([IO.File]::ReadAllText($publish) -match '\$Share\s*=')) 'the publishing script has no built-in folder; it must be told one'
    & $publish -Drop $drop -Share $share -WhatIf | Out-Null
    Assert (@(Get-ChildItem -LiteralPath $share -Force).Count -eq 0) '-WhatIf publishes nothing'
    & $publish -Drop $drop -Share $share | Out-Null
    $published=Join-Path $share $version
    Assert ((@(Get-ChildItem -LiteralPath $share -Force | ForEach-Object Name) -join '|') -ceq $version) 'the update folder holds the release folder and no temporary one'
    Assert ((Get-FileHash (Join-Path $published "Fish-$version-setup.exe") -Algorithm SHA256).Hash -ieq $json.sha256) 'the published setup is the built one'
    $stamp=(Get-Item (Join-Path $published 'release.json')).LastWriteTimeUtc
    & $publish -Drop $release -Share $share | Out-Null
    Assert ((Get-Item (Join-Path $published 'release.json')).LastWriteTimeUtc -eq $stamp) 'publishing the same release again changes nothing'
    # A different build of the same version.
    $rebuilt=Join-Path $temp "rebuilt\$version"; Copy-Item -LiteralPath $release -Destination $rebuilt -Recurse
    $other=Join-Path $rebuilt "Fish-$version-setup.exe"
    $stream=[IO.File]::Open($other,[IO.FileMode]::Open); try { $stream.Position=$stream.Length-1; $b=$stream.ReadByte(); $stream.Position=$stream.Length-1; $stream.WriteByte($b -bxor 1) } finally { $stream.Dispose() }
    Refuses { & $publish -Drop $rebuilt -Share $share } 'a drop whose setup does not match its release.json is refused'
    $otherHash=(Get-FileHash $other -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText((Join-Path $rebuilt 'release.json'),[IO.File]::ReadAllText((Join-Path $rebuilt 'release.json')).Replace($json.sha256,$otherHash))
    Refuses { & $publish -Drop $rebuilt -Share $share } 'another build of a published version is refused without -Replace'
    Assert ((Get-FileHash (Join-Path $published "Fish-$version-setup.exe") -Algorithm SHA256).Hash -ieq $json.sha256) 'and the published release is untouched'
    & $publish -Drop $rebuilt -Share $share -Replace | Out-Null
    Assert ((Get-FileHash (Join-Path $published "Fish-$version-setup.exe") -Algorithm SHA256).Hash -ieq $otherHash `
        -and (@(Get-ChildItem -LiteralPath $share -Force | ForEach-Object Name) -join '|') -ceq $version) '-Replace puts the new build in place and leaves nothing else behind'
    & $publish -Drop $release -Share $share -Replace | Out-Null

    # 3. Fish reading that folder: discovery, local staging, Windows inspection, and the launch boundary.
    $tools=Import-PowerShellDataFile (Join-Path $root 'tools.psd1')
    $jdk=Join-Path $root ('.tools\'+$tools.Jdk.Directory)
    $fx=Join-Path $root ('.tools\'+$tools.JavafxSdk.Directory+'\lib')
    $classes=Join-Path $root 'build\classes'
    Assert (Test-Path -LiteralPath (Join-Path $classes 'fish\update\Updates.class')) 'build the application first: .\build.ps1 Build'
    $probe=Join-Path $temp 'probe-classes'
    & "$jdk\bin\javac.exe" --release 25 -encoding UTF-8 -cp $classes -d $probe (Join-Path $root 'tests\fish\UpdateDropProbe.java')
    if ($LASTEXITCODE) { throw 'Could not compile the update probe.' }
    function Probe([string]$Folder,[string]$Mode) {
        $scratch=(New-Item -ItemType Directory -Path (Join-Path $temp ('probe-'+[guid]::NewGuid().ToString('N').Substring(0,8)))).FullName
        Push-Location $root
        try {
            & "$jdk\bin\java.exe" -ea '-Dfish.testMode=true' '--enable-native-access=javafx.graphics,ALL-UNNAMED' --module-path $fx `
                --add-modules 'javafx.base,javafx.controls,javafx.graphics,javafx.swing' -cp "$classes;$probe" fish.update.UpdateDropProbe $Folder $version $scratch $Mode
            if ($LASTEXITCODE) { throw "Update probe failed ($Mode)." }
        } finally { Pop-Location }
    }
    Probe $share 'published'
    # A release copied by hand that has not finished: the setup without release.json, then release.json beside half a setup.
    $copying=(New-Item -ItemType Directory -Path (Join-Path $temp "copying\$version")).FullName
    Copy-Item -LiteralPath (Join-Path $release "Fish-$version-setup.exe") -Destination $copying
    Probe (Split-Path -Parent $copying) 'unfinished'
    Copy-Item -LiteralPath (Join-Path $release 'release.json') -Destination $copying
    $half=[IO.File]::Open((Join-Path $copying "Fish-$version-setup.exe"),[IO.FileMode]::Open); try { $half.SetLength([long]($half.Length/2)) } finally { $half.Dispose() }
    Probe (Split-Path -Parent $copying) 'unfinished'
    # The right size and the wrong contents: offered, then refused before anything is run.
    $altered=(New-Item -ItemType Directory -Path (Join-Path $temp "altered\$version")).FullName
    Copy-Item -LiteralPath $other -Destination $altered
    Copy-Item -LiteralPath (Join-Path $release 'release.json') -Destination $altered
    Probe (Split-Path -Parent $altered) 'altered'
    Write-Host "Update folder rehearsal for Fish ${version}: the drop, publishing (-WhatIf, repeat, refusal, -Replace) and Fish's reading of it all behaved as documented. Nothing outside the scratch folder was touched and setup was not run."
} finally {
    Remove-Item -LiteralPath $temp -Recurse -Force -ErrorAction SilentlyContinue
}
