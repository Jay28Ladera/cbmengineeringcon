<#
  Schedules the nightly database backup (11:59 PM) and nothing else; the portal keeps running.
  install-server.ps1 calls this. To run it alone, as Administrator:
    Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\schedule-backup.ps1
  Test it right away:  Start-ScheduledTask 'CBM Portal DB backup'
#>
param([string]$Root = 'C:\cbmportal', [string]$BackupCopyTo = 'F:\CbmBackups')
$ErrorActionPreference = 'Stop'

# runs as SYSTEM; copy the script next to the app so it does not depend on the project folder
Copy-Item (Join-Path $PSScriptRoot 'backup-db.ps1') (Join-Path $Root 'backup-db.ps1') -Force
$arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$Root\backup-db.ps1`" -Root `"$Root`""
if ($BackupCopyTo) { $arguments += " -CopyTo `"$BackupCopyTo`"" }
$action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument $arguments
$trigger = New-ScheduledTaskTrigger -Daily -At '11:59 PM'
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -WakeToRun -ExecutionTimeLimit (New-TimeSpan -Hours 1)
Register-ScheduledTask -TaskName 'CBM Portal DB backup' -Action $action -Trigger $trigger -Settings $settings -User 'SYSTEM' -RunLevel Highest -Force | Out-Null
Write-Host "Backup: every night at 11:59 PM into $Root\backups (14 days)$(if ($BackupCopyTo) { ", copied to $BackupCopyTo (60 days)" })."
