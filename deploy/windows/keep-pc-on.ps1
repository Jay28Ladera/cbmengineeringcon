<#
  Keeps this PC running: no automatic sleep or hibernate, so the portal stays reachable day and night.
  The PC then only goes off when someone shuts it down (or on a power cut or a Windows Update restart).
  The screen may still turn off. Run in PowerShell:
    Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\keep-pc-on.ps1
  Undo (sleep after 15 minutes):  powercfg /change standby-timeout-ac 15
#>
$ErrorActionPreference = 'Stop'
$powercfg = "$env:SystemRoot\System32\powercfg.exe"
# ac = wall power, dc = battery (a UPS connected by USB counts as one); 0 = never
foreach ($setting in 'standby-timeout-ac', 'standby-timeout-dc', 'hibernate-timeout-ac', 'hibernate-timeout-dc') {
  & $powercfg /change $setting 0
  if ($LASTEXITCODE -ne 0) { throw "powercfg could not set $setting (exit $LASTEXITCODE)" }
}
Write-Host 'Power: the PC will not sleep or hibernate by itself. It stays on until it is shut down.' -ForegroundColor Green
