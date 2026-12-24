import { ActiveBillingMode, RoundingPolicy } from '../types';

export interface ChargeBreakdown {
  gameChargeEtb: number;
  timedChargeEtb: number;
  lockedSegmentChargeEtb: number;
  extrasTotalEtb: number;
  subtotalEtb: number;
  finalTotalEtb: number;
  refundEtb: number;
}

export function roundCurrency(value: number): number {
  if (!Number.isFinite(value)) return 0;
  return Math.round((value + Number.EPSILON) * 100) / 100;
}

export function calculateGameCharge(matchCount: number, pricePerGameEtb: number): number {
  return roundCurrency(Math.max(0, matchCount) * Math.max(0, pricePerGameEtb));
}

export function calculateTimedCharge(
  elapsedSeconds: number,
  intervalMinutes: number,
  pricePerIntervalEtb: number,
  roundingPolicy: RoundingPolicy
): number {
  const safeSeconds = Math.max(0, elapsedSeconds);
  const safeIntervalSeconds = Math.max(1, intervalMinutes) * 60;
  const safePrice = Math.max(0, pricePerIntervalEtb);
  if (safeSeconds === 0 || safePrice === 0) return 0;

  const intervals = safeSeconds / safeIntervalSeconds;
  switch (roundingPolicy) {
    case 'ROUND_UP':
      return roundCurrency(Math.ceil(intervals) * safePrice);
    case 'ROUND_NEAREST':
      return roundCurrency(Math.round(intervals) * safePrice);
    case 'FLOOR':
      return roundCurrency(Math.floor(intervals) * safePrice);
    case 'EXACT_PRO_RATA':
      return roundCurrency(intervals * safePrice);
  }
}

export function calculatePrepaidSeconds(
  depositEtb: number,
  pricePerIntervalEtb: number,
  intervalMinutes: number
): number {
  if (depositEtb <= 0 || pricePerIntervalEtb <= 0 || intervalMinutes <= 0) return 0;
  const minutes = (depositEtb / pricePerIntervalEtb) * intervalMinutes;
  return Math.max(0, Math.round(minutes * 60));
}

export function calculatePrepaidMinutesPreview(
  depositEtb: number,
  pricePerIntervalEtb: number,
  intervalMinutes: number
): number {
  if (depositEtb <= 0 || pricePerIntervalEtb <= 0 || intervalMinutes <= 0) return 0;
  return roundCurrency((depositEtb / pricePerIntervalEtb) * intervalMinutes);
}

export function calculateRemainingPrepaidSeconds(
  prepaidLimitSeconds: number,
  liveElapsedSeconds: number
): number {
  if (prepaidLimitSeconds <= 0) return 0;
  return Math.max(0, prepaidLimitSeconds - liveElapsedSeconds);
}

export function calculateRefund(prepaidDepositEtb: number, finalTotalEtb: number): number {
  return roundCurrency(Math.max(0, prepaidDepositEtb - finalTotalEtb));
}

export function calculateChargeBreakdown(params: {
  activeBillingMode: ActiveBillingMode;
  currentSegmentMatches: number;
  pricePerGameEtb: number;
  currentSegmentSeconds: number;
  intervalMinutes: number;
  timedPricePerIntervalEtb: number;
  roundingPolicy: RoundingPolicy;
  lockedSegmentChargeEtb: number;
  extrasTotalEtb: number;
  prepaidDepositEtb: number;
  manualTotalOverrideEtb: number | null;
}): ChargeBreakdown {
  const gameChargeEtb =
    params.activeBillingMode === 'GAME'
      ? calculateGameCharge(params.currentSegmentMatches, params.pricePerGameEtb)
      : 0;
  const timedChargeEtb =
    params.activeBillingMode === 'TIME'
      ? calculateTimedCharge(
          params.currentSegmentSeconds,
          params.intervalMinutes,
          params.timedPricePerIntervalEtb,
          params.roundingPolicy
        )
      : 0;
  const lockedSegmentChargeEtb = roundCurrency(Math.max(0, params.lockedSegmentChargeEtb));
  const extrasTotalEtb = roundCurrency(Math.max(0, params.extrasTotalEtb));
  const subtotalEtb = roundCurrency(lockedSegmentChargeEtb + gameChargeEtb + timedChargeEtb + extrasTotalEtb);
  const finalTotalEtb =
    params.manualTotalOverrideEtb !== null && Number.isFinite(params.manualTotalOverrideEtb)
      ? roundCurrency(Math.max(0, params.manualTotalOverrideEtb))
      : subtotalEtb;
  const refundEtb = calculateRefund(params.prepaidDepositEtb, finalTotalEtb);

  return {
    gameChargeEtb,
    timedChargeEtb,
    lockedSegmentChargeEtb,
    extrasTotalEtb,
    subtotalEtb,
    finalTotalEtb,
    refundEtb,
  };
}

export function formatEtb(amount: number, currency = 'ETB'): string {
  const rounded = roundCurrency(amount);
  return `${rounded.toFixed(2)} ${currency}`;
}

export function formatCompactEtb(amount: number): string {
  const rounded = roundCurrency(amount);
  return rounded % 1 === 0 ? String(Math.round(rounded)) : rounded.toFixed(2);
}

export function formatMinutesLabel(minutes: number): string {
  const rounded = roundCurrency(minutes);
  return rounded % 1 === 0 ? String(Math.round(rounded)) : rounded.toFixed(1);
}

export function formatDuration(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const hrs = Math.floor(s / 3600);
  const mins = Math.floor((s % 3600) / 60);
  const secs = s % 60;
  return [hrs, mins, secs].map((n) => String(n).padStart(2, '0')).join(':');
}

export function formatLastAddedLabel(lastAddedAtMs: number, nowMs: number): string {
  const minsAgo = Math.floor(Math.max(0, nowMs - lastAddedAtMs) / 60_000);
  return minsAgo < 1 ? 'Last added just now' : `Last added ${minsAgo} min ago`;
}
