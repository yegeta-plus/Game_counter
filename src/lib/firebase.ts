import { initializeApp, getApps } from 'firebase/app';
import {
  initializeFirestore,
  memoryLocalCache,
  doc,
  getDocFromServer,
} from 'firebase/firestore';
import { getAuth } from 'firebase/auth';

const firebaseConfig = {
  apiKey: 'AIzaSyDcHlnRWayNiMttURX-6gTZKixVbHLDEUI',
  authDomain: 'arctic-history-nsjh2.firebaseapp.com',
  projectId: 'arctic-history-nsjh2',
  storageBucket: 'arctic-history-nsjh2.firebasestorage.app',
  messagingSenderId: '592375249532',
  appId: '1:592375249532:web:ec9e3ed2dec7605d24a7f9',
};

// IMPORTANT: Named database — do NOT omit this ID
export const FIRESTORE_DATABASE_ID =
  'ai-studio-pluszonefinancee-81b56110-6dcb-4d53-93e5-bd5cf2918283';

export const FIREBASE_PROJECT_ID = firebaseConfig.projectId;

const app = getApps().length === 0 ? initializeApp(firebaseConfig) : getApps()[0];

// Forced long polling ensures offline-ready PWAs / iframes / proxies never hit the 10s streaming timeout
export const db = initializeFirestore(
  app,
  {
    localCache: memoryLocalCache(),
    experimentalForceLongPolling: true,
    experimentalLongPollingOptions: {
      timeoutSeconds: 20,
    },
  },
  FIRESTORE_DATABASE_ID
);

export const auth = getAuth(app);

export enum OperationType {
  CREATE = 'create',
  UPDATE = 'update',
  DELETE = 'delete',
  LIST = 'list',
  GET = 'get',
  WRITE = 'write',
}

export interface FirestoreErrorInfo {
  error: string;
  operationType: OperationType;
  path: string | null;
  authInfo: {
    userId?: string | null;
    email?: string | null;
    emailVerified?: boolean | null;
    isAnonymous?: boolean | null;
    tenantId?: string | null;
    providerInfo?: {
      providerId?: string | null;
      email?: string | null;
    }[];
  };
}

export function buildFirestoreErrorInfo(
  error: unknown,
  operationType: OperationType,
  path: string | null
): FirestoreErrorInfo {
  const user = auth.currentUser;
  return {
    error: error instanceof Error ? error.message : String(error),
    operationType,
    path,
    authInfo: {
      userId: user?.uid ?? null,
      email: user?.email ?? null,
      emailVerified: user?.emailVerified ?? null,
      isAnonymous: user?.isAnonymous ?? null,
      tenantId: user?.tenantId ?? null,
      providerInfo:
        user?.providerData?.map((provider) => ({
          providerId: provider.providerId ?? null,
          email: provider.email ?? null,
        })) ?? [],
    },
  };
}

export function handleFirestoreError(
  error: unknown,
  operationType: OperationType,
  path: string | null
): never {
  const errInfo = buildFirestoreErrorInfo(error, operationType, path);
  console.error('Firestore Error: ', JSON.stringify(errInfo));
  throw new Error(JSON.stringify(errInfo));
}

export async function testConnection(): Promise<{
  ok: boolean;
  offline: boolean;
  message: string;
}> {
  if (typeof navigator !== 'undefined' && !navigator.onLine) {
    return {
      ok: false,
      offline: true,
      message: 'Device is offline — continuing with local storage.',
    };
  }
  try {
    await getDocFromServer(doc(db, 'test', 'connection'));
    return { ok: true, offline: false, message: 'Connected to Firestore.' };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    if (msg.includes('the client is offline') || msg.includes('unavailable')) {
      console.warn('Firestore offline — continuing with local cache.');
      return {
        ok: false,
        offline: true,
        message: 'Firestore unreachable — continuing with local storage.',
      };
    }
    // Permission denied on test/connection still confirms server connectivity
    if (msg.includes('Missing or insufficient permissions')) {
      return {
        ok: true,
        offline: false,
        message: 'Reached Firestore (sign in if your rules require auth).',
      };
    }
    console.warn('Firestore connection check failed:', msg);
    return { ok: false, offline: false, message: msg };
  }
}
