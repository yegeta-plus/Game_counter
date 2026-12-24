export type ActivityType = 'FC' | 'GTA' | 'CAR' | 'VR' | 'OTHER';
export type BillingMode = 'GAME' | 'TIME' | 'BOTH';
export type ActiveBillingMode = 'GAME' | 'TIME';
export type PlayerMode = 'SINGLE_PLAYER' | 'MULTIPLAYER';
export type LoserPaysTarget = 'NONE' | 'PLAYER_A' | 'PLAYER_B' | 'SPLIT';
export type SessionStatus =
  | 'RUNNING'
  | 'PAUSED'
  | 'ALARM_DUE'
  | 'PAID'
  | 'PARTIALLY_PAID'
  | 'UNPAID';
export type RoundingPolicy = 'ROUND_UP' | 'ROUND_NEAREST' | 'FLOOR' | 'EXACT_PRO_RATA';
export type ExtraCategory = 'SNACK' | 'DRINK' | 'EXTRA_FEE' | 'OTHER';

export interface StationEntity {
  id: string;
  name: string;
  sortOrder: number;
  isEnabled: boolean;
}

export interface ActivityEntity {
  id: string;
  stationId: string;
  name: string;
  type: ActivityType;
  billingMode: BillingMode;
  pricePerGameEtb: number;
  timedPricePerIntervalEtb: number;
  sortOrder: number;
  isEnabled: boolean;
}

export interface SessionExtraEntity {
  id: string;
  sessionId: string;
  name: string;
  category: ExtraCategory;
  quantity: number;
  unitPriceEtb: number;
  totalEtb: number;
  createdAtMs: number;
}

export interface SessionEntity {
  id: string;
  sessionCode: string;
  dateKey: string;
  stationId: string;
  stationNameSnapshot: string;
  stationsUsedCsv: string;
  activityId: string;
  activityNameSnapshot: string;
  activityType: ActivityType;
  allowedBillingMode: BillingMode;
  activeBillingMode: ActiveBillingMode;
  playerMode: PlayerMode;
  loserPaysTarget: LoserPaysTarget;
  status: SessionStatus;
  matchCount: number;
  currentSegmentMatches: number;
  accumulatedActiveSeconds: number;
  currentSegmentSeconds: number;
  runningSinceEpochMs: number | null;
  snapshotPricePerGameEtb: number;
  snapshotTimedPriceEtb: number;
  snapshotIntervalMinutes: number;
  roundingPolicy: RoundingPolicy;
  lockedSegmentChargeEtb: number;
  extrasTotalEtb: number;
  prepaidDepositEtb: number;
  prepaidLimitSeconds: number;
  alarmTriggeredForLimitSeconds: number;
  manualTotalOverrideEtb: number | null;
  finalTotalEtb: number;
  paidAmountEtb: number;
  outstandingBalanceEtb: number;
  primaryWalletId: string | null;
  customerId: string | null;
  customerNameSnapshot: string;
  customerPhoneSnapshot: string;
  notes: string;
  startedAtMs: number;
  finishedAtMs: number | null;
  backdatedReferenceMs: number | null;
  lastAddedAtMs: number | null;
  updatedAtMs: number;
  smsVerified?: boolean;
  smsVerificationProvider?: string;
  smsVerificationRef?: string;
  smsVerificationAmountEtb?: number;
  smsVerificationSender?: string;
  smsVerifiedAtMs?: number | null;
  smsVerifiedBy?: string;
  smsOverrideReason?: string;
}

export interface CustomerEntity {
  id: string;
  name: string;
  normalizedName: string;
  phone: string;
  normalizedPhone: string;
  createdAtMs: number;
  updatedAtMs: number;
}

export interface WalletEntity {
  id: string;
  name: string;
  isDigital: boolean;
  isErpConnected: boolean;
  isEnabled: boolean;
  sortOrder: number;
}

export interface PaymentEntity {
  id: string;
  sessionId: string;
  customerId: string | null;
  walletId: string;
  walletNameSnapshot: string;
  isDigital: boolean;
  amountEtb: number;
  idempotencyKey: string;
  paidAtMs: number;
  note: string;
}

