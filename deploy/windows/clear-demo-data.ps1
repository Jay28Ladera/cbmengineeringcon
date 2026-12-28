<#
  Go-live: removes the demo transactions and logs from BOTH the office database and the website's. Run as Administrator:
    Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\clear-demo-data.ps1

  Removed: sales, purchasing, quotations, inquiries, job orders, billing, accounting entries, payroll, attendance, loans,
           leave requests, stock movements, chat, notices, activity log. Stock and customer balances become zero.
  Kept:    user accounts and access, employees, materials, items, tools, suppliers, customers, stores, chart of accounts,
           banks, settings, website content, and every table of other systems in the website's database.

  Both sides must be cleared while the portal is stopped: the sync would copy the records back from the other side.
  A backup of both goes to F:\CbmBackups\before-cleanup first (never removed automatically).
  -NoService: don't stop/start the service (for trying it on copies).
#>
param([string]$Root = 'C:\cbmportal', [string]$BackupTo = 'F:\CbmBackups\before-cleanup', [switch]$NoService)
$ErrorActionPreference = 'Stop'
if (-not $NoService) {
  $admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
  if (-not $admin) { throw 'Run this in PowerShell opened with "Run as administrator".' }
}
$bin = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin' -Directory | Sort-Object { [int]($_.Parent.Name -replace '\D') } -Descending | Select-Object -First 1 -ExpandProperty FullName
$sql = Join-Path $PSScriptRoot 'clear-demo-data.sql'

$cfg = New-Object Xml.XmlDocument
$cfg.Load((Join-Path $Root 'cbm-service.xml'))
$e = @{}; foreach ($n in $cfg.service.env) { $e[$n.name] = $n.value }

function Get-Db($name, $url, $user, $password) {
  if ($url -notmatch '^jdbc:postgresql://([^:/?]+)(?::(\d+))?/([^?]+)') { throw "$name : the database address is not a PostgreSQL JDBC URL" }
  $m = $Matches
  # Neon: the direct address, not the pooled one (pg_dump needs it)
  $db = @{ Name = $name; Host = ($m[1] -replace '-pooler\.', '.'); Port = $(if ($m[2]) { $m[2] } else { '5432' }); Db = $m[3]; User = $user; Password = $password; Ssl = 'prefer' }
  if ($url -match '[?&]sslmode=([a-z-]+)') { $db.Ssl = $Matches[1] }
  $db
}
function Use-Db($db) {
  $env:PGHOST = $db.Host; $env:PGPORT = $db.Port; $env:PGDATABASE = $db.Db; $env:PGUSER = $db.User
  $env:PGPASSWORD = $db.Password; $env:PGSSLMODE = $db.Ssl; $env:PGCONNECT_TIMEOUT = '30'; $env:PGCLIENTENCODING = 'UTF8'
}
function Invoke-Clear($db, $finish) {
  Use-Db $db
  & "$bin\psql.exe" -w -X -q -At -v "finish=$finish" -f $sql | ForEach-Object { Write-Host "  $($db.Name): $_" }
  if ($LASTEXITCODE -ne 0) { throw "$($db.Name): clearing failed (see the message above). This database was not changed." }
}

$office = Get-Db 'OFFICE' $e['DB_URL'] $e['DB_USERNAME'] $e['DB_PASSWORD']
$website = Get-Db 'WEBSITE' $e['CLOUD_DB_URL'] $e['CLOUD_DB_USERNAME'] $e['CLOUD_DB_PASSWORD']
$count = @"
select 'sales ' || (select count(*) from pos_sale) || ', inquiries ' || (select count(*) from inquiries) || ', quotations ' || (select count(*) from quotations)
 || ', job orders ' || (select count(*) from job_orders) || ', POs ' || (select count(*) from pur_purchase_order) || ', journals ' || (select count(*) from acc_journal)
 || ', payrolls ' || (select count(*) from hr_payroll_period) || ', attendance ' || (select count(*) from hr_attendance_log) || ', activity log ' || (select count(*) from sys_audit)
