# -PublishedSetup is the Fish-0.10.4-setup.exe from Fish's releases. With it, the fixture also proves that this
# copy, and only an unchanged one, is accepted as a local source for a 0.10.4 installation. It is never run.
param([Parameter(Mandatory=$true)][string]$Distribution,[string[]]$OlderPackages=@(),[string[]]$ServicedPackages=@(),
    [string]$PublishedSetup)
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
        (Join-Path $root 'tests\native\setup-repair.c') -luser32 -lgdi32 -lshell32 -lole32 -loleaut32 -luuid -lmsi -lversion -lbcrypt -ldwmapi -lcomctl32 -ladvapi32 -lwinhttp -o $probe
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
    $published=@()
    if ($PublishedSetup) {
        $PublishedSetup=(Resolve-Path -LiteralPath $PublishedSetup).Path
        if ((Get-FileHash -LiteralPath $PublishedSetup).Hash -ne '002c72c4c9e844e6ea5962c50f77513425e5c94a58cd537033ef11d44863f9d9') { throw 'Not the published Fish 0.10.4 setup.' }
        $published=@($PublishedSetup)
    } else { Write-Host 'Published 0.10.4 installer not supplied (-PublishedSetup): its acceptance as a local source was not exercised.' }
    & $probe $setup (Join-Path $temp 'cache') (Join-Path $temp 'image') $link @published
    if ($LASTEXITCODE) {throw 'Repair fixture failed'}
    if ([IO.File]::ReadAllText($marker) -ne 'unchanged') {throw 'Junction target was modified'}
    # What a rollout relies on. A copy of setup is signed with a throwaway certificate that is made in memory and
    # never placed in a certificate store, to prove a signed setup still finds and verifies its MSI.
    $rollout=New-Item -ItemType Directory -Path (Join-Path $temp 'rollout')
    $signed='-'
    if ('System.Security.Cryptography.X509Certificates.CertificateRequest' -as [type]) {
        $key=[Security.Cryptography.RSA]::Create(2048)
        $request=[Security.Cryptography.X509Certificates.CertificateRequest]::new('CN=Fish setup fixture (not a real publisher)',$key,
            [Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.RSASignaturePadding]::Pkcs1)
        $usage=[Security.Cryptography.OidCollection]::new()
        [void]$usage.Add([Security.Cryptography.Oid]::new('1.3.6.1.5.5.7.3.3'))
        $request.CertificateExtensions.Add([Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]::new($usage,$true))
        $throwaway=$request.CreateSelfSigned([DateTimeOffset]::Now.AddMinutes(-5),[DateTimeOffset]::Now.AddDays(1))
        $pfx=Join-Path $rollout.FullName 'throwaway.pfx'
        $secret=[guid]::NewGuid().ToString('N')
        [IO.File]::WriteAllBytes($pfx,$throwaway.Export([Security.Cryptography.X509Certificates.X509ContentType]::Pfx,$secret))
        $signed=Join-Path $rollout.FullName (Split-Path -Leaf $setup)
        Copy-Item -LiteralPath $setup -Destination $signed
        & "$PSScriptRoot\sign-files.ps1" -Path $signed -Pfx $pfx -PfxPassword $secret -Timestamp none
        if (!(Get-AuthenticodeSignature -LiteralPath $signed).SignerCertificate) {throw 'The fixture setup was not signed'}
        if ((Get-Item -LiteralPath $signed).Length -le (Get-Item -LiteralPath $setup).Length) {throw 'Signing added no certificate table'}
        $check=Start-Process -FilePath $signed -ArgumentList '--verify-payload' -Wait -PassThru
        if ($check.ExitCode -ne 0) {throw 'A signed setup no longer finds or verifies its MSI'}
    } else { Write-Host 'Signed-setup check skipped: this .NET cannot make a throwaway certificate in memory.' }
    & $probe --rollout $rollout.FullName $signed
    if ($LASTEXITCODE) {throw 'Rollout fixture failed'}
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
