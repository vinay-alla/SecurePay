# Creates .env from .env.example with fresh random secrets. Refuses to overwrite an existing .env.
$root = Split-Path -Parent $PSScriptRoot
$target = Join-Path $root '.env'
if (Test-Path $target) { Write-Error '.env already exists; delete it first if you want new secrets.'; exit 1 }
function New-Secret([int]$length = 48) {
    $bytes = New-Object byte[] 64
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    ([Convert]::ToBase64String($bytes) -replace '[/+=]', '').Substring(0, $length)
}
$lines = Get-Content (Join-Path $root '.env.example') | ForEach-Object {
    if ($_ -like 'JWT_SECRET=*') { "JWT_SECRET=$(New-Secret)" }
    elseif ($_ -like 'DATA_ENCRYPTION_KEY=*') { "DATA_ENCRYPTION_KEY=$(New-Secret)" }
    elseif ($_ -like 'DB_PASSWORD=*') { "DB_PASSWORD=$(New-Secret 24)" }
    elseif ($_ -like 'GRAFANA_ADMIN_PASSWORD=*') { "GRAFANA_ADMIN_PASSWORD=$(New-Secret 24)" }
    else { $_ }
}
[System.IO.File]::WriteAllLines($target, $lines)
Write-Host 'Wrote .env with new random secrets. Never commit it.'
