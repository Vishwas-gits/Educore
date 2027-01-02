# EduCore Interactive Launcher (Primary EDUCORE Oracle Database)
# Zero hardcoded credentials: prompts securely if EDU_PASSWORD is not set in the current session.

$ErrorActionPreference = "Stop"

# Ensure Docker Oracle container is running
$running = docker ps --filter "name=^educore-oracle$" --format "{{.Names}}" 2>$null
if (-not $running) {
    Write-Host "Starting educore-oracle Docker container..."
    docker start educore-oracle | Out-Null
}

$env:EDU_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
if ($env:EDU_USER -ne "EDUCORE") {
    Remove-Item Env:EDU_PASSWORD -ErrorAction SilentlyContinue
}
$env:EDU_USER = "EDUCORE"
$prompted = -not $env:EDU_PASSWORD
if (-not $env:EDU_PASSWORD) {
    $sec = Read-Host "Enter Oracle password for $($env:EDU_USER)" -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try {
        $env:EDU_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

Write-Host "Launching EduCore Swing application against $($env:EDU_USER) ($($env:EDU_URL))..."
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    mvn -q compile exec:java "-Dexec.mainClass=com.educore.Main"
    if ($LASTEXITCODE -ne 0) { throw "EduCore launch failed." }
} finally {
    Pop-Location
    if ($prompted) { Remove-Item Env:EDU_PASSWORD -ErrorAction SilentlyContinue }
}
