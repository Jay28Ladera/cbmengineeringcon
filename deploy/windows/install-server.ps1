<#
  One-time setup of THIS PC as the CBM Portal server.  Run as Administrator:
    Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\install-server.ps1

  Expects C:\cbmportal to hold: admin-system.jar, cbm-service.exe (WinSW), cbm-service.xml (filled in).
  It will:
    1. stop any portal already running on port 8080 (e.g. a run from the IDE)
    2. lock the config file (it holds passwords) to Administrators + SYSTEM
    3. install and start the "CBM Portal" Windows service (auto start, restart on crash)
    4. open port 8080 in Windows Firewall for the office network (Private/Domain only)
    5. keep the PC from sleeping on AC power
    6. schedule a nightly database backup at 11:00 PM (keeps 14 days)
#>
param([string]$Root = 'C:\cbmportal', [int]$Port = 8080, [string]$BackupCopyTo = '')
$ErrorActionPreference = 'Stop'

$admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $admin) { throw 'Run this in PowerShell opened with "Run as administrator".' }
foreach ($f in 'admin-system.jar', 'cbm-service.exe', 'cbm-service.xml') {
  if (-not (Test-Path (Join-Path $Root $f))) { throw "Missing $Root\$f" }
}
$svc = Join-Path $Root 'cbm-service.exe'

# 1. free the port
$owners = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique
foreach ($procId in $owners) {
  $p = Get-Process -Id $procId -ErrorAction SilentlyContinue
  if ($p) {
    Write-Host "Port $Port is used by $($p.ProcessName) (PID $procId) - stopping it (your IDE run of the portal)." -ForegroundColor Yellow
    Stop-Process -Id $procId -Force
  }
}

# 2. the config holds passwords: only Administrators and SYSTEM may read it
$xmlPath = Join-Path $Root 'cbm-service.xml'
& "$env:SystemRoot\System32\icacls.exe" $xmlPath /inheritance:r /grant:r '*S-1-5-32-544:(F)' '*S-1-5-18:(F)' | Out-Null
if ($LASTEXITCODE -ne 0) { throw "icacls could not lock $xmlPath (exit $LASTEXITCODE)" }
Write-Host 'Config locked to Administrators + SYSTEM.'

# 3. service
$status = (& $svc status) 2>$null
if ($status -match 'NonExistent') { & $svc install; Write-Host 'Service installed.' } else { & $svc stop | Out-Null; Write-Host 'Service already installed - restarting with the current jar.' }
& $svc start
Write-Host 'Service started. Waiting for the portal to answer...'

# 4. firewall (office network only, not Public Wi-Fi)
if (-not (Get-NetFirewallRule -DisplayName 'CBM Portal' -ErrorAction SilentlyContinue)) {
  New-NetFirewallRule -DisplayName 'CBM Portal' -Direction Inbound -Protocol TCP -LocalPort $Port -Action Allow -Profile Private, Domain | Out-Null
  Write-Host "Firewall: port $Port open for Private/Domain networks."
}

# 5. never sleep / hibernate on AC power (screen may still turn off)
& "$env:SystemRoot\System32\powercfg.exe" /change standby-timeout-ac 0
& "$env:SystemRoot\System32\powercfg.exe" /change hibernate-timeout-ac 0
Write-Host 'Power: PC will not sleep on AC power.'

# 6. nightly backup as SYSTEM (copy the script next to the app so it does not depend on the project folder)
Copy-Item (Join-Path $PSScriptRoot 'backup-db.ps1') (Join-Path $Root 'backup-db.ps1') -Force
$action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$Root\backup-db.ps1`"" + $(if ($BackupCopyTo) { " -CopyTo `"$BackupCopyTo`"" })
$trigger = New-ScheduledTaskTrigger -Daily -At '11:00 PM'
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -ExecutionTimeLimit (New-TimeSpan -Hours 1)
Register-ScheduledTask -TaskName 'CBM Portal DB backup' -Action $action -Trigger $trigger -Settings $settings -User 'SYSTEM' -RunLevel Highest -Force | Out-Null
Write-Host "Backup: every night at 11:00 PM into C:\cbmportal\backups (14 days)."

& (Join-Path $PSScriptRoot 'wait-for-app.ps1') -Port $Port
$ips = Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } | Select-Object -ExpandProperty IPAddress
Write-Host "`nOther PCs in the office can open:  $(($ips | ForEach-Object { "http://${_}:$Port" }) -join '  or  ')" -ForegroundColor Cyan
