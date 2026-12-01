<#
  Stops the SecurePay stack started by start.ps1 by ending whatever listens on its three ports.
  Usage: .\scripts\stop.ps1
#>
$ports = @{ 8000 = 'ML service'; 8080 = 'Backend'; 5173 = 'Frontend' }
foreach ($port in $ports.Keys) {
    $owners = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique
    if (-not $owners) {
        Write-Host "$($ports[$port]) (port $port): not running"
        continue
    }
    foreach ($procId in $owners) {
        try {
            $name = (Get-Process -Id $procId -ErrorAction Stop).ProcessName
            Stop-Process -Id $procId -Force -ErrorAction Stop
            Write-Host "$($ports[$port]) (port $port): stopped $name ($procId)" -ForegroundColor Green
        } catch {
            Write-Host "$($ports[$port]) (port $port): could not stop process $procId ($($_.Exception.Message))" -ForegroundColor Yellow
        }
    }
}
