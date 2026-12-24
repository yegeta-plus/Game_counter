import {
  collection,
  doc,
  getDocs,
  limit,
  orderBy,
  query,
  setDoc,
} from 'firebase/firestore';
import { GoogleAuthProvider, signInWithPopup, signOut } from 'firebase/auth';
import { SessionEntity, WalletEntity } from '../types';
import { auth, db, buildFirestoreErrorInfo, OperationType } from './firebase';

export const COLLECTIONS = {
  STATION_SESSIONS: 'station_sessions',
  INCOME_PENDING: 'income_pending_confirmation',
  TRANSACTIONS_CONFIRMED: 'transactions_confirmed',
} as const;

export type PendingProvider = 'telebirr' | 'cbe' | 'ebirr';

export interface PendingIncomePayload {
  id: string;
  expectedAmount: number;
  currency: 'ETB';
  createdAt: string;
  staffId: string;
  status: 'pending' | 'flagged_unconfirmed';
  staffName?: string;
  customerRef?: string;
  targetProvider?: PendingProvider;
  notes?: string;
}

export interface ConfirmedTransaction {
  id: string;
  amount: number;
  currency: string;
  provider: string;
  senderName: string;
  reference: string;
  rawText: string;
  receivedAt: string;
}

export interface SyncResult<T = undefined> {
  ok: boolean;
  data?: T;
  error?: string;
  offline?: boolean;
}

export function resolveDigitalProvider(wallet?: WalletEntity | null): PendingProvider | undefined {
  if (!wallet || !wallet.isDigital) return undefined;
  const hay = `${wallet.id} ${wallet.name}`.toLowerCase();
  if (hay.includes('telebirr')) return 'telebirr';
  if (hay.includes('cbe')) return 'cbe';
  if (hay.includes('ebirr') || hay.includes('e-birr') || hay.includes('e birr')) return 'ebirr';
  return undefined;
}

function logStructuredError(error: unknown, operationType: OperationType, path: string): string {
  const info = buildFirestoreErrorInfo(error, operationType, path);
  console.error('Firestore Sync Error:', JSON.stringify(info));
  return info.error;
}

function isOnline(): boolean {
  return typeof navigator === 'undefined' ? true : navigator.onLine;
}

function stripUndefined<T extends Record<string, unknown>>(obj: T): Partial<T> {
  const out: Partial<T> = {};
  (Object.keys(obj) as (keyof T)[]).forEach((k) => {
    if (obj[k] !== undefined) out[k] = obj[k];
  });
  return out;
}

export async function signInStaffWithGoogle(): Promise<SyncResult<{ uid: string; name: string; email: string }>> {
  try {
    const provider = new GoogleAuthProvider();
    const cred = await signInWithPopup(auth, provider);
    return {
      ok: true,
      data: {
        uid: cred.user.uid,
        name: cred.user.displayName ?? cred.user.email ?? 'Staff',
        email: cred.user.email ?? '',
      },
    };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : String(err),
    };
  }
}

export async function signOutStaff(): Promise<SyncResult> {
  try {
    await signOut(auth);
    return { ok: true };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : String(err),
    };
  }
}

/**
 * Persists a station match/timer session into `station_sessions/{sessionId}`
 * so live counter state never overwrites `erp_state/main`.
 */
export async function syncStationSession(session: SessionEntity): Promise<SyncResult> {
  if (!isOnline()) {
    return { ok: false, offline: true, error: 'Offline — saved locally only.' };
  }
  const path = `${COLLECTIONS.STATION_SESSIONS}/${session.id}`;
  try {
    const docPayload = stripUndefined({
      ...session,
      syncedAt: new Date().toISOString(),
      staffId: auth.currentUser?.uid ?? 'local_counter',
      staffName: auth.currentUser?.displayName ?? auth.currentUser?.email ?? undefined,
    });
    await setDoc(doc(db, COLLECTIONS.STATION_SESSIONS, session.id), docPayload, { merge: true });
    return { ok: true };
  } catch (err) {
    const message = logStructuredError(err, OperationType.WRITE, path);
    return { ok: false, error: message };
  }
}

/**
 * Sends a pending or unconfirmed digital payment to `income_pending_confirmation/{incomeId}`
 * following the exact ERP security-rule schema.
 */
