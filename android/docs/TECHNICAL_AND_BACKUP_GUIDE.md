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
- `integrations/erp`: Disconnected-by-default `ErpSyncManager` with local `erp_sync_queue`, unique `X-Idempotency-Key`, and `LOCAL_AUTHORITATIVE` conflict policy.

## Backup & Restore Workflow
1. Open **Settings -> Backup & Restore (JSON) -> Export JSON**.
2. Save the `.json` file to Google Drive, Downloads, or local storage via Android's document picker.
3. To restore, tap **Import JSON**, select the `.json` file, inspect the **Backup Restore Preview** (verifying SHA-256 checksum validity and record counts), and choose **Safe Merge** (skips existing session codes) or **Replace All**.
