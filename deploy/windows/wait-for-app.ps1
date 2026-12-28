<#
  Waits until the portal is open (up to 10 minutes: after a start it first syncs with the website), then shows the
  addresses to open. Also the way to check at any time that the system is running; needs no Administrator:
    powershell -ExecutionPolicy Bypass -File .\deploy\windows\wait-for-app.ps1
#>
param([int]$Port = 8080, [int]$Seconds = 600)
$deadline = (Get-Date).AddSeconds($Seconds)
$last = ''
while ((Get-Date) -lt $deadline) {
  try {
    $r = Invoke-WebRequest "http://localhost:$Port/login" -UseBasicParsing -TimeoutSec 5
    if ($r.StatusCode -eq 200) {
      # the address other PCs use: the network card that has a router
      $nets = @(Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' })
      Write-Host ''
      Write-Host '=====================================================' -ForegroundColor Green
      Write-Host '   SYSTEM IS NOW ONLINE' -ForegroundColor Green
      Write-Host '=====================================================' -ForegroundColor Green
      Write-Host "   On this PC:            http://localhost:$Port"
      foreach ($n in $nets) {
        foreach ($ip in $n.IPv4Address.IPAddress) { Write-Host "   Other PCs in office:   http://${ip}:$Port" -ForegroundColor Cyan }
      }
      Write-Host '=====================================================' -ForegroundColor Green
      foreach ($n in $nets) {
        if ((Get-NetConnectionProfile -InterfaceIndex $n.InterfaceIndex -ErrorAction SilentlyContinue).NetworkCategory -eq 'Public') {
          Write-Host "Other PCs can NOT open it yet: Windows treats this network as Public. If it is the office network, run as Administrator:" -ForegroundColor Yellow
          Write-Host "  Set-NetConnectionProfile -InterfaceAlias '$($n.InterfaceAlias)' -NetworkCategory Private" -ForegroundColor Yellow
        }
      }
      exit 0
    }
  } catch { }
  $now = 'Starting...'
  try {
    $st = Invoke-RestMethod "http://localhost:$Port/sync/status" -TimeoutSec 5
    if ($st.total) { $now = "Syncing with the website: $($st.percent)%" }
  } catch { }
  if ($now -ne $last) { Write-Host $now; $last = $now }
  Start-Sleep -Seconds 5
}
Write-Host "SYSTEM IS NOT ONLINE: no answer in $Seconds s. Check C:\cbmportal\logs\cbm-service.out.log" -ForegroundColor Red
exit 1
