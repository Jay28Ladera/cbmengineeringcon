# Waits until the portal answers on http://localhost:<port>/login (up to 4 minutes).
param([int]$Port = 8080, [int]$Seconds = 240)
$deadline = (Get-Date).AddSeconds($Seconds)
while ((Get-Date) -lt $deadline) {
  try {
    $r = Invoke-WebRequest "http://localhost:$Port/login" -UseBasicParsing -TimeoutSec 5
    if ($r.StatusCode -eq 200) { Write-Host "Portal is up: http://localhost:$Port" -ForegroundColor Green; exit 0 }
  } catch { }
  Start-Sleep -Seconds 5
}
Write-Host "Portal did not answer in $Seconds s. Check C:\cbmportal\logs\cbm-service.out.log" -ForegroundColor Red
exit 1