"@
$stopped = $false
try {
  Write-Host "`nThese will be DELETED (accounts, employees, items, suppliers, customers and settings stay):" -ForegroundColor Yellow
  foreach ($db in $office, $website) {
    Use-Db $db
    $line = & "$bin\psql.exe" -w -X -At -c $count
    if ($LASTEXITCODE -ne 0) { throw "$($db.Name): can't read the database. Nothing was changed." }
    Write-Host "  $($db.Name): $line"
  }
  Write-Host "`nNobody should be using the portal or the website now." -ForegroundColor Yellow
  if ((Read-Host 'Type DELETE to continue') -cne 'DELETE') { Write-Host 'Cancelled. Nothing was changed.'; return }

  if (-not $NoService) {
    Write-Host "`n1/4 Stopping the portal..."
    $stopped = $true
    Stop-Service CbmPortal
    (Get-Service CbmPortal).WaitForStatus('Stopped', '00:02:00')
  }

  Write-Host '2/4 Backing up both databases...'
  New-Item -ItemType Directory -Force $BackupTo | Out-Null
  $stamp = Get-Date -Format 'yyyy-MM-dd_HHmmss'
  foreach ($db in $office, $website) {
    Use-Db $db
    $target = Join-Path $BackupTo "$($db.Name.ToLower())_$stamp"
    if ($db -eq $office) {
      $target += '.dump'
      & "$bin\pg_dump.exe" -w -n public -F c -Z 6 -f $target
      if ($LASTEXITCODE -ne 0) { throw "$($db.Name): the backup failed. Nothing was deleted." }
    } else {
      # Neon can be newer than this PC's PostgreSQL, and pg_dump refuses that. So: one CSV per table the cleanup touches.
      $names = [regex]::Matches(([IO.File]::ReadAllText($sql) -replace '(?s)^.*?wipe text\[\]' -replace '(?s)found text;.*$'), "'([a-z_]+)'") | ForEach-Object { $_.Groups[1].Value }
      $list = "select table_name from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE' and table_name in ('$($names -join "','")')"
      $there = @(& "$bin\psql.exe" -w -X -At -c $list)
      if ($LASTEXITCODE -ne 0 -or $there.Count -eq 0) { throw "$($db.Name): the backup failed. Nothing was deleted." }
      New-Item -ItemType Directory -Force $target | Out-Null
      $dir = $target -replace '\\', '/'
      $copy = @('\set ON_ERROR_STOP on', 'BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;') + ($there | ForEach-Object { "\copy public.$_ to '$dir/$_.csv' with (format csv, header)" }) + 'COMMIT;'
      $script = Join-Path $target 'backup.sql'
      [IO.File]::WriteAllLines($script, $copy)
      & "$bin\psql.exe" -w -X -q -f $script
      if ($LASTEXITCODE -ne 0 -or @(Get-ChildItem $target -Filter *.csv).Count -ne $there.Count) { throw "$($db.Name): the backup failed. Nothing was deleted." }
      Remove-Item $script
    }
    Write-Host "  $target ($([math]::Round((Get-ChildItem $target -Recurse | Measure-Object Length -Sum).Sum / 1MB, 1)) MB)"
  }

  Write-Host '3/4 Trying it on both without saving...'
  Invoke-Clear $office 'ROLLBACK'
  Invoke-Clear $website 'ROLLBACK'
  Write-Host '4/4 Deleting...'
  $half = $true
  Invoke-Clear $website 'COMMIT'
  Invoke-Clear $office 'COMMIT'
  $half = $false
  Write-Host "`nDONE. Both databases are clean." -ForegroundColor Green
} catch {
  Write-Host "`n$($_.Exception.Message)" -ForegroundColor Red
  if ($half) {
    $stopped = $false
    Write-Host 'The portal stays OFF: started now, the sync could bring the demo records back. Run this script again.' -ForegroundColor Red
  }
  throw
} finally {
  'PGHOST', 'PGPORT', 'PGDATABASE', 'PGUSER', 'PGPASSWORD', 'PGSSLMODE', 'PGCONNECT_TIMEOUT', 'PGCLIENTENCODING' | ForEach-Object { Remove-Item "Env:$_" -ErrorAction SilentlyContinue }
  if ($stopped) { Write-Host 'Starting the portal...'; Start-Service CbmPortal }
}
if (-not $NoService) { & (Join-Path $PSScriptRoot 'wait-for-app.ps1') }
