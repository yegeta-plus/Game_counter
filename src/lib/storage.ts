import { AppDatabaseState, BackupEnvelope, BackupPreview } from '../types';
import { CURRENT_SCHEMA_VERSION, createInitialDatabaseState, defaultActivities, defaultSettings, defaultStations, defaultWallets } from './defaults';

const STORAGE_KEY = 'pluszone_game_counter_db_v4';

export function loadDatabaseState(): AppDatabaseState {
  if (typeof window === 'undefined') return createInitialDatabaseState();
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return createInitialDatabaseState();
    const parsed = JSON.parse(raw) as Partial<AppDatabaseState>;
    const stations = Array.isArray(parsed.stations) && parsed.stations.length > 0 ? parsed.stations : defaultStations();
    const rawActivities =
      Array.isArray(parsed.activities) && parsed.activities.length > 0 ? parsed.activities : defaultActivities();
    const wallets = Array.isArray(parsed.wallets) && parsed.wallets.length > 0 ? parsed.wallets : defaultWallets();

    // Non-destructive v3 -> v4 normalization: FC27 is always per-game (GAME-only)
    const activities = rawActivities.map((act) =>
      act.id.endsWith('_fc27') ? { ...act, billingMode: 'GAME' as const, timedPricePerIntervalEtb: 0 } : act
    );
    const sessions = Array.isArray(parsed.sessions)
      ? parsed.sessions.map((s) =>
          s.activityId.endsWith('_fc27') && s.activeBillingMode === 'GAME'
            ? { ...s, allowedBillingMode: 'GAME' as const, snapshotTimedPriceEtb: 0, lastAddedAtMs: s.lastAddedAtMs ?? s.startedAtMs }
            : { ...s, lastAddedAtMs: s.lastAddedAtMs ?? s.startedAtMs }
        )
      : [];

    return {
      schemaVersion: CURRENT_SCHEMA_VERSION,
      stations,
      activities,
      sessions,
      extras: Array.isArray(parsed.extras) ? parsed.extras : [],
      customers: Array.isArray(parsed.customers) ? parsed.customers : [],
      wallets,
      payments: Array.isArray(parsed.payments) ? parsed.payments : [],
      auditLogs: Array.isArray(parsed.auditLogs) ? parsed.auditLogs : [],
      settings: { ...defaultSettings(), ...(parsed.settings ?? {}) },
      bubble: {
        x: typeof parsed.bubble?.x === 'number' ? parsed.bubble.x : 24,
        y: typeof parsed.bubble?.y === 'number' ? parsed.bubble.y : 24,
        isExpanded: Boolean(parsed.bubble?.isExpanded),
      },
    };
  } catch {
    return createInitialDatabaseState();
  }
}

export function saveDatabaseState(state: AppDatabaseState): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Ignore storage quota errors gracefully
  }
}

export async function computeSha256(text: string): Promise<string> {
  if (typeof window !== 'undefined' && window.crypto?.subtle) {
    const data = new TextEncoder().encode(text);
    const hashBuffer = await window.crypto.subtle.digest('SHA-256', data);
    return Array.from(new Uint8Array(hashBuffer))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
  }
  let hash = 2166136261;
  for (let i = 0; i < text.length; i++) {
    hash ^= text.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  return (hash >>> 0).toString(16).padStart(8, '0');
}

export async function buildBackupJson(state: AppDatabaseState): Promise<string> {
  const payload = {
    stations: state.stations,
    activities: state.activities,
    sessions: state.sessions,
    extras: state.extras,
    customers: state.customers,
    wallets: state.wallets,
    payments: state.payments,
    auditLogs: state.auditLogs,
    settings: state.settings,
  };
  const payloadJson = JSON.stringify(payload);
  const checksumSha256 = await computeSha256(payloadJson);
  const envelope: BackupEnvelope = {
    schemaVersion: CURRENT_SCHEMA_VERSION,
    exportDateIso: new Date().toISOString(),
    checksumSha256,
    payload,
  };
  return JSON.stringify(envelope, null, 2);
}

export async function previewBackupJson(
  rawJson: string,
  existingSessionCodes: Set<string>
): Promise<BackupPreview> {
  const parsed = JSON.parse(rawJson) as BackupEnvelope;
  if (!parsed || typeof parsed !== 'object' || !parsed.payload) {
    throw new Error('Invalid backup format.');
  }
  const payloadJson = JSON.stringify(parsed.payload);
  const expectedChecksum = await computeSha256(payloadJson);
  const duplicateSessionCodesCount = (parsed.payload.sessions ?? []).filter((s) =>
    existingSessionCodes.has(s.sessionCode)
  ).length;
  return {
    envelope: parsed,
    isChecksumValid: parsed.checksumSha256 === expectedChecksum,
    isSchemaCompatible: parsed.schemaVersion >= 1 && parsed.schemaVersion <= CURRENT_SCHEMA_VERSION,
    duplicateSessionCodesCount,
  };
}

export function triggerFileDownload(filename: string, content: string, mimeType: string): void {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}