export interface AuditLogEntity {
  id: string;
  sessionId: string;
  sessionCode: string;
  action: string;
  previousValue: string;
  newValue: string;
  reason: string;
  timestampMs: number;
}

export interface SettingsEntity {
  businessName: string;
  currency: string;
  timedIntervalMinutes: number;
  roundingPolicy: RoundingPolicy;
  autoStartTimerOnFirstAdd: boolean;
  floatingBubbleEnabled: boolean;
  quickExtraAmountsCsv: string;
  quickDepositAmountsCsv: string;
  erpEnabled: boolean;
  erpBaseUrl: string;
  erpApiKey: string;
}

export interface BubblePreferences {
  x: number;
  y: number;
  isExpanded: boolean;
}

export interface AppDatabaseState {
  schemaVersion: number;
  stations: StationEntity[];
  activities: ActivityEntity[];
  sessions: SessionEntity[];
  extras: SessionExtraEntity[];
  customers: CustomerEntity[];
  wallets: WalletEntity[];
  payments: PaymentEntity[];
  auditLogs: AuditLogEntity[];
  settings: SettingsEntity;
  bubble: BubblePreferences;
}

export type MainTab = 'home' | 'verify' | 'reports' | 'history' | 'settings' | 'customers';

export interface ReviewQueueItem {
  id: string;
  createdAtMs: number;
  provider: string;
  providerKey: 'telebirr' | 'ebirr' | 'cbe' | 'bank';
  expectedAmountEtb: number;
  lookupQuery: string;
  reason: string;
  rawSms?: string;
  reference?: string;
  sessionId?: string | null;
  sessionCode?: string | null;
  requestedBy: string;
  status: 'pending' | 'approved' | 'rejected';
  resolvedBy?: string;
  resolvedAtMs?: number;
  resolutionNote?: string;
}

export interface CustomerSummaryRow {
  customer: CustomerEntity;
  totalSessionsCount: number;
  unpaidSessionCount: number;
  outstandingBalanceEtb: number;
  totalPaidEtb: number;
}

export interface BackupEnvelope {
  schemaVersion: number;
  exportDateIso: string;
  checksumSha256: string;
  payload: Omit<AppDatabaseState, 'schemaVersion' | 'bubble'>;
}

export interface BackupPreview {
  envelope: BackupEnvelope;
  isChecksumValid: boolean;
  isSchemaCompatible: boolean;
  duplicateSessionCodesCount: number;
}

export const ACTIVE_STATUSES: SessionStatus[] = ['RUNNING', 'PAUSED', 'ALARM_DUE'];

export function isSessionActive(status: SessionStatus): boolean {
  return ACTIVE_STATUSES.includes(status);
}

export const STATUS_LABELS: Record<SessionStatus, string> = {
  RUNNING: 'Running',
  PAUSED: 'Paused',
  ALARM_DUE: 'Alarm due',
  PAID: 'Paid',
  PARTIALLY_PAID: 'Partial',
  UNPAID: 'Unpaid',
};

export const BILLING_MODE_LABELS: Record<BillingMode, string> = {
  GAME: 'Per game',
  TIME: 'Timer',
  BOTH: 'Game / Timer',
};

export const ROUNDING_LABELS: Record<RoundingPolicy, string> = {
  ROUND_UP: 'Round up (interval)',
  ROUND_NEAREST: 'Round nearest',
  FLOOR: 'Floor (completed)',
  EXACT_PRO_RATA: 'Exact pro-rata',
};

export const LOSER_PAYS_LABELS: Record<LoserPaysTarget, string> = {
  NONE: 'Standard split',
  PLAYER_A: 'Player A pays',
  PLAYER_B: 'Player B pays',
  SPLIT: 'Split 50/50',
};

export const EXTRA_CATEGORY_LABELS: Record<ExtraCategory, string> = {
  SNACK: 'Snack',
  DRINK: 'Drink',
  EXTRA_FEE: 'Extra fee',
  OTHER: 'Other',
};

export const ACTIVITY_TYPE_LABELS: Record<ActivityType, string> = {
  FC: 'FC',
  GTA: 'GTA',
  CAR: 'Car Sim',
  VR: 'VR',
  OTHER: 'Other',
};
