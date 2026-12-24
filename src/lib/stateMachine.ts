import { SessionEntity, SessionStatus } from '../types';
import { calculateChargeBreakdown, ChargeBreakdown } from './billing';

export function computeLiveActiveSeconds(
  accumulatedActiveSeconds: number,
  status: SessionStatus,
  runningSinceEpochMs: number | null,
  nowMs: number
): number {
  if (status !== 'RUNNING' || runningSinceEpochMs === null) {
    return Math.max(0, Math.floor(accumulatedActiveSeconds));
  }
  const delta = Math.max(0, Math.floor((nowMs - runningSinceEpochMs) / 1000));
  return Math.max(0, Math.floor(accumulatedActiveSeconds) + delta);
}

export function computeLiveSegmentSeconds(
  currentSegmentSeconds: number,
  status: SessionStatus,
  runningSinceEpochMs: number | null,
  nowMs: number
): number {
  if (status !== 'RUNNING' || runningSinceEpochMs === null) {
    return Math.max(0, Math.floor(currentSegmentSeconds));
  }
  const delta = Math.max(0, Math.floor((nowMs - runningSinceEpochMs) / 1000));
  return Math.max(0, Math.floor(currentSegmentSeconds) + delta);
}

export function getLiveBreakdown(session: SessionEntity, nowMs: number): ChargeBreakdown {
  const liveSegSecs = computeLiveSegmentSeconds(
    session.currentSegmentSeconds,
    session.status,
    session.runningSinceEpochMs,
    nowMs
  );
  return calculateChargeBreakdown({
    activeBillingMode: session.activeBillingMode,
    currentSegmentMatches: session.currentSegmentMatches,
    pricePerGameEtb: session.snapshotPricePerGameEtb,
    currentSegmentSeconds: liveSegSecs,
    intervalMinutes: session.snapshotIntervalMinutes,
    timedPricePerIntervalEtb: session.snapshotTimedPriceEtb,
    roundingPolicy: session.roundingPolicy,
    lockedSegmentChargeEtb: session.lockedSegmentChargeEtb,
    extrasTotalEtb: session.extrasTotalEtb,
    prepaidDepositEtb: session.prepaidDepositEtb,
    manualTotalOverrideEtb: session.manualTotalOverrideEtb,
  });
}

export function toLocalDateKey(epochMs: number): string {
  const d = new Date(epochMs);
  const yyyy = d.getFullYear();
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const dd = String(d.getDate()).padStart(2, '0');
  return `${yyyy}-${mm}-${dd}`;
}

export function generateSessionCode(dateKey: string, existingForDate: number): string {
  const compact = dateKey.replace(/-/g, '');
  const seq = String(existingForDate + 1).padStart(3, '0');
  return `PZ-${compact}-${seq}`;
}

export function normalizeText(value: string): string {
  return value.trim().toLowerCase().replace(/\s+/g, ' ');
}

export function normalizePhone(value: string): string {
  return value.replace(/[^0-9+]/g, '');
}
