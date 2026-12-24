import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ActiveBillingMode,
  ActivityEntity,
  AppDatabaseState,
  BackupPreview,
  CustomerEntity,
  CustomerSummaryRow,
  ExtraCategory,
  LoserPaysTarget,
  PlayerMode,
  ReviewQueueItem,
  SessionEntity,
  SessionExtraEntity,
  SessionStatus,
  SettingsEntity,
  StationEntity,
  WalletEntity,
  isSessionActive,
} from '../types';
import { calculatePrepaidSeconds, roundCurrency } from '../lib/billing';
import { createInitialDatabaseState, CURRENT_SCHEMA_VERSION } from '../lib/defaults';
import {
  computeLiveActiveSeconds,
  computeLiveSegmentSeconds,
  generateSessionCode,
  getLiveBreakdown,
  normalizePhone,
  normalizeText,
  toLocalDateKey,
} from '../lib/stateMachine';
import { loadDatabaseState, saveDatabaseState } from '../lib/storage';
import { startAlarmLoop, stopAlarmLoop } from '../lib/alarmAudio';
import { onAuthStateChanged, User } from 'firebase/auth';
import { auth, testConnection } from '../lib/firebase';
import {
  ConfirmedTransaction,
  fetchConfirmedTransactions,
  resolveDigitalProvider,
  signInStaffWithGoogle,
  signOutStaff,
  submitPendingIncome,
  syncStationSession,
} from '../lib/firestoreSync';
import {
  buildPaymentUniqueKey,
  ClaimRecord,
  DEFAULT_SMS_SETTINGS,
  ParsedSmsPayment,
  SmsVerificationSettings,
} from '../lib/smsParser';

const LOCAL_SMS_KEY = 'pluszone_local_sms_v1';
const SMS_SETTINGS_KEY = 'pluszone_sms_settings_v1';
const SMS_REVIEW_KEY = 'pluszone_sms_review_v1';

function loadLocalSmsList(): ParsedSmsPayment[] {
  try {
    const raw = window.localStorage.getItem(LOCAL_SMS_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as ParsedSmsPayment[]) : [];
  } catch {
    return [];
  }
}

function saveLocalSmsList(list: ParsedSmsPayment[]): void {
  try {
    window.localStorage.setItem(LOCAL_SMS_KEY, JSON.stringify(list.slice(0, 200)));
  } catch {
    // Ignore storage quota errors cleanly
  }
}

function loadSmsSettings(): SmsVerificationSettings {
  try {
    const raw = window.localStorage.getItem(SMS_SETTINGS_KEY);
    if (!raw) return DEFAULT_SMS_SETTINGS;
    return { ...DEFAULT_SMS_SETTINGS, ...JSON.parse(raw) };
  } catch {
    return DEFAULT_SMS_SETTINGS;
  }
}

function loadReviewQueue(): ReviewQueueItem[] {
  try {
    const raw = window.localStorage.getItem(SMS_REVIEW_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as ReviewQueueItem[]) : [];
  } catch {
    return [];
  }
}

export interface ToastNotice {
  id: string;
  message: string;
  tone: 'info' | 'error' | 'success';
  onUndo?: () => void;
}

function makeId(prefix = 'id'): string {
  if (typeof crypto !== 'undefined' && crypto.randomUUID) {
    return `${prefix}_${crypto.randomUUID()}`;
  }
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
}

function recalcSession(session: SessionEntity, extras: SessionExtraEntity[], nowMs: number): SessionEntity {
  const extrasSum = roundCurrency(
    extras.filter((e) => e.sessionId === session.id).reduce((acc, e) => acc + e.totalEtb, 0)
  );
  const withExtras = { ...session, extrasTotalEtb: extrasSum };
  const breakdown = getLiveBreakdown(withExtras, nowMs);
  const outstanding = isSessionActive(session.status)
    ? roundCurrency(Math.max(0, breakdown.finalTotalEtb - session.paidAmountEtb))
    : roundCurrency(Math.max(0, breakdown.finalTotalEtb - session.paidAmountEtb));
  return {
    ...withExtras,
    finalTotalEtb: breakdown.finalTotalEtb,
    outstandingBalanceEtb: outstanding,
    updatedAtMs: nowMs,
  };
}

