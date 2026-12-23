<#
  Starts the whole SecurePay stack on Windows, each part in its own window:
    - ML service   http://localhost:8000   (Python / FastAPI)
    - Backend      http://localhost:8080   (Spring Boot, via the Maven wrapper)
    - Frontend     http://localhost:5173   (React / Vite)
  First run installs what is missing (npm packages, Python venv, trained model). Later runs start in seconds.

  Usage:  .\scripts\start.ps1            (or double-click start-securepay.cmd)
          .\scripts\start.ps1 -NoMl      (skip the ML service; fraud checks use rules and behaviour only)
          .\scripts\stop.ps1             (stop everything)
#>
param([switch]$NoMl, [switch]$NoBrowser)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

function Step($text) { Write-Host "`n==> $text" -ForegroundColor Cyan }
function Fail($text) { Write-Host "`nERROR: $text" -ForegroundColor Red; exit 1 }

function Test-Port($port) {
    return [bool](Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue)
}

function Wait-Url($url, $name, $seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) {
        try {
            Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 3 | Out-Null
            Write-Host "    $name is up" -ForegroundColor Green
            return $true
        } catch { Start-Sleep -Seconds 2 }
    }
    Write-Host "    $name did not answer within $seconds s; check its window for errors" -ForegroundColor Yellow
    return $false
}

function Start-Window($title, $workDir, $command) {
    # -NoExit keeps the window open so errors stay readable; close the window (or run stop.ps1) to stop it.
    $full = "`$Host.UI.RawUI.WindowTitle = '$title'; Set-Location -LiteralPath '$workDir'; $command"
    Start-Process powershell -ArgumentList '-NoExit', '-ExecutionPolicy', 'Bypass', '-Command', $full | Out-Null
}

# ---------------------------------------------------------------- prerequisites
Step 'Checking tools'
$javaHome = $env:JAVA_HOME
if (-not $javaHome) { $javaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine') }
if (-not $javaHome -or -not (Test-Path (Join-Path $javaHome 'bin\java.exe'))) {
    $found = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -Filter 'jdk-21*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($found) { $javaHome = $found.FullName }
}
if (-not $javaHome -or -not (Test-Path (Join-Path $javaHome 'bin\java.exe'))) {
    Fail 'Java 21 not found. Install it with:  winget install EclipseAdoptium.Temurin.21.JDK   then open a new terminal.'
}
$env:JAVA_HOME = $javaHome
Write-Host "    Java:   $javaHome"
if (-not (Get-Command node -ErrorAction SilentlyContinue)) { Fail 'Node.js not found. Install version 22 or newer from https://nodejs.org.' }
if ([int]((node --version) -replace '^v(\d+)\..*$', '$1') -lt 22) { Fail "Node.js $(node --version) is too old. Install version 22 or newer from https://nodejs.org." }
Write-Host "    Node:   $(node --version)"
$python = Get-Command python -ErrorAction SilentlyContinue
if (-not $python -and -not $NoMl) {
    Write-Host '    Python not found: starting without the ML service.' -ForegroundColor Yellow
    $NoMl = $true
}

foreach ($p in 8080, 5173) {
    if (Test-Port $p) { Fail "Port $p is already in use. Run .\scripts\stop.ps1 first (or close whatever uses it)." }
}

# ---------------------------------------------------------------- ML service
if (-not $NoMl) {
    $ml = Join-Path $root 'ml-service'
    $venvPython = Join-Path $ml '.venv\Scripts\python.exe'
    if (-not (Test-Path $venvPython)) {
        Step 'Creating the Python environment (first run only)'
        python -m venv (Join-Path $ml '.venv')
        & $venvPython -m pip install --quiet --upgrade pip
        & $venvPython -m pip install --quiet -r (Join-Path $ml 'requirements.txt')
    }
    if (-not (Test-Path (Join-Path $ml 'models\fraud_model.joblib'))) {
        Step 'Training the fraud model on synthetic data (first run only, about a minute)'
        Push-Location $ml
        try {
            & $venvPython training\generate_data.py
            & $venvPython training\train.py
        } finally { Pop-Location }
    }
    if (Test-Port 8000) {
        Write-Host '    ML service already running on port 8000' -ForegroundColor Yellow
    } else {
        Step 'Starting the ML service'
        Start-Window 'SecurePay ML service :8000' $ml ".\.venv\Scripts\python.exe -m uvicorn api.main:app --host 127.0.0.1 --port 8000 --workers 2"
    }
}

# ---------------------------------------------------------------- backend
Step 'Starting the backend (first run downloads Maven and libraries, a few minutes)'
$backend = Join-Path $root 'backend'
$mlFlag = if ($NoMl) { 'false' } else { 'true' }
Start-Window 'SecurePay backend :8080' $backend "`$env:JAVA_HOME = '$javaHome'; `$env:ML_ENABLED = '$mlFlag'; .\mvnw.cmd -q spring-boot:run"

# ---------------------------------------------------------------- frontend
$frontend = Join-Path $root 'frontend'
if (-not (Test-Path (Join-Path $frontend 'node_modules'))) {
    Step 'Installing frontend packages (first run only)'
    Push-Location $frontend
    try { npm install --no-fund --no-audit } finally { Pop-Location }
}
Step 'Starting the frontend'
Start-Window 'SecurePay frontend :5173' $frontend 'npm run dev'

# ---------------------------------------------------------------- wait and open
Step 'Waiting for everything to come up'
if (-not $NoMl) { Wait-Url 'http://127.0.0.1:8000/health' 'ML service' 60 | Out-Null }
# Readiness (not plain health) turns UP only after startup work such as seeding the demo data has finished.
$backendUp = Wait-Url 'http://localhost:8080/actuator/health/readiness' 'Backend' 600
Wait-Url 'http://localhost:5173' 'Frontend' 60 | Out-Null

Write-Host "`nSecurePay is running:" -ForegroundColor Green
Write-Host '    App      http://localhost:5173'
Write-Host '    API docs http://localhost:8080/swagger-ui.html'
Write-Host '    Demo logins and PIN: see .env.example (local test values)'
Write-Host '    Stop:    .\scripts\stop.ps1'
if ($backendUp -and -not $NoBrowser) { Start-Process 'http://localhost:5173' }
