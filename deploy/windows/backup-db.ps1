<#
  Nightly database backup for the CBM Portal server.
  Reads the database settings from C:\cbmportal\cbm-service.xml (no passwords in this script),
  writes C:\cbmportal\backups\cbm_portal_YYYY-MM-DD_HHmm.dump and keeps the last $KeepDays days.
  With -CopyTo (another physical disk, e.g. D:\CbmBackups) each dump is also copied there and
  kept for $CopyKeepDays days, so a failed C: drive does not take the backups with it.
  Restore with:  pg_restore -h localhost -U <user> -d <database> --clean --if-exists <file>.dump
#>
param(
  [string]$Root = 'C:\cbmportal',
  [int]$KeepDays = 14,
  [string]$CopyTo = '',
  [int]$CopyKeepDays = 60,
  [string]$PgBin = ''
)
$ErrorActionPreference = 'Stop'
if (-not $PgBin) {
  $PgBin = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin' -Directory | Sort-Object { [int]($_.Parent.Name -replace '\D') } -Descending | Select-Object -First 1 -ExpandProperty FullName
}
$backupDir = Join-Path $Root 'backups'
New-Item -ItemType Directory -Force $backupDir | Out-Null
$log = Join-Path $backupDir 'backup.log'
function Write-Log($m) { "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $m" | Add-Content $log }

try {
  [xml]$cfg = Get-Content (Join-Path $Root 'cbm-service.xml') -Raw
  $cfgEnv = @{}
  foreach ($e in $cfg.service.env) { $cfgEnv[$e.name] = $e.value }

  # jdbc:postgresql://host:port/database?options
  if ($cfgEnv['DB_URL'] -notmatch '^jdbc:postgresql://([^:/]+)(?::(\d+))?/([^?]+)') { throw 'DB_URL is not a PostgreSQL JDBC URL' }
  $dbHost = $Matches[1]; $port = if ($Matches[2]) { $Matches[2] } else { '5432' }; $db = $Matches[3]

  $file = Join-Path $backupDir ("{0}_{1}.dump" -f $db, (Get-Date -Format 'yyyy-MM-dd_HHmm'))
  $env:PGPASSWORD = $cfgEnv['DB_PASSWORD']
  & (Join-Path $PgBin 'pg_dump.exe') -h $dbHost -p $port -U $cfgEnv['DB_USERNAME'] -d $db -F c -Z 6 -f $file
  if ($LASTEXITCODE -ne 0) { throw "pg_dump exited with $LASTEXITCODE" }
  Remove-Item Env:PGPASSWORD

  $mb = [math]::Round((Get-Item $file).Length / 1MB, 1)
  Write-Log "OK  $file ($mb MB)"

  Get-ChildItem $backupDir -Filter '*.dump' | Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-$KeepDays) } |
    ForEach-Object { Remove-Item $_.FullName; Write-Log "removed old $($_.Name)" }

  # second copy on another disk (a failure here is logged but does not undo the main backup)
  if ($CopyTo) {
    try {
      New-Item -ItemType Directory -Force $CopyTo | Out-Null
      Copy-Item $file $CopyTo -Force
      Write-Log "COPY  $(Join-Path $CopyTo (Split-Path $file -Leaf))"
      Get-ChildItem $CopyTo -Filter '*.dump' | Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-$CopyKeepDays) } |
        ForEach-Object { Remove-Item $_.FullName; Write-Log "removed old copy $($_.Name)" }
    } catch {
      Write-Log "COPY FAILED  $CopyTo : $($_.Exception.Message)"
    }
  }
} catch {
  Write-Log "FAILED  $($_.Exception.Message)"
  throw
}
