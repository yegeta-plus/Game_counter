# PlusZone Game Counter — Technical Architecture & Backup Guide

## Architecture Layers
- `core/domain`: Pure Kotlin enums (`SessionStatus`, `RoundingPolicy`, `BillingMode`, `LoserPaysTarget`, `ErpSyncStatus`).
- `core/billing`: `BillingEngine` implementing `BigDecimal` currency rounding, all 4 interval rounding policies, prepaid seconds conversion, refund math, and `BOTH` billing-mode segment calculation.
- `core/session`: `SessionStateMachine` and `SessionCodeGenerator` (`SYYYYMMDD-NNN`).
- `data/database`: Room Database v2 (`AppDatabase`) with explicit `MIGRATION_1_2`, foreign keys, unique indexes (`sessionCode`, `idempotencyKey`), and historical price snapshots.
- `data/repository`: `GameCounterRepository` executing all financial mutations inside `database.withTransaction` and synchronizing `SessionAlarmScheduler`.
- `services/overlay`: `FloatingBubbleService` (`WindowManager` `TYPE_APPLICATION_OVERLAY` + `ComposeView` + DataStore bubble position + auto-hide when `MainActivity` is resumed).
- `services/alarm`: `SessionAlarmScheduler`, `AlarmReceiver`, `AlarmForegroundService`, `FullScreenAlarmActivity`, `BootReceiver`.
- `backup`: `BackupManager` exporting full JSON with `schemaVersion`, `exportDateIso`, and SHA-256 `checksumSha256`, plus pre-import validation and duplicate-safe restore preview.
- `integrations/erp`: Disconnected-by-default `ErpSyncManager` with local `erp_sync_queue`, idempotent daily summaries, and an automatic WorkManager send at 10:30 PM `Africa/Addis_Ababa`. Failed sends retry when connectivity returns.

## Plus Game Zones Daily Summary
1. Deploy the Firebase function described in the Plus Game Zones repository's `functions/README.md`.
2. In **Settings -> Plus Game Zone Daily Summary**, enter the deployed Cloud Functions base URL and the configured API token, then connect.
3. Game Counter keeps a local daily summary queue and sends the aggregate after 10:30 PM Ethiopia time. If the device is offline, WorkManager retries when it reconnects.
4. The summary contains completed sessions, gross sales, prepaid deposits, received payments by wallet, outstanding balance, refunds, matches, and active play time. It does not send customer names or individual session records.

## Backup & Restore Workflow
1. Open **Settings -> Backup & Restore (JSON) -> Export JSON**.
2. Save the `.json` file to Google Drive, Downloads, or local storage via Android's document picker.
3. To restore, tap **Import JSON**, select the `.json` file, inspect the **Backup Restore Preview** (verifying SHA-256 checksum validity and record counts), and choose **Safe Merge** (skips existing session codes) or **Replace All**.
