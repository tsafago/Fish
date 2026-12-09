# Authenticode-signs release files when a code-signing certificate has been supplied, and does nothing
# when none has. Nothing about the certificate is kept in the repository; it is named by environment
# variables on the build machine:
#
#   FISH_SIGN_THUMBPRINT     thumbprint of a code-signing certificate in the CurrentUser or LocalMachine
#                            "My" store (a hardware token or cloud HSM that exposes one works the same way)
#   FISH_SIGN_PFX            or: path of a .pfx file
#   FISH_SIGN_PFX_PASSWORD   its password
#   FISH_SIGN_TIMESTAMP      RFC 3161 timestamp server; http://timestamp.digicert.com when unset, "none" for none
#
# -Required turns "no certificate" into an error, for a release build that must not go out unsigned.
param([Parameter(Mandatory=$true)][string[]]$Path,[string]$Thumbprint=$env:FISH_SIGN_THUMBPRINT,[string]$Pfx=$env:FISH_SIGN_PFX,
    [string]$PfxPassword=$env:FISH_SIGN_PFX_PASSWORD,[string]$Timestamp=$env:FISH_SIGN_TIMESTAMP,[switch]$Required)
$ErrorActionPreference='Stop'
if (!$Thumbprint -and !$Pfx) {
    if ($Required) { throw 'A signed build was asked for, but neither FISH_SIGN_THUMBPRINT nor FISH_SIGN_PFX is set.' }
    Write-Host ('Not signed (no code-signing certificate configured): '+(($Path | ForEach-Object { Split-Path -Leaf $_ }) -join ', '))
    return
}
$certificate=$null
if ($Thumbprint) {
    $wanted=($Thumbprint -replace '[^0-9A-Fa-f]','').ToUpperInvariant()
    $certificate=Get-ChildItem Cert:\CurrentUser\My,Cert:\LocalMachine\My -CodeSigningCert -ErrorAction SilentlyContinue |
        Where-Object { $_.Thumbprint -eq $wanted -and $_.HasPrivateKey } | Select-Object -First 1
    if (!$certificate) { throw "No code-signing certificate with a private key and thumbprint $wanted is in the CurrentUser or LocalMachine certificate store." }
} else {
    $certificate=New-Object System.Security.Cryptography.X509Certificates.X509Certificate2 -ArgumentList (Resolve-Path -LiteralPath $Pfx).Path,$PfxPassword
    if (!$certificate.HasPrivateKey) { throw 'The PFX file holds no private key.' }
}
$codeSigning=$certificate.Extensions | Where-Object { $_ -is [System.Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension] } |
    ForEach-Object { $_.EnhancedKeyUsages } | Where-Object { $_.Value -eq '1.3.6.1.5.5.7.3.3' }
if (!$codeSigning) { throw 'The certificate is not valid for code signing.' }
if ($certificate.NotAfter -lt (Get-Date)) { throw "The code-signing certificate expired on $($certificate.NotAfter)." }
if (!$Timestamp) { $Timestamp='http://timestamp.digicert.com' }
foreach ($file in $Path) {
    $file=(Resolve-Path -LiteralPath $file).Path
    $arguments=@{FilePath=$file;Certificate=$certificate;HashAlgorithm='SHA256'}
    if ($Timestamp -ne 'none') { $arguments.TimestampServer=$Timestamp }
    $signature=Set-AuthenticodeSignature @arguments
    if (!$signature.SignerCertificate -or $signature.SignerCertificate.Thumbprint -ne $certificate.Thumbprint -or
            $signature.Status -in @('NotSigned','HashMismatch','NotSupportedFileFormat','Incompatible')) {
        throw "Signing failed for $file`: $($signature.Status) $($signature.StatusMessage)"
    }
    # A certificate this computer does not trust still signs; say so rather than pass it off as a trusted release.
    $note=if ($signature.Status -eq 'Valid') { '' } else { " (signature present; this computer reports: $($signature.Status))" }
    Write-Host "Signed $(Split-Path -Leaf $file) as $($certificate.Subject)$note"
}