export function useGameCounterStore() {
  const [db, setDb] = useState<AppDatabaseState>(() => loadDatabaseState());
  const dbRef = useRef<AppDatabaseState>(db);
  dbRef.current = db;
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const [toast, setToast] = useState<ToastNotice | null>(null);
  const toastTimerRef = useRef<number | null>(null);
  const [staffUser, setStaffUser] = useState<User | null>(null);
  const [confirmedTransactions, setConfirmedTransactions] = useState<ConfirmedTransaction[]>([]);
  const [localSmsTransactions, setLocalSmsTransactions] = useState<ParsedSmsPayment[]>(() => loadLocalSmsList());
  const [smsSettings, setSmsSettings] = useState<SmsVerificationSettings>(() => loadSmsSettings());
  const [reviewQueue, setReviewQueue] = useState<ReviewQueueItem[]>(() => loadReviewQueue());
  const [loadingConfirmed, setLoadingConfirmed] = useState(false);
  const lastSyncedUpdatedAtRef = useRef<Map<string, number>>(new Map());
  const syncTimerRef = useRef<number | null>(null);
  const didInitSyncedMapRef = useRef(false);

  useEffect(() => {
    saveLocalSmsList(localSmsTransactions);
  }, [localSmsTransactions]);

  useEffect(() => {
    try {
      window.localStorage.setItem(SMS_SETTINGS_KEY, JSON.stringify(smsSettings));
    } catch {
      // ignore storage errors
    }
  }, [smsSettings]);

  useEffect(() => {
    try {
      window.localStorage.setItem(SMS_REVIEW_KEY, JSON.stringify(reviewQueue.slice(0, 200)));
    } catch {
      // ignore storage errors
    }
  }, [reviewQueue]);

  useEffect(() => {
    saveDatabaseState(db);
  }, [db]);

  // Guarded startup connection check + auth listener (no enableNetwork call)
  useEffect(() => {
    testConnection().catch(() => undefined);
    const unsub = onAuthStateChanged(auth, (user) => {
      setStaffUser(user);
    });
    return unsub;
  }, []);

  // Debounced background sync to `station_sessions/{sessionId}` (keeps `erp_state/main` untouched)
  useEffect(() => {
    if (!didInitSyncedMapRef.current) {
      didInitSyncedMapRef.current = true;
      db.sessions.forEach((s) => lastSyncedUpdatedAtRef.current.set(s.id, s.updatedAtMs));
      return;
    }

    const dirty = db.sessions.filter(
      (s) => (lastSyncedUpdatedAtRef.current.get(s.id) ?? 0) < s.updatedAtMs
    );
    if (dirty.length === 0) return;

    if (syncTimerRef.current !== null) {
      window.clearTimeout(syncTimerRef.current);
    }
    syncTimerRef.current = window.setTimeout(() => {
      if (typeof navigator !== 'undefined' && !navigator.onLine) return;
      dirty.forEach((session) => {
        syncStationSession(session).then((res) => {
          if (res.ok) {
            lastSyncedUpdatedAtRef.current.set(session.id, session.updatedAtMs);
          }
        });
      });
    }, 1200);

    return () => {
      if (syncTimerRef.current !== null) {
        window.clearTimeout(syncTimerRef.current);
      }
    };
  }, [db.sessions]);

  const showToast = useCallback((message: string, tone: ToastNotice['tone'] = 'info', onUndo?: () => void) => {
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
    }
    const id = makeId('toast');
    setToast({ id, message, tone, onUndo });
    toastTimerRef.current = window.setTimeout(() => {
      setToast((curr) => (curr?.id === id ? null : curr));
    }, onUndo ? 4500 : 3200);
  }, []);

  const dismissToast = useCallback(() => {
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
      toastTimerRef.current = null;
    }
    setToast(null);
  }, []);

  // 1-second live tick + automatic prepaid/alert deadline evaluator
  useEffect(() => {
    const id = window.setInterval(() => {
      const tickNow = Date.now();
      setNowMs(tickNow);
      setDb((prev) => {
        let changed = false;
        const nextSessions = prev.sessions.map((s) => {
          if (s.status !== 'RUNNING' || s.prepaidLimitSeconds <= 0) return s;
          if (s.alarmTriggeredForLimitSeconds >= s.prepaidLimitSeconds) return s;
          const liveElapsed = computeLiveActiveSeconds(
            s.accumulatedActiveSeconds,
            s.status,
            s.runningSinceEpochMs,
            tickNow
          );
          if (liveElapsed >= s.prepaidLimitSeconds) {
            changed = true;
            const liveSeg = computeLiveSegmentSeconds(
              s.currentSegmentSeconds,
              s.status,
              s.runningSinceEpochMs,
              tickNow
            );
            return recalcSession(
              {
                ...s,
                status: 'ALARM_DUE',
                accumulatedActiveSeconds: liveElapsed,
                currentSegmentSeconds: liveSeg,
                runningSinceEpochMs: null,
                alarmTriggeredForLimitSeconds: s.prepaidLimitSeconds,
              },
              prev.extras,
              tickNow
            );
          }
          return s;
        });
        return changed ? { ...prev, sessions: nextSessions } : prev;
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, []);

  const alarmSessions = useMemo(
    () => db.sessions.filter((s) => s.status === 'ALARM_DUE'),
    [db.sessions]
  );

  // Sync Web Audio alarm loop with any active ALARM_DUE session
  useEffect(() => {
    if (alarmSessions.length > 0) {
      startAlarmLoop();
    } else {
      stopAlarmLoop();
    }
    return () => {
      stopAlarmLoop();
    };
  }, [alarmSessions.length]);

  const enabledStations = useMemo(
    () => db.stations.filter((s) => s.isEnabled).sort((a, b) => a.sortOrder - b.sortOrder),
    [db.stations]
  );

  const enabledWallets = useMemo(
    () => db.wallets.filter((w) => w.isEnabled).sort((a, b) => a.sortOrder - b.sortOrder),
    [db.wallets]
  );

  const activeSessions = useMemo(
    () => db.sessions.filter((s) => isSessionActive(s.status)),
    [db.sessions]
  );

  const usedSmsRefMap = useMemo(() => {
    const map = new Map<string, string>();
    db.sessions.forEach((s) => {
      if (s.smsVerified && s.smsVerificationRef) {
        map.set(s.smsVerificationRef.toLowerCase(), s.sessionCode);
        if (s.smsVerificationProvider) {
          map.set(buildPaymentUniqueKey(s.smsVerificationProvider, s.smsVerificationRef), s.sessionCode);
        }
      }
    });
    return map;
  }, [db.sessions]);

  const claimedPaymentMap = useMemo(() => {
    const map = new Map<string, ClaimRecord>();
    db.sessions.forEach((s) => {
      if (s.smsVerified && s.smsVerificationRef && s.smsVerificationProvider) {
        const key = buildPaymentUniqueKey(s.smsVerificationProvider, s.smsVerificationRef);
        map.set(key, {
          sessionId: s.id,
          sessionCode: s.sessionCode,
          stationName: s.stationNameSnapshot,
          cashierName: s.smsVerifiedBy || 'Counter Cashier',
          verifiedAtMs: s.smsVerifiedAtMs ?? s.updatedAtMs,
        });
      }
    });
    return map;
  }, [db.sessions]);

  const finishedSessions = useMemo(
    () =>
      db.sessions
        .filter((s) => !isSessionActive(s.status))
        .sort((a, b) => (b.finishedAtMs ?? b.updatedAtMs) - (a.finishedAtMs ?? a.updatedAtMs)),
    [db.sessions]
  );

  const todayCollectedEtb = useMemo(() => {
    const todayKey = toLocalDateKey(nowMs);
    return roundCurrency(
      db.payments
        .filter((p) => toLocalDateKey(p.paidAtMs) === todayKey)
        .reduce((acc, p) => acc + p.amountEtb, 0)
    );
  }, [db.payments, nowMs]);

  const customerSummaries: CustomerSummaryRow[] = useMemo(() => {
    return db.customers
      .map((customer) => {
        const custSessions = db.sessions.filter((s) => s.customerId === customer.id);
        const unpaidSessions = custSessions.filter(
          (s) => !isSessionActive(s.status) && s.outstandingBalanceEtb > 0.009
        );
        const outstanding = roundCurrency(
          unpaidSessions.reduce((acc, s) => acc + s.outstandingBalanceEtb, 0)
        );
        const totalPaid = roundCurrency(
          db.payments
            .filter((p) => p.customerId === customer.id)
            .reduce((acc, p) => acc + p.amountEtb, 0)
        );
        return {
          customer,
          totalSessionsCount: custSessions.length,
          unpaidSessionCount: unpaidSessions.length,
          outstandingBalanceEtb: outstanding,
          totalPaidEtb: totalPaid,
        };
      })
      .sort((a, b) => b.outstandingBalanceEtb - a.outstandingBalanceEtb || a.customer.name.localeCompare(b.customer.name));
  }, [db.customers, db.sessions, db.payments]);

  const startSession = useCallback(
    (params: {
      stationId: string;
      activityId?: string | null;
      initialMatches?: number;
      prepaidDepositEtb?: number;
      backdatedReferenceMs?: number | null;
      initialBillingMode?: ActiveBillingMode | null;
      initialElapsedSeconds?: number;
      alertAtMinutes?: number | null;
    }) => {
      const ts = Date.now();
      const snap = dbRef.current;
      const stationCheck = snap.stations.find((s) => s.id === params.stationId);
      if (!stationCheck) {
        showToast('Station not found.', 'error');
        return false;
      }
      if (snap.sessions.some((s) => s.stationId === stationCheck.id && isSessionActive(s.status))) {
        showToast(`${stationCheck.name} already has an active session.`, 'error');
        return false;
      }
      const stationActsCheck = snap.activities
        .filter((a) => a.stationId === stationCheck.id && a.isEnabled)
        .sort((a, b) => a.sortOrder - b.sortOrder);
      const actCheck = params.activityId
        ? stationActsCheck.find((a) => a.id === params.activityId) ?? stationActsCheck[0]
        : stationActsCheck[0];
      if (!actCheck) {
        showToast(`No enabled game configured for ${stationCheck.name}.`, 'error');
        return false;
      }

      setDb((prev) => {
        const station = prev.stations.find((s) => s.id === params.stationId);
        if (!station) return prev;
        if (prev.sessions.some((s) => s.stationId === station.id && isSessionActive(s.status))) {
          return prev;
        }
        const stationActs = prev.activities
          .filter((a) => a.stationId === station.id && a.isEnabled)
          .sort((a, b) => a.sortOrder - b.sortOrder);
        const act = params.activityId
          ? stationActs.find((a) => a.id === params.activityId) ?? stationActs[0]
          : stationActs[0];
        if (!act) return prev;

        const initialActiveMode: ActiveBillingMode =
          act.billingMode === 'TIME'
            ? 'TIME'
            : act.billingMode === 'GAME'
              ? 'GAME'
              : params.initialBillingMode ?? 'GAME';

        const shouldRun = prev.settings.autoStartTimerOnFirstAdd || initialActiveMode === 'TIME';
        const deposit = roundCurrency(Math.max(0, params.prepaidDepositEtb ?? 0));
        const alertMins = params.alertAtMinutes && params.alertAtMinutes > 0 ? params.alertAtMinutes : null;
        const safeElapsed = Math.max(0, Math.floor(params.initialElapsedSeconds ?? 0));
        const matches = Math.max(0, Math.floor(params.initialMatches ?? 0));

        const prepaidLimitSeconds = alertMins
          ? alertMins * 60
          : deposit > 0 && act.billingMode !== 'GAME' && act.timedPricePerIntervalEtb > 0
            ? calculatePrepaidSeconds(deposit, act.timedPricePerIntervalEtb, prev.settings.timedIntervalMinutes)
            : 0;

        const refTime = params.backdatedReferenceMs ?? ts;
        const dateKey = toLocalDateKey(refTime);
        const existingCount = prev.sessions.filter((s) => s.dateKey === dateKey).length;
        const code = generateSessionCode(dateKey, existingCount);

        const lastAddedAtMs =
          matches > 0 || deposit > 0 || safeElapsed > 0 ? params.backdatedReferenceMs ?? ts : ts;

        const session: SessionEntity = recalcSession(
          {
            id: makeId('sess'),
            sessionCode: code,
            dateKey,
            stationId: station.id,
            stationNameSnapshot: station.name,
            stationsUsedCsv: station.name,
            activityId: act.id,
            activityNameSnapshot: act.name,
            activityType: act.type,
            allowedBillingMode: act.billingMode,
            activeBillingMode: initialActiveMode,
            playerMode: 'SINGLE_PLAYER',
            loserPaysTarget: 'NONE',
            status: shouldRun ? 'RUNNING' : 'PAUSED',
            matchCount: matches,
            currentSegmentMatches: matches,
            accumulatedActiveSeconds: safeElapsed,
            currentSegmentSeconds: safeElapsed,
            runningSinceEpochMs: shouldRun ? ts : null,
            snapshotPricePerGameEtb: act.pricePerGameEtb,
            snapshotTimedPriceEtb: act.timedPricePerIntervalEtb,
            snapshotIntervalMinutes: prev.settings.timedIntervalMinutes,
            roundingPolicy: prev.settings.roundingPolicy,
            lockedSegmentChargeEtb: 0,
            extrasTotalEtb: 0,
            prepaidDepositEtb: deposit,
            prepaidLimitSeconds,
            alarmTriggeredForLimitSeconds: 0,
            manualTotalOverrideEtb: null,
            finalTotalEtb: 0,
            paidAmountEtb: 0,
            outstandingBalanceEtb: 0,
            primaryWalletId: null,
            customerId: null,
            customerNameSnapshot: '',
            customerPhoneSnapshot: '',
            notes: '',
            startedAtMs: ts,
            finishedAtMs: null,
            backdatedReferenceMs: params.backdatedReferenceMs ?? null,
            lastAddedAtMs,
            updatedAtMs: ts,
          },
          prev.extras,
          ts
        );

        return { ...prev, sessions: [session, ...prev.sessions] };
      });
      return true;
    },
    [showToast]
  );

  const adjustMatches = useCallback(
    (sessionId: string, delta: number, backdatedMs?: number | null, silent = false) => {
      const ts = Date.now();
      const target = dbRef.current.sessions.find((s) => s.id === sessionId);
      if (!target) return;
      const nextPreview = Math.max(0, target.matchCount + delta);
      const appliedPreview = nextPreview - target.matchCount;
      setDb((prev) => ({
        ...prev,
        sessions: prev.sessions.map((s) => {
          if (s.id !== sessionId) return s;
          const nextMatches = Math.max(0, s.matchCount + delta);
          const appliedDelta = nextMatches - s.matchCount;
          if (appliedDelta === 0) return s;
          const nextSegMatches = Math.max(0, s.currentSegmentMatches + appliedDelta);
          return recalcSession(
            {
              ...s,
              matchCount: nextMatches,
              currentSegmentMatches: nextSegMatches,
              lastAddedAtMs: appliedDelta > 0 ? backdatedMs ?? ts : s.lastAddedAtMs,
            },
            prev.extras,
            ts
          );
        }),
      }));
      if (!silent && appliedPreview !== 0) {
        const msg =
          appliedPreview > 0
            ? `+${appliedPreview} game added (${target.stationNameSnapshot})`
            : `${appliedPreview} game removed (${target.stationNameSnapshot})`;
        showToast(msg, 'info', () => adjustMatches(sessionId, -appliedPreview, null, true));
      }
    },
    [showToast]
  );

  const toggleStartPause = useCallback((sessionId: string) => {
    const ts = Date.now();
    setDb((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId) return s;
        if (s.status === 'RUNNING') {
          const liveTotal = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
          const liveSeg = computeLiveSegmentSeconds(s.currentSegmentSeconds, s.status, s.runningSinceEpochMs, ts);
          return recalcSession(
            {
              ...s,
              status: 'PAUSED',
              accumulatedActiveSeconds: liveTotal,
              currentSegmentSeconds: liveSeg,
              runningSinceEpochMs: null,
            },
            prev.extras,
            ts
          );
        }
        return recalcSession(
          {
            ...s,
            status: 'RUNNING',
            runningSinceEpochMs: ts,
          },
          prev.extras,
          ts
        );
      }),
    }));
  }, []);

  const adjustMinutes = useCallback((sessionId: string, deltaMinutes: number) => {
    const ts = Date.now();
    const deltaSecs = Math.round(deltaMinutes * 60);
    setDb((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId) return s;
        const liveTotal = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
        const liveSeg = computeLiveSegmentSeconds(s.currentSegmentSeconds, s.status, s.runningSinceEpochMs, ts);
        const nextTotal = Math.max(0, liveTotal + deltaSecs);
        const nextSeg = Math.max(0, liveSeg + deltaSecs);
        return recalcSession(
          {
            ...s,
            accumulatedActiveSeconds: nextTotal,
            currentSegmentSeconds: nextSeg,
            runningSinceEpochMs: s.status === 'RUNNING' ? ts : null,
            lastAddedAtMs: deltaSecs > 0 ? ts : s.lastAddedAtMs,
          },
          prev.extras,
          ts
        );
      }),
    }));
  }, []);

  const switchBillingMode = useCallback((sessionId: string, targetMode: ActiveBillingMode) => {
    const ts = Date.now();
    setDb((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId || s.allowedBillingMode !== 'BOTH' || s.activeBillingMode === targetMode) return s;
        const breakdown = getLiveBreakdown(s, ts);
        const lockedWithoutExtras = roundCurrency(
          breakdown.lockedSegmentChargeEtb + breakdown.gameChargeEtb + breakdown.timedChargeEtb
        );
        const liveTotal = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
        const nextStatus: SessionStatus =
          targetMode === 'TIME' && s.status !== 'ALARM_DUE' ? 'RUNNING' : s.status;
        return recalcSession(
          {
            ...s,
            activeBillingMode: targetMode,
            status: nextStatus,
            accumulatedActiveSeconds: liveTotal,
            currentSegmentSeconds: 0,
            currentSegmentMatches: 0,
            runningSinceEpochMs: nextStatus === 'RUNNING' ? ts : null,
            lockedSegmentChargeEtb: lockedWithoutExtras,
          },
          prev.extras,
          ts
        );
      }),
    }));
  }, []);

  const changeSessionActivity = useCallback((sessionId: string, newActivityId: string) => {
    const ts = Date.now();
    setDb((prev) => {
      const act = prev.activities.find((a) => a.id === newActivityId);
      if (!act) return prev;
      return {
        ...prev,
        sessions: prev.sessions.map((s) => {
          if (s.id !== sessionId) return s;
          const breakdown = getLiveBreakdown(s, ts);
          const lockedWithoutExtras = roundCurrency(
            breakdown.lockedSegmentChargeEtb + breakdown.gameChargeEtb + breakdown.timedChargeEtb
          );
          const nextActiveMode: ActiveBillingMode =
            act.billingMode === 'TIME'
              ? 'TIME'
              : act.billingMode === 'GAME'
                ? 'GAME'
                : s.activeBillingMode;
          const nextStatus: SessionStatus =
            act.billingMode === 'TIME' && s.status !== 'ALARM_DUE' ? 'RUNNING' : s.status;
          const liveTotal = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
          const nextPrepaidLimit =
            nextActiveMode === 'TIME' &&
            s.prepaidLimitSeconds === 0 &&
            s.prepaidDepositEtb > 0 &&
            act.timedPricePerIntervalEtb > 0
              ? calculatePrepaidSeconds(s.prepaidDepositEtb, act.timedPricePerIntervalEtb, s.snapshotIntervalMinutes)
              : s.prepaidLimitSeconds;
          return recalcSession(
            {
              ...s,
              activityId: act.id,
              activityNameSnapshot: act.name,
              activityType: act.type,
              allowedBillingMode: act.billingMode,
              activeBillingMode: nextActiveMode,
              status: nextStatus,
              accumulatedActiveSeconds: liveTotal,
              currentSegmentSeconds: 0,
              currentSegmentMatches: 0,
              runningSinceEpochMs: nextStatus === 'RUNNING' ? ts : null,
              lockedSegmentChargeEtb: lockedWithoutExtras,
              prepaidLimitSeconds: nextPrepaidLimit,
              snapshotPricePerGameEtb: act.pricePerGameEtb,
              snapshotTimedPriceEtb: act.timedPricePerIntervalEtb,
            },
            prev.extras,
            ts
          );
        }),
      };
    });
  }, []);

  const moveSessionToStation = useCallback(
    (sessionId: string, targetStationId: string) => {
      const ts = Date.now();
      const snap = dbRef.current;
      const targetCheck = snap.stations.find((st) => st.id === targetStationId);
      if (!targetCheck) {
        showToast('Target station not found.', 'error');
        return;
      }
      if (snap.sessions.some((s) => s.stationId === targetStationId && isSessionActive(s.status))) {
        showToast(`${targetCheck.name} is already occupied.`, 'error');
        return;
      }
      setDb((prev) => {
        const target = prev.stations.find((st) => st.id === targetStationId);
        if (!target) return prev;
        if (prev.sessions.some((s) => s.stationId === targetStationId && isSessionActive(s.status))) {
          return prev;
        }
        return {
          ...prev,
          sessions: prev.sessions.map((s) => {
            if (s.id !== sessionId) return s;
            const list = s.stationsUsedCsv
              .split(',')
              .map((v) => v.trim())
              .filter(Boolean);
            if (!list.includes(target.name)) list.push(target.name);
            return {
              ...s,
              stationId: target.id,
              stationNameSnapshot: target.name,
              stationsUsedCsv: list.join(', '),
              updatedAtMs: ts,
            };
          }),
        };
      });
      showToast(`Moved session to ${targetCheck.name}.`, 'success');
    },
    [showToast]
  );

  const addPrepaidDeposit = useCallback(
    (sessionId: string, addedDepositEtb: number, customAlertAtMinutes?: number | null) => {
      if (addedDepositEtb <= 0) return;
      const ts = Date.now();
      setDb((prev) => ({
        ...prev,
        sessions: prev.sessions.map((s) => {
          if (s.id !== sessionId) return s;
          const liveElapsed = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
          const nextDeposit = roundCurrency(s.prepaidDepositEtb + addedDepositEtb);
          const supportsTimed = s.allowedBillingMode !== 'GAME' && s.snapshotTimedPriceEtb > 0;
          let nextLimit = s.prepaidLimitSeconds;
          if (customAlertAtMinutes && customAlertAtMinutes > 0) {
            nextLimit = customAlertAtMinutes * 60;
          } else if (supportsTimed) {
            const addedSecs = calculatePrepaidSeconds(
              addedDepositEtb,
              s.snapshotTimedPriceEtb,
              s.snapshotIntervalMinutes
            );
            nextLimit = Math.max(s.prepaidLimitSeconds, liveElapsed) + addedSecs;
          }
          const shouldResume = s.status === 'ALARM_DUE' && nextLimit > liveElapsed;
          const nextTriggered =
            nextLimit < s.alarmTriggeredForLimitSeconds && nextLimit > liveElapsed
              ? 0
              : s.alarmTriggeredForLimitSeconds;
          return recalcSession(
            {
              ...s,
              prepaidDepositEtb: nextDeposit,
              prepaidLimitSeconds: nextLimit,
              alarmTriggeredForLimitSeconds: nextTriggered,
              status: shouldResume ? 'RUNNING' : s.status,
              runningSinceEpochMs: shouldResume ? ts : s.runningSinceEpochMs,
              lastAddedAtMs: ts,
            },
            prev.extras,
            ts
          );
        }),
      }));
    },
    []
  );

  const setAlertAtMinutes = useCallback((sessionId: string, alertAtMinutes: number) => {
    if (alertAtMinutes < 0) return;
    const ts = Date.now();
    setDb((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId) return s;
        const liveElapsed = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
        const newLimit = Math.max(0, Math.round(alertAtMinutes)) * 60;
        const shouldResume = s.status === 'ALARM_DUE' && (newLimit === 0 || newLimit > liveElapsed);
        const nextTriggered =
          newLimit === 0 || (newLimit < s.alarmTriggeredForLimitSeconds && newLimit > liveElapsed)
            ? 0
            : s.alarmTriggeredForLimitSeconds;
        return recalcSession(
          {
            ...s,
            prepaidLimitSeconds: newLimit,
            alarmTriggeredForLimitSeconds: nextTriggered,
            status: shouldResume ? 'RUNNING' : s.status,
            runningSinceEpochMs: shouldResume ? ts : s.runningSinceEpochMs,
          },
          prev.extras,
          ts
        );
      }),
    }));
  }, []);

  const stopAlarmKeepSession = useCallback((sessionId: string) => {
    const ts = Date.now();
    setDb((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId) return s;
        const liveTotal = computeLiveActiveSeconds(s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, ts);
        const liveSeg = computeLiveSegmentSeconds(s.currentSegmentSeconds, s.status, s.runningSinceEpochMs, ts);
        return recalcSession(
          {
            ...s,
            status: 'PAUSED',
            accumulatedActiveSeconds: liveTotal,
            currentSegmentSeconds: liveSeg,
            runningSinceEpochMs: null,
          },
          prev.extras,
          ts
        );
      }),
    }));
  }, []);

  const removeExtra = useCallback((extraId: string) => {
    const ts = Date.now();
    setDb((prev) => {
      const target = prev.extras.find((e) => e.id === extraId);
      if (!target) return prev;
      const nextExtras = prev.extras.filter((e) => e.id !== extraId);
      return {
        ...prev,
        extras: nextExtras,
        sessions: prev.sessions.map((s) => (s.id === target.sessionId ? recalcSession(s, nextExtras, ts) : s)),
      };
    });
  }, []);

  const addExtra = useCallback(
    (
      sessionId: string,
      name: string,
      category: ExtraCategory,
      quantity: number,
      unitPriceEtb: number,
      showUndo = false
    ) => {
      if (!name.trim() || quantity <= 0 || unitPriceEtb < 0) return;
      const ts = Date.now();
      const extraId = makeId('extra');
      const totalEtb = roundCurrency(quantity * unitPriceEtb);
      const snap = dbRef.current;
      const targetSession = snap.sessions.find((s) => s.id === sessionId);
      if (!targetSession) return;
      const currency = snap.settings.currency;
      setDb((prev) => {
        const extra: SessionExtraEntity = {
          id: extraId,
          sessionId,
          name: name.trim(),
          category,
          quantity,
          unitPriceEtb: roundCurrency(unitPriceEtb),
          totalEtb,
          createdAtMs: ts,
        };
        const nextExtras = [...prev.extras, extra];
        return {
          ...prev,
          extras: nextExtras,
          sessions: prev.sessions.map((s) =>
            s.id === sessionId ? recalcSession({ ...s, lastAddedAtMs: ts }, nextExtras, ts) : s
          ),
        };
      });
      if (showUndo) {
        showToast(`+${totalEtb} ${currency} added (${targetSession.stationNameSnapshot})`, 'info', () =>
          removeExtra(extraId)
        );
      }
    },
    [removeExtra, showToast]
  );

  const updateVersusAndPlayerMode = useCallback(
    (sessionId: string, playerMode: PlayerMode, loserPaysTarget: LoserPaysTarget) => {
      setDb((prev) => ({
        ...prev,
        sessions: prev.sessions.map((s) =>
          s.id === sessionId ? { ...s, playerMode, loserPaysTarget, updatedAtMs: Date.now() } : s
        ),
      }));
    },
    []
  );

  const checkoutSession = useCallback(
    (params: {
      sessionId: string;
      status: 'PAID' | 'PARTIALLY_PAID' | 'UNPAID';
      walletId: string;
      paymentAmountEtb: number;
      manualTotalOverrideEtb: number | null;
      loserPaysTarget: LoserPaysTarget;
      customerId: string | null;
      customerName: string;
      customerPhone: string;
      notes: string;
      sendToErpPending?: boolean;
    }) => {
      const ts = Date.now();
      const snap = dbRef.current;
      const checkSession = snap.sessions.find((s) => s.id === params.sessionId);
      if (!checkSession) {
        showToast('Session not found.', 'error');
        return false;
      }
      const checkLiveTotal = computeLiveActiveSeconds(
        checkSession.accumulatedActiveSeconds,
        checkSession.status,
        checkSession.runningSinceEpochMs,
        ts
      );
      const checkLiveSeg = computeLiveSegmentSeconds(
        checkSession.currentSegmentSeconds,
        checkSession.status,
        checkSession.runningSinceEpochMs,
        ts
      );
      const checkBreakdown = getLiveBreakdown(
        {
          ...checkSession,
          accumulatedActiveSeconds: checkLiveTotal,
          currentSegmentSeconds: checkLiveSeg,
          runningSinceEpochMs: null,
          manualTotalOverrideEtb: params.manualTotalOverrideEtb,
          loserPaysTarget: params.loserPaysTarget,
        },
        ts
      );
      const checkNetDue = roundCurrency(Math.max(0, checkBreakdown.finalTotalEtb - checkSession.prepaidDepositEtb));
      const checkPayment =
        params.status === 'PAID'
          ? checkNetDue
          : params.status === 'UNPAID'
            ? 0
            : roundCurrency(params.paymentAmountEtb);
      if (params.status === 'PARTIALLY_PAID' && (checkPayment <= 0 || checkPayment > checkNetDue + 0.001)) {
        showToast(`Enter a partial amount between 0.01 and ${checkNetDue.toFixed(2)}.`, 'error');
        return false;
      }
      if (params.status !== 'PAID' && !params.customerId && !params.customerName.trim() && !params.customerPhone.trim()) {
        showToast('Add customer name or phone for partial/unpaid credit.', 'error');
        return false;
      }

      setDb((prev) => {
        const session = prev.sessions.find((s) => s.id === params.sessionId);
        if (!session) return prev;
        const liveTotalSecs = computeLiveActiveSeconds(
          session.accumulatedActiveSeconds,
          session.status,
          session.runningSinceEpochMs,
          ts
        );
        const liveSegSecs = computeLiveSegmentSeconds(
          session.currentSegmentSeconds,
          session.status,
          session.runningSinceEpochMs,
          ts
        );
        const frozen: SessionEntity = {
          ...session,
          accumulatedActiveSeconds: liveTotalSecs,
          currentSegmentSeconds: liveSegSecs,
          runningSinceEpochMs: null,
          manualTotalOverrideEtb: params.manualTotalOverrideEtb,
          loserPaysTarget: params.loserPaysTarget,
        };
        const breakdown = getLiveBreakdown(frozen, ts);
        const netDue = roundCurrency(Math.max(0, breakdown.finalTotalEtb - session.prepaidDepositEtb));
        const effectivePayment =
          params.status === 'PAID'
            ? netDue
            : params.status === 'UNPAID'
              ? 0
              : roundCurrency(params.paymentAmountEtb);

        if (params.status === 'PARTIALLY_PAID' && (effectivePayment <= 0 || effectivePayment > netDue + 0.001)) {
          return prev;
        }
        if (params.status !== 'PAID' && !params.customerId && !params.customerName.trim() && !params.customerPhone.trim()) {
          return prev;
        }

        // Deduplicate customer by normalized phone/name
        let nextCustomers = prev.customers;
        let resolvedCustomer: CustomerEntity | null = params.customerId
          ? prev.customers.find((c) => c.id === params.customerId) ?? null
          : null;
        if (!resolvedCustomer && (params.customerName.trim() || params.customerPhone.trim())) {
          const normPhone = normalizePhone(params.customerPhone);
          const normName = normalizeText(params.customerName || params.customerPhone);
          resolvedCustomer =
            prev.customers.find(
              (c) =>
                (normPhone && c.normalizedPhone === normPhone) ||
                (normName && c.normalizedName === normName)
            ) ?? null;
          if (!resolvedCustomer) {
            resolvedCustomer = {
              id: makeId('cust'),
              name: params.customerName.trim() || params.customerPhone.trim(),
              normalizedName: normName,
              phone: params.customerPhone.trim(),
              normalizedPhone: normPhone,
              createdAtMs: ts,
              updatedAtMs: ts,
            };
            nextCustomers = [...prev.customers, resolvedCustomer];
          }
        }

        const wallet =
          prev.wallets.find((w) => w.id === params.walletId) ??
          prev.wallets.find((w) => w.isEnabled) ??
          prev.wallets[0];

        const totalPaid = roundCurrency(session.prepaidDepositEtb + effectivePayment);
        const appliedPaid = roundCurrency(Math.min(breakdown.finalTotalEtb, totalPaid));
        const outstanding = roundCurrency(Math.max(0, breakdown.finalTotalEtb - appliedPaid));
        const finalStatus: SessionStatus =
          outstanding <= 0.009 ? 'PAID' : appliedPaid > 0.009 ? 'PARTIALLY_PAID' : 'UNPAID';

        const nextPayments =
          effectivePayment > 0 && wallet
            ? [
                ...prev.payments,
                {
                  id: makeId('pay'),
                  sessionId: session.id,
                  customerId: resolvedCustomer?.id ?? null,
                  walletId: wallet.id,
                  walletNameSnapshot: wallet.name,
                  isDigital: wallet.isDigital,
                  amountEtb: effectivePayment,
                  idempotencyKey: `checkout_${session.id}_${ts}`,
                  paidAtMs: ts,
                  note: params.notes.trim(),
                },
              ]
            : prev.payments;

        const completed: SessionEntity = {
          ...frozen,
          status: finalStatus,
          finalTotalEtb: breakdown.finalTotalEtb,
          paidAmountEtb: appliedPaid,
          outstandingBalanceEtb: outstanding,
          primaryWalletId: effectivePayment > 0 && wallet ? wallet.id : session.primaryWalletId,
          customerId: resolvedCustomer?.id ?? null,
          customerNameSnapshot: resolvedCustomer?.name ?? '',
          customerPhoneSnapshot: resolvedCustomer?.phone ?? '',
          notes: params.notes.trim(),
          finishedAtMs: ts,
          updatedAtMs: ts,
        };

        return {
          ...prev,
          customers: nextCustomers,
          payments: nextPayments,
          sessions: prev.sessions.map((s) => (s.id === session.id ? completed : s)),
        };
      });

      // Optionally submit pending/unpaid digital payment to `income_pending_confirmation`
      if (params.sendToErpPending) {
        const expectedAmount =
          params.status === 'PAID'
            ? checkPayment
            : roundCurrency(Math.max(0, checkBreakdown.finalTotalEtb - checkSession.prepaidDepositEtb - checkPayment));
        if (expectedAmount > 0) {
          const walletObj =
            snap.wallets.find((w) => w.id === params.walletId) ??
            snap.wallets.find((w) => w.isEnabled) ??
            null;
          const provider = resolveDigitalProvider(walletObj);
          const customerRef =
            params.customerName.trim() ||
            params.customerPhone.trim() ||
            checkSession.customerNameSnapshot ||
            checkSession.customerPhoneSnapshot ||
            undefined;
          const noteParts = [
            checkSession.sessionCode,
            checkSession.stationNameSnapshot,
            checkSession.activityNameSnapshot,
            params.notes.trim(),
          ].filter(Boolean);
          submitPendingIncome({
            id: makeId('inc'),
            expectedAmount,
            status: 'pending',
            staffId: auth.currentUser?.uid ?? 'local_counter',
            staffName: auth.currentUser?.displayName ?? auth.currentUser?.email ?? undefined,
            customerRef,
            targetProvider: provider,
            notes: noteParts.join(' · '),
          }).then((res) => {
            if (res.ok) {
              showToast(`Checkout saved & sent to ERP review (${expectedAmount.toFixed(2)} ETB).`, 'success');
            } else if (res.offline) {
              showToast('Checkout saved locally (offline — resend to ERP when online).', 'info');
            } else {
              showToast(`Checkout saved locally. ERP sync failed: ${res.error ?? 'Check permissions.'}`, 'error');
            }
          });
          return true;
        }
      }

      showToast('Checkout saved.', 'success');
      return true;
    },
    [showToast]
  );

  const settleReceivable = useCallback(
    (sessionId: string, walletId: string, amountEtb: number) => {
      const ts = Date.now();
      const snap = dbRef.current;
      const checkSession = snap.sessions.find((s) => s.id === sessionId);
      if (!checkSession) {
        showToast('Session not found.', 'error');
        return false;
      }
      const checkAmt = roundCurrency(amountEtb);
      if (!Number.isFinite(checkAmt) || checkAmt <= 0) {
        showToast('Enter an amount greater than 0.', 'error');
        return false;
      }
      if (checkAmt > checkSession.outstandingBalanceEtb + 0.009) {
        showToast(`Amount cannot exceed remaining balance (${checkSession.outstandingBalanceEtb.toFixed(2)}).`, 'error');
        return false;
      }
      const checkWallet = snap.wallets.find((w) => w.id === walletId) ?? snap.wallets[0];
      if (!checkWallet) {
        showToast('Select a payment wallet.', 'error');
        return false;
      }

      setDb((prev) => {
        const session = prev.sessions.find((s) => s.id === sessionId);
        if (!session) return prev;
        const amt = roundCurrency(amountEtb);
        if (!Number.isFinite(amt) || amt <= 0 || amt > session.outstandingBalanceEtb + 0.009) {
          return prev;
        }
        const wallet = prev.wallets.find((w) => w.id === walletId) ?? prev.wallets[0];
        if (!wallet) return prev;
        const nextPaid = roundCurrency(session.paidAmountEtb + amt);
        const nextBalance = roundCurrency(Math.max(0, session.finalTotalEtb - nextPaid));
        const nextStatus: SessionStatus = nextBalance <= 0.009 ? 'PAID' : 'PARTIALLY_PAID';
        return {
          ...prev,
          payments: [
            ...prev.payments,
            {
              id: makeId('pay'),
              sessionId: session.id,
              customerId: session.customerId,
              walletId: wallet.id,
              walletNameSnapshot: wallet.name,
              isDigital: wallet.isDigital,
              amountEtb: amt,
              idempotencyKey: `settle_${session.id}_${ts}`,
              paidAtMs: ts,
              note: 'Receivable settlement',
            },
          ],
          sessions: prev.sessions.map((s) =>
            s.id === session.id
              ? {
                  ...s,
                  paidAmountEtb: nextPaid,
                  outstandingBalanceEtb: nextBalance,
                  status: nextStatus,
                  primaryWalletId: wallet.id,
                  updatedAtMs: ts,
                }
              : s
          ),
        };
      });
      showToast('Settlement recorded.', 'success');
      return true;
    },
    [showToast]
  );

  const updateCustomer = useCallback((customerId: string, name: string, phone: string) => {
    const cleanName = name.trim();
    if (!cleanName) return;
    const ts = Date.now();
    setDb((prev) => ({
      ...prev,
      customers: prev.customers.map((c) =>
        c.id === customerId
          ? {
              ...c,
              name: cleanName,
              normalizedName: normalizeText(cleanName),
              phone: phone.trim(),
              normalizedPhone: normalizePhone(phone),
              updatedAtMs: ts,
            }
          : c
      ),
      sessions: prev.sessions.map((s) =>
        s.customerId === customerId
          ? { ...s, customerNameSnapshot: cleanName, customerPhoneSnapshot: phone.trim() }
          : s
      ),
    }));
    showToast('Customer updated.', 'success');
  }, [showToast]);

  const applyPostFinishCorrection = useCallback(
    (params: {
      sessionId: string;
      newMatchCount: number;
      newActiveMinutes: number;
      newExtrasTotalEtb: number;
      newManualTotalEtb: number | null;
      newWalletId: string | null;
      newStatus: 'PAID' | 'PARTIALLY_PAID' | 'UNPAID';
      reason: string;
    }) => {
      const ts = Date.now();
      setDb((prev) => {
        const session = prev.sessions.find((s) => s.id === params.sessionId);
        if (!session) return prev;
        const beforeSummary = `${session.matchCount}g · ${Math.round(session.accumulatedActiveSeconds / 60)}m · ${session.finalTotalEtb.toFixed(2)} · ${session.status}`;
        const nextSecs = Math.max(0, Math.round(params.newActiveMinutes * 60));
        const nextLocked = params.newManualTotalEtb !== null ? session.lockedSegmentChargeEtb : session.lockedSegmentChargeEtb;
        const draft: SessionEntity = {
          ...session,
          matchCount: Math.max(0, params.newMatchCount),
          currentSegmentMatches: Math.max(0, params.newMatchCount),
          accumulatedActiveSeconds: nextSecs,
          currentSegmentSeconds: nextSecs,
          extrasTotalEtb: roundCurrency(Math.max(0, params.newExtrasTotalEtb)),
          lockedSegmentChargeEtb: nextLocked,
          manualTotalOverrideEtb: params.newManualTotalEtb,
          primaryWalletId: params.newWalletId ?? session.primaryWalletId,
          status: params.newStatus,
          updatedAtMs: ts,
        };
        const breakdown = getLiveBreakdown(draft, ts);
        const finalTotal =
          params.newManualTotalEtb !== null
            ? roundCurrency(Math.max(0, params.newManualTotalEtb))
            : roundCurrency(breakdown.finalTotalEtb);
        const nextPaid = params.newStatus === 'PAID' ? finalTotal : params.newStatus === 'UNPAID' ? 0 : Math.min(session.paidAmountEtb, finalTotal);
        const nextBalance = roundCurrency(Math.max(0, finalTotal - nextPaid));
        const updated: SessionEntity = {
          ...draft,
          finalTotalEtb: finalTotal,
          paidAmountEtb: nextPaid,
          outstandingBalanceEtb: nextBalance,
        };
        const afterSummary = `${updated.matchCount}g · ${Math.round(updated.accumulatedActiveSeconds / 60)}m · ${updated.finalTotalEtb.toFixed(2)} · ${updated.status}`;
        return {
          ...prev,
          sessions: prev.sessions.map((s) => (s.id === session.id ? updated : s)),
          auditLogs: [
            {
              id: makeId('audit'),
              sessionId: session.id,
              sessionCode: session.sessionCode,
              action: 'POST_FINISH_CORRECTION',
              previousValue: beforeSummary,
              newValue: afterSummary,
              reason: params.reason.trim() || 'Operator adjustment',
              timestampMs: ts,
            },
            ...prev.auditLogs,
          ],
        };
      });
      showToast('Correction saved and logged in audit trail.', 'success');
    },
    [showToast]
  );

  const updateSettings = useCallback((next: Partial<SettingsEntity>) => {
    setDb((prev) => ({ ...prev, settings: { ...prev.settings, ...next } }));
  }, []);

  const updateBubble = useCallback((next: Partial<AppDatabaseState['bubble']>) => {
    setDb((prev) => ({ ...prev, bubble: { ...prev.bubble, ...next } }));
  }, []);

  const addStation = useCallback(
    (name: string) => {
      const clean = name.trim();
      if (!clean) return;
      setDb((prev) => {
        const id = makeId('st');
        const sortOrder = prev.stations.length + 1;
        return {
          ...prev,
          stations: [...prev.stations, { id, name: clean, sortOrder, isEnabled: true }],
          activities: [
            ...prev.activities,
            {
              id: `${id}_default`,
              stationId: id,
              name: 'Standard Game',
              type: 'OTHER',
              billingMode: 'BOTH',
              pricePerGameEtb: 20,
              timedPricePerIntervalEtb: 20,
              sortOrder: 1,
              isEnabled: true,
            },
          ],
        };
      });
      showToast(`Added station "${clean}".`, 'success');
    },
    [showToast]
  );

  const toggleStationEnabled = useCallback((stationId: string) => {
    setDb((prev) => ({
      ...prev,
      stations: prev.stations.map((s) => (s.id === stationId ? { ...s, isEnabled: !s.isEnabled } : s)),
    }));
  }, []);

  const upsertActivity = useCallback((activity: ActivityEntity) => {
    setDb((prev) => {
      const exists = prev.activities.some((a) => a.id === activity.id);
      return {
        ...prev,
        activities: exists
          ? prev.activities.map((a) => (a.id === activity.id ? activity : a))
          : [...prev.activities, activity],
      };
    });
    showToast('Game saved.', 'success');
  }, [showToast]);

  const deleteActivity = useCallback(
    (activityId: string) => {
      const snap = dbRef.current;
      const targetCheck = snap.activities.find((a) => a.id === activityId);
      if (!targetCheck) return;
      const enabledCheck = snap.activities.filter((a) => a.stationId === targetCheck.stationId && a.isEnabled);
      if (targetCheck.isEnabled && enabledCheck.length <= 1) {
        showToast('Cannot delete the last enabled game on a station.', 'error');
        return;
      }
      setDb((prev) => {
        const target = prev.activities.find((a) => a.id === activityId);
        if (!target) return prev;
        const enabledForStation = prev.activities.filter((a) => a.stationId === target.stationId && a.isEnabled);
        if (target.isEnabled && enabledForStation.length <= 1) {
          return prev;
        }
        return { ...prev, activities: prev.activities.filter((a) => a.id !== activityId) };
      });
      showToast('Game removed.', 'info');
    },
    [showToast]
  );

  const addWallet = useCallback(
    (name: string, isDigital: boolean, isErpConnected: boolean) => {
      const clean = name.trim();
      if (!clean) return;
      setDb((prev) => ({
        ...prev,
        wallets: [
          ...prev.wallets,
          {
            id: makeId('wallet'),
            name: clean,
            isDigital,
            isErpConnected,
            isEnabled: true,
            sortOrder: prev.wallets.length + 1,
          },
        ],
      }));
      showToast(`Wallet "${clean}" added.`, 'success');
    },
    [showToast]
  );

  const restoreFromBackup = useCallback(
    (preview: BackupPreview, replaceAll: boolean) => {
      setDb((prev) => {
        const p = preview.envelope.payload;
        if (replaceAll) {
          return {
            schemaVersion: CURRENT_SCHEMA_VERSION,
            stations: p.stations,
            activities: p.activities,
            sessions: p.sessions,
            extras: p.extras,
            customers: p.customers,
            wallets: p.wallets,
            payments: p.payments,
            auditLogs: p.auditLogs,
            settings: { ...prev.settings, ...p.settings },
            bubble: prev.bubble,
          };
        }
        const mergeById = <T extends { id: string }>(base: T[], incoming: T[]) => {
          const map = new Map(base.map((item) => [item.id, item]));
          incoming.forEach((item) => {
            if (!map.has(item.id)) map.set(item.id, item);
          });
          return Array.from(map.values());
        };
        return {
          ...prev,
          stations: mergeById(prev.stations, p.stations),
          activities: mergeById(prev.activities, p.activities),
          sessions: mergeById(prev.sessions, p.sessions),
          extras: mergeById(prev.extras, p.extras),
          customers: mergeById(prev.customers, p.customers),
          wallets: mergeById(prev.wallets, p.wallets),
          payments: mergeById(prev.payments, p.payments),
          auditLogs: mergeById(prev.auditLogs, p.auditLogs),
        };
      });
      showToast(replaceAll ? 'Backup replaced local database.' : 'Backup merged safely.', 'success');
    },
    [showToast]
  );

  const resetAllData = useCallback(() => {
    setDb(createInitialDatabaseState());
    showToast('Database reset to default 7 stations.', 'info');
  }, [showToast]);

  const refreshConfirmedTransactions = useCallback(async () => {
    setLoadingConfirmed(true);
    const res = await fetchConfirmedTransactions(50);
    setLoadingConfirmed(false);
    if (res.ok && res.data) {
      setConfirmedTransactions(res.data);
      showToast(`Loaded ${res.data.length} confirmed SMS payment(s).`, 'success');
    } else if (res.offline) {
      showToast('Offline — showing local data only.', 'info');
    } else {
      showToast(res.error ?? 'Could not load SMS confirmations.', 'error');
    }
  }, [showToast]);

  const syncAllSessionsNow = useCallback(async () => {
    if (typeof navigator !== 'undefined' && !navigator.onLine) {
      showToast('Device is offline — sessions remain saved locally.', 'info');
      return;
    }
    const list = dbRef.current.sessions;
    if (list.length === 0) {
      showToast('No sessions to sync yet.', 'info');
      return;
    }
    let okCount = 0;
    let lastError = '';
    for (const s of list) {
      const res = await syncStationSession(s);
      if (res.ok) {
        okCount += 1;
        lastSyncedUpdatedAtRef.current.set(s.id, s.updatedAtMs);
      } else if (res.error) {
        lastError = res.error;
      }
    }
    if (okCount === list.length) {
      showToast(`Synced ${okCount} session(s) to station_sessions.`, 'success');
    } else {
      showToast(`Synced ${okCount}/${list.length} session(s). ${lastError}`.trim(), 'error');
    }
  }, [showToast]);

  const checkFirestoreConnection = useCallback(async () => {
    const res = await testConnection();
    showToast(res.message, res.ok ? 'success' : res.offline ? 'info' : 'error');
  }, [showToast]);

  const handleSignInStaff = useCallback(async () => {
    const res = await signInStaffWithGoogle();
    if (res.ok && res.data) {
      showToast(`Signed in as ${res.data.name}.`, 'success');
    } else if (res.error) {
      showToast(`Sign-in failed: ${res.error}`, 'error');
    }
  }, [showToast]);

  const handleSignOutStaff = useCallback(async () => {
    const res = await signOutStaff();
    if (res.ok) {
      showToast('Signed out. Local offline counter remains active.', 'info');
    }
  }, [showToast]);

  const saveLocalSmsTransaction = useCallback((tx: ParsedSmsPayment) => {
    setLocalSmsTransactions((prev) => {
      const refLower = tx.reference.toLowerCase();
      const filtered = prev.filter((item) => item.reference.toLowerCase() !== refLower);
      return [tx, ...filtered].slice(0, 200);
    });
  }, []);

  const updateSmsSettings = useCallback((next: Partial<SmsVerificationSettings>) => {
    setSmsSettings((prev) => ({ ...prev, ...next }));
  }, []);

  const verifySessionWithSms = useCallback(
    (params: { sessionId: string; tx: ParsedSmsPayment; overrideReason?: string }) => {
      const snap = dbRef.current;
      const session = snap.sessions.find((s) => s.id === params.sessionId);
      if (!session) {
        showToast('Session not found.', 'error');
        return;
      }
      // Strict non-overridable guard for wrong CBE receiving account
      if (!params.tx.companyIncome) {
        showToast('NOT_COMPANY_INCOME: Wrong CBE receiving account. Override is disabled.', 'error');
        return;
      }
      const uniqueKey = buildPaymentUniqueKey(params.tx.providerKey, params.tx.reference);
      const conflictSession = snap.sessions.find(
        (s) =>
          s.id !== session.id &&
          s.smsVerified &&
          s.smsVerificationRef &&
          buildPaymentUniqueKey(s.smsVerificationProvider || '', s.smsVerificationRef) === uniqueKey
      );
      if (conflictSession) {
        const cashier = conflictSession.smsVerifiedBy || 'Counter Cashier';
        showToast(
          `ALREADY_USED: ${params.tx.reference} was claimed on ${conflictSession.sessionCode} by ${cashier}.`,
          'error'
        );
        return;
      }
      const ts = Date.now();
      const actor = auth.currentUser?.displayName || smsSettings.cashierName || 'Counter Cashier';
      setDb((prev) => ({
        ...prev,
        sessions: prev.sessions.map((s) =>
          s.id === params.sessionId
            ? {
                ...s,
                smsVerified: true,
                smsVerificationProvider: params.tx.provider,
                smsVerificationRef: params.tx.reference,
                smsVerificationAmountEtb: params.tx.amount,
                smsVerificationSender: params.tx.senderName || params.tx.senderPhone || '',
                smsVerifiedAtMs: ts,
                smsVerifiedBy: actor,
                smsOverrideReason: params.overrideReason,
                updatedAtMs: ts,
              }
            : s
        ),
        auditLogs: [
          {
            id: makeId('audit'),
            sessionId: session.id,
            sessionCode: session.sessionCode,
            action: params.overrideReason ? 'SMS_PAYMENT_OVERRIDE' : 'SMS_PAYMENT_VERIFIED',
            previousValue: session.smsVerified ? `Ref ${session.smsVerificationRef ?? ''}` : 'Unverified',
            newValue: `${params.tx.provider} ${params.tx.amount.toFixed(2)} ETB (Ref: ${params.tx.reference}) by ${actor}`,
            reason:
              params.overrideReason ||
              (params.tx.source === 'pasted_sms' ? 'Parsed bank SMS' : 'Matched Firestore transactions_confirmed'),
            timestampMs: ts,
          },
          ...prev.auditLogs,
        ],
      }));
      showToast(`Verified ${session.sessionCode} with ${params.tx.provider} (${params.tx.reference}).`, 'success');
    },
    [showToast, smsSettings.cashierName]
  );

  const enqueueReviewItem = useCallback(
    (item: Omit<ReviewQueueItem, 'id' | 'createdAtMs' | 'status'>) => {
      const entry: ReviewQueueItem = {
        ...item,
        id: makeId('rev'),
        createdAtMs: Date.now(),
        status: 'pending',
      };
      setReviewQueue((prev) => [entry, ...prev]);
      showToast('Sent to Supervisor Review Queue.', 'info');
    },
    [showToast]
  );

  const resolveReviewItem = useCallback(
    (params: { itemId: string; decision: 'approved' | 'rejected'; reason: string; sessionId?: string | null }) => {
      const ts = Date.now();
      const actor = auth.currentUser?.displayName || smsSettings.cashierName || 'Supervisor';
      const targetItem = reviewQueue.find((r) => r.id === params.itemId);
      if (!targetItem) return;

      setReviewQueue((prev) =>
        prev.map((item) =>
          item.id === params.itemId
            ? {
                ...item,
                status: params.decision,
                resolvedBy: actor,
                resolvedAtMs: ts,
                resolutionNote: params.reason,
              }
            : item
        )
      );

      setDb((prev) => ({
        ...prev,
        sessions:
          params.decision === 'approved' && params.sessionId
            ? prev.sessions.map((s) =>
                s.id === params.sessionId
                  ? {
                      ...s,
                      smsVerified: true,
                      smsVerificationProvider: targetItem.provider,
                      smsVerificationRef: targetItem.reference || `SUP_${targetItem.id.slice(-6).toUpperCase()}`,
                      smsVerificationAmountEtb: targetItem.expectedAmountEtb,
                      smsVerifiedAtMs: ts,
                      smsVerifiedBy: actor,
                      smsOverrideReason: params.reason,
                      updatedAtMs: ts,
                    }
                  : s
              )
            : prev.sessions,
        auditLogs: [
          {
            id: makeId('audit'),
            sessionId: params.sessionId || targetItem.id,
            sessionCode: targetItem.sessionCode || 'REVIEW',
            action: params.decision === 'approved' ? 'SUPERVISOR_OVERRIDE_APPROVED' : 'SUPERVISOR_OVERRIDE_REJECTED',
            previousValue: `${targetItem.provider} ${targetItem.expectedAmountEtb.toFixed(2)} ETB (pending review)`,
            newValue: `${params.decision.toUpperCase()} by ${actor}`,
            reason: params.reason,
            timestampMs: ts,
          },
          ...prev.auditLogs,
        ],
      }));

      showToast(`Review item ${params.decision} and logged in Audit Trail.`, 'success');
    },
    [reviewQueue, showToast, smsSettings.cashierName]
  );

  const flagSessionPendingErp = useCallback(
    (sessionId: string, expectedAmountEtb: number, wallet: WalletEntity | null) => {
      const snap = dbRef.current;
      const session = snap.sessions.find((s) => s.id === sessionId);
      if (!session || expectedAmountEtb <= 0) return;
      const provider = resolveDigitalProvider(wallet);
      submitPendingIncome({
        id: makeId('inc'),
        expectedAmount: expectedAmountEtb,
        status: 'flagged_unconfirmed',
        staffId: auth.currentUser?.uid ?? 'local_counter',
        staffName: auth.currentUser?.displayName ?? auth.currentUser?.email ?? undefined,
        customerRef: session.customerNameSnapshot || session.customerPhoneSnapshot || undefined,
        targetProvider: provider,
        notes: `${session.sessionCode} · ${session.stationNameSnapshot} · No matching SMS received yet`,
      }).then((res) => {
        if (res.ok) {
          showToast(`Flagged ${session.sessionCode} in ERP review queue.`, 'info');
        } else if (res.offline) {
          showToast('Offline — flag in ERP once back online.', 'info');
        } else {
          showToast(`Could not flag in ERP: ${res.error ?? 'Check permissions.'}`, 'error');
        }
      });
    },
    [showToast]
  );

  return {
    db,
    nowMs,
    toast,
    dismissToast,
    showToast,
    staffUser,
    confirmedTransactions,
    localSmsTransactions,
    usedSmsRefMap,
    claimedPaymentMap,
    smsSettings,
    reviewQueue,
    loadingConfirmed,
    refreshConfirmedTransactions,
    saveLocalSmsTransaction,
    updateSmsSettings,
    verifySessionWithSms,
    enqueueReviewItem,
    resolveReviewItem,
    flagSessionPendingErp,
    syncAllSessionsNow,
    checkFirestoreConnection,
    handleSignInStaff,
    handleSignOutStaff,
    enabledStations,
    enabledWallets,
    activeSessions,
    finishedSessions,
    alarmSessions,
    todayCollectedEtb,
    customerSummaries,
    startSession,
    adjustMatches,
    toggleStartPause,
    adjustMinutes,
    switchBillingMode,
    changeSessionActivity,
    moveSessionToStation,
    addPrepaidDeposit,
    setAlertAtMinutes,
    stopAlarmKeepSession,
    addExtra,
    removeExtra,
    updateVersusAndPlayerMode,
    checkoutSession,
    settleReceivable,
    updateCustomer,
    applyPostFinishCorrection,
    updateSettings,
    updateBubble,
    addStation,
    toggleStationEnabled,
    upsertActivity,
    deleteActivity,
    addWallet,
    restoreFromBackup,
    resetAllData,
  };
}
