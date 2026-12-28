# CBM Portal: office server and website

| | Website (web) | Office server (local) |
|---|---|---|
| Runs on | Render | one Windows PC in the office |
| Database | Neon | PostgreSQL on that PC |
| Without internet | not reachable | keeps working; sends its changes later |
| Setting | none (`SYNC_ENABLED` unset) | `SYNC_ENABLED=true` |
| Document numbers | `PO-2026-0001` | `LPO-2026-0001` |

The office server exchanges changes with Neon every 10 seconds. Only **one** PC may sync; other PCs in the office open
`http://<server-ip>:8080`.

## What to know
- **First start:** the local database must be empty. It becomes a copy of the website's records.
- **Same record changed on both sides before a sync:** the office's version wins. The website's version is kept in the
  table `sync_conflict_backup` in Neon.
- **Stock and balances:** when the same item or customer balance changes on both sides before a sync, both changes are
  added up. Without internet each side only sees its own stock, so both can sell the last piece; the quantity then goes
  below zero and needs a count. The average cost follows the office.
- **Same code typed on both sides** (for example an item code): both records stay, but don't sync. *Admin > Settings >
  System* shows how many; change one of the codes. The same goes for an item first stocked
  in the same store on both sides while there is no internet.
- **Neon usage:** syncing every 10 seconds keeps Neon awake all day. `SYNC_INTERVAL_MS=600000` syncs every 10 minutes.
- **Pictures and email** need internet.

## First install (once)
1. Put this version on the website first, and check that it works.
2. In Neon, make a backup (a branch).
3. Install PostgreSQL on the office PC and create an empty database `cbm_portal` (pgAdmin: Databases > Create).
4. Make `C:\cbmportal` with: the built jar as `admin-system.jar`, WinSW as `cbm-service.exe`, and `cbm-service.xml`
   filled in from [cbm-service.xml](cbm-service.xml).
5. In PowerShell **as Administrator**, from the project folder:
   `Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\install-server.ps1`
   The database is backed up every night at 11:59 PM to `C:\cbmportal\backups` (14 days) and copied to `F:\CbmBackups`
   (60 days). `-BackupCopyTo <folder>` changes the second place. If the PC was off at 11:59 PM, the backup runs after
   it is turned on again.
6. The installer also stops the PC from sleeping by itself. To do only that: `.\deploy\windows\keep-pc-on.ps1`.

## Going live: remove the demo records
As Administrator: `.\deploy\windows\clear-demo-data.ps1`. It shows what will go, asks to type DELETE, backs up both
databases to `F:\CbmBackups\before-cleanup`, and clears transactions and logs on the office server **and** the website.
Accounts, employees, items, suppliers, customers and settings stay.

## New version
Always the **website first**, then the office server:
```
mvn clean package -DskipTests
Set-ExecutionPolicy -Scope Process Bypass -Force; .\deploy\windows\update-app.ps1     # as Administrator
```

## Replacing the office PC
Turn the old one off for good, install the new one with an empty database, and start it once with
`SYNC_REPLACE_OFFICE_SERVER=true`. Remove that setting afterwards. Changes the old PC had not sent yet are lost.

## Restore a backup
Stop the service first:
```
pg_restore -h localhost -U postgres -d cbm_portal --clean --if-exists C:\cbmportal\backups\<file>.dump
```
