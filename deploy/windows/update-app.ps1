<#
  Put a new version of the CBM Portal on the server.  Run as Administrator.
    1. Build:   mvn clean package -DskipTests        (in the project folder)
    2. Run:     Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\update-app.ps1
  Backs up the database and the current jar first, so a bad update can be rolled back:
    copy C:\cbmportal\releases\admin-system_<time>.jar C:\cbmportal\admin-system.jar, then restart the service.
#>
param(
  [string]$Jar = (Join-Path $PSScriptRoot '..\..\target\admin-system-0.0.1-SNAPSHOT.jar'),
  [string]$Root = 'C:\cbmportal'
)
$ErrorActionPreference = 'Stop'
$svc = Join-Path $Root 'cbm-service.exe'
if (-not (Test-Path $Jar)) { throw "No jar at $Jar - build first: mvn clean package -DskipTests" }

Write-Host '1/4 Backing up the database...'
& (Join-Path $PSScriptRoot 'backup-db.ps1') -Root $Root

Write-Host '2/4 Stopping the service...'
& $svc stop | Out-Null
# The portal can take several seconds to shut down. Starting it before it has fully stopped
# does nothing ("has already started") and leaves the portal off, so wait until it has.
$deadline = (Get-Date).AddSeconds(120)
while ((Get-Service CbmPortal).Status -ne 'Stopped') {
  if ((Get-Date) -gt $deadline) { throw 'The service did not stop within 2 minutes. Nothing was replaced; check Task Manager for java.exe.' }
  Start-Sleep -Seconds 1
}
Start-Sleep -Seconds 2

Write-Host '3/4 Replacing the app (old one kept in releases\)...'
$rel = Join-Path $Root 'releases'
New-Item -ItemType Directory -Force $rel | Out-Null
$current = Join-Path $Root 'admin-system.jar'
if (Test-Path $current) { Copy-Item $current (Join-Path $rel ("admin-system_{0}.jar" -f (Get-Date -Format 'yyyy-MM-dd_HHmm'))) }
Copy-Item $Jar $current -Force
Get-ChildItem $rel -Filter '*.jar' | Sort-Object LastWriteTime -Descending | Select-Object -Skip 5 | Remove-Item

Write-Host '4/4 Starting the service...'
& $svc start | Out-Null
Start-Sleep -Seconds 5
if ((Get-Service CbmPortal).Status -ne 'Running') { & $svc start | Out-Null }
& (Join-Path $PSScriptRoot 'wait-for-app.ps1')