export async function submitPendingIncome(input: {
  id: string;
  expectedAmount: number;
  status?: 'pending' | 'flagged_unconfirmed';
  staffId?: string;
  staffName?: string;
  customerRef?: string;
  targetProvider?: PendingProvider;
  notes?: string;
}): Promise<SyncResult<PendingIncomePayload>> {
  const amount = Number(input.expectedAmount);
  if (!input.id.trim()) {
    return { ok: false, error: 'Pending income ID is required.' };
  }
  if (!Number.isFinite(amount) || amount <= 0) {
    return { ok: false, error: 'Expected amount must be greater than 0.' };
  }

  const staffId = (input.staffId || auth.currentUser?.uid || 'local_counter').trim();
  const payload: PendingIncomePayload = {
    id: input.id.trim(),
    expectedAmount: Math.round(amount * 100) / 100,
    currency: 'ETB',
    createdAt: new Date().toISOString(),
    staffId,
    status: input.status ?? 'pending',
    ...(input.staffName?.trim() ? { staffName: input.staffName.trim() } : {}),
    ...(input.customerRef?.trim() ? { customerRef: input.customerRef.trim() } : {}),
    ...(input.targetProvider ? { targetProvider: input.targetProvider } : {}),
    ...(input.notes?.trim() ? { notes: input.notes.trim() } : {}),
  };

  if (!isOnline()) {
    return { ok: false, offline: true, data: payload, error: 'Offline — pending ERP review queued locally.' };
  }

  const path = `${COLLECTIONS.INCOME_PENDING}/${payload.id}`;
  try {
    await setDoc(doc(db, COLLECTIONS.INCOME_PENDING, payload.id), payload);
    return { ok: true, data: payload };
  } catch (err) {
    const message = logStructuredError(err, OperationType.CREATE, path);
    return { ok: false, data: payload, error: message };
  }
}

/**
 * Reads verified SMS payment confirmations from `transactions_confirmed` (read-only).
 */
export async function fetchConfirmedTransactions(maxItems = 50): Promise<SyncResult<ConfirmedTransaction[]>> {
  if (!isOnline()) {
    return { ok: false, offline: true, error: 'Offline — cannot fetch SMS confirmations right now.' };
  }
  const path = COLLECTIONS.TRANSACTIONS_CONFIRMED;
  try {
    const snap = await getDocs(
      query(collection(db, path), orderBy('receivedAt', 'desc'), limit(maxItems))
    );
    const items = snap.docs.map((d) => mapConfirmedDoc(d.id, d.data()));
    return { ok: true, data: items };
  } catch (err) {
    // Fallback if documents don't share an indexed `receivedAt` field
    const rawMsg = err instanceof Error ? err.message : String(err);
    if (rawMsg.includes('index') || rawMsg.includes('receivedAt')) {
      try {
        const snap = await getDocs(query(collection(db, path), limit(maxItems)));
        const items = snap.docs
          .map((d) => mapConfirmedDoc(d.id, d.data()))
          .sort((a, b) => b.receivedAt.localeCompare(a.receivedAt));
        return { ok: true, data: items };
      } catch (fallbackErr) {
        const msg = logStructuredError(fallbackErr, OperationType.LIST, path);
        return { ok: false, error: msg };
      }
    }
    const msg = logStructuredError(err, OperationType.LIST, path);
    return { ok: false, error: msg };
  }
}

function mapConfirmedDoc(id: string, raw: Record<string, unknown>): ConfirmedTransaction {
  const numAmount = Number(
    raw.amount ?? raw.expectedAmount ?? raw.totalAmount ?? raw.value ?? 0
  );
  const ts = raw.receivedAt ?? raw.createdAt ?? raw.timestamp ?? '';
  const receivedAt =
    typeof ts === 'string'
      ? ts
      : typeof ts === 'number'
        ? new Date(ts).toISOString()
        : ts && typeof (ts as { toDate?: () => Date }).toDate === 'function'
          ? (ts as { toDate: () => Date }).toDate().toISOString()
          : '';
  return {
    id,
    amount: Number.isFinite(numAmount) ? numAmount : 0,
    currency: typeof raw.currency === 'string' && raw.currency ? raw.currency : 'ETB',
    provider: String(raw.provider ?? raw.targetProvider ?? raw.source ?? raw.bank ?? 'SMS'),
    senderName: String(raw.senderName ?? raw.sender ?? raw.customerRef ?? raw.from ?? ''),
    reference: String(raw.reference ?? raw.txRef ?? raw.transactionId ?? id),
    rawText: String(raw.rawText ?? raw.message ?? raw.smsBody ?? raw.notes ?? ''),
    receivedAt,
  };
}
