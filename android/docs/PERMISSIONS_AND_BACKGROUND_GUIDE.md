# Permissions, Floating Overlay & Background Alarm Guide

## Required Permissions (Configure in App -> Settings -> Permissions)
1. **Display over other apps (`SYSTEM_ALERT_WINDOW`)**: Required so the draggable floating bubble and Quick Control Panel remain visible over TikTok and other apps.
2. **Notifications (`POST_NOTIFICATIONS`)**: Required on Android 13+ for foreground services, urgent alarm banners, and the **Stop Alarm** notification action.
3. **Exact Alarms (`SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`)**: Required on Android 12+ for `AlarmManager.setAlarmClock` to wake the phone at the exact second prepaid time expires.
4. **Battery Optimization Exemption**: Strongly recommended so Android Doze does not delay alarm receivers or freeze the floating bubble service.

## Device & OEM Platform Limitations
Android OEMs (Xiaomi MIUI, Huawei EMUI, Oppo ColorOS, Vivo FuntouchOS, Samsung OneUI) enforce proprietary background killers beyond standard AOSP APIs.
- **No app can mathematically guarantee 100% unkilled background execution on every OEM ROM** if the user manually force-stops the app or leaves OEM battery savers on.
- **Legitimate mitigations implemented**:
  - `AlarmManager.setAlarmClock` (highest system wake priority) with `setExactAndAllowWhileIdle` / `setAndAllowWhileIdle` fallback.
  - `BootReceiver` (`BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`) to restore active sessions and reschedule pending alarms after reboot.
  - `AlarmForegroundService` (`foregroundServiceType="mediaPlayback"`) + partial `WakeLock` + looping `USAGE_ALARM` audio + `FullScreenIntent` lock-screen activity.
  - Room Database stores every timestamp (`runningSinceEpochMs`, `prepaidLimitSeconds`), so even if the OS kills the process, elapsed time and expired alarms recover accurately on restart.
