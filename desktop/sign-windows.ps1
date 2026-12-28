param(
    [string]$Version = "1.0.0",
    [string]$Password = "DotMeloSign2026"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$ExePath = Join-Path $RepoRoot "release-apks\DotMelo-v$Version-Windows-x64.exe"
$PfxPath = Join-Path $RepoRoot "dotmelo-win-codesign.pfx"
$CerPath = Join-Path $RepoRoot "dotmelo-win-codesign.cer"

if (!(Test-Path $ExePath)) {
    throw "Missing executable: $ExePath. Run .\desktop\build-windows.ps1 first."
}

$secPwd = ConvertTo-SecureString -String $Password -Force -AsPlainText

if (!(Test-Path $PfxPath)) {
    Write-Host "Generating private Windows Code Signing certificate (kept locally in gitignored dotmelo-win-codesign.pfx)..."
    $cert = New-SelfSignedCertificate `
        -Type CodeSigningCert `
        -Subject "CN=DotMelo Open Source (Aditya Saini), O=DotMelo, C=IN" `
        -KeyAlgorithm RSA `
        -KeyLength 2048 `
        -HashAlgorithm SHA256 `
        -CertStoreLocation "Cert:\CurrentUser\My" `
        -NotAfter (Get-Date).AddYears(5)

    Export-PfxCertificate -Cert $cert -FilePath $PfxPath -Password $secPwd | Out-Null
    Export-Certificate -Cert $cert -FilePath $CerPath | Out-Null
    $signingCert = $cert
} else {
    $signingCert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($PfxPath, $secPwd)
}

Write-Host "Signing $ExePath..."
$sig = Set-AuthenticodeSignature -FilePath $ExePath -Certificate $signingCert -HashAlgorithm SHA256
$verified = Get-AuthenticodeSignature -FilePath $ExePath
if ($null -eq $verified.SignerCertificate -or $verified.Status -eq "HashMismatch") {
    throw "Authenticode signature missing or corrupted: $($verified.Status) - $($verified.StatusMessage)"
}
Write-Host "Signature Embedded: Status=$($verified.Status) | Subject=$($verified.SignerCertificate.Subject) | Thumbprint=$($verified.SignerCertificate.Thumbprint)"
if ($verified.Status -ne "Valid") {
    Write-Host "Note: Self-signed certificate is valid cryptographically ($($verified.StatusMessage)). Local cert exported to dotmelo-win-codesign.cer."
}
