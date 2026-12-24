import { ConfirmedTransaction } from './firestoreSync';

export type ParsedProvider = 'telebirr' | 'ebirr' | 'cbe' | 'bank';

export type VerificationStatus =
  | 'VERIFIED'
  | 'REVIEW'
  | 'NOT_FOUND'
  | 'ALREADY_USED'
  | 'NOT_COMPANY_INCOME';

export interface SmsVerificationSettings {
  companyCbeLast4: string;
  maxPaymentAgeMinutes: number;
  allowedSenders: string[];
  activeRole: 'cashier' | 'supervisor' | 'admin';
  cashierName: string;
}

export const DEFAULT_SMS_SETTINGS: SmsVerificationSettings = {
  companyCbeLast4: '4559',
  maxPaymentAgeMinutes: 15,
  allowedSenders: ['127', 'CBE', 'COOPayEBIRR'],
  activeRole: 'cashier',
  cashierName: 'Counter Cashier',
};

export const ALLOWED_SENDER_TO_PROVIDER: Record<string, ParsedProvider> = {
  '127': 'telebirr',
  cbe: 'cbe',
  coopayebirr: 'ebirr',
};

export interface ParsedSmsPayment extends ConfirmedTransaction {
  providerKey: ParsedProvider;
  senderPhone: string;
  receiptUrl: string;
  receiverLast4: string;
  smsSender: string;
  companyIncome: boolean;
  rejectionReason?: string;
  source: 'firestore' | 'pasted_sms';
}

export interface ClaimRecord {
  sessionId: string;
  sessionCode: string;
  stationName: string;
  cashierName: string;
  verifiedAtMs: number;
}

export interface VerificationResult {
  status: VerificationStatus;
  title: string;
  message: string;
  canOverride: boolean;
  matchedTx: ParsedSmsPayment | null;
  candidateMatches: ParsedSmsPayment[];
  claimedBy?: ClaimRecord;
  ageMinutes?: number;
}

export interface CaptureResult {
  accepted: boolean;
  status: 'PARSED' | 'UNPARSED_REVIEW' | 'NOT_COMPANY_INCOME' | 'UNKNOWN_SENDER';
  error?: string;
  payment?: ParsedSmsPayment;
}

export interface RankedSmsMatch {
  tx: ParsedSmsPayment;
  exactAmount: boolean;
  sameProvider: boolean;
  amountDiffEtb: number;
  usedBySessionCode: string | null;
}

export function buildPaymentUniqueKey(provider: ParsedProvider | string, uniqueId: string): string {
  return `${normalizeProviderKey(provider)}:${uniqueId.trim().toLowerCase()}`;
}

export function normalizeProviderKey(raw: string): ParsedProvider {
  const s = raw.toLowerCase().trim();
  if (s === '127' || s.includes('telebirr') || s.includes('tele birr') || s.includes('ethiotelecom')) {
    return 'telebirr';
  }
  if (s === 'coopayebirr' || s.includes('ebirr') || s.includes('e-birr') || s.includes('e birr') || s.includes('kaafi')) {
    return 'ebirr';
  }
  if (s === 'cbe' || s.includes('commercial bank') || s.includes('cbebirr')) {
    return 'cbe';
  }
  return 'bank';
}

export function providerDisplayName(key: ParsedProvider, fallback?: string): string {
  if (key === 'telebirr') return 'telebirr';
  if (key === 'ebirr') return 'EBIRR';
  if (key === 'cbe') return 'CBE';
  return fallback?.trim() || 'Bank SMS';
}

/**
 * Converts a local Africa/Addis_Ababa (UTC+03:00, no DST) date/time into UTC ISO string.
 */
function parseAddisAbabaDateToIso(
  dayStr: string,
  monthStr: string,
  yearStr: string,
  timeStr: string
): string | null {
  const day = Number(dayStr);
  const month = Number(monthStr);
  const rawYear = Number(yearStr);
  const year = yearStr.length === 2 ? 2000 + rawYear : rawYear;
  const parts = timeStr.split(':').map(Number);
  const hh = parts[0] ?? 0;
  const mm = parts[1] ?? 0;
  const ss = parts[2] ?? 0;
  if (month < 1 || month > 12 || day < 1 || day > 31) return null;
  // Ethiopia (Africa/Addis_Ababa) is permanently UTC+03:00
  const utcMs = Date.UTC(year, month - 1, day, hh - 3, mm, ss);
  if (Number.isNaN(utcMs)) return null;
  return new Date(utcMs).toISOString();
}

function parseAmountEtb(text: string): number {
  const amountPatterns: RegExp[] = [
    /(?:received|credited\s+with|credited|paid|sent\s+you|transfer(?:red)?(?:\s+of)?|amount(?:\s+of)?)\s*(?:ETB|Br\.?|Birr)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:ETB|Br\.?|Birr)?/i,
    /(?:ETB|Br\.?|Birr)\s*([\d,]+(?:\.\d{1,2})?)/i,
    /([\d,]+(?:\.\d{1,2})?)\s*(?:ETB|Br\.?|Birr)/i,
  ];
  for (const rx of amountPatterns) {
    const m = text.match(rx);
    if (m?.[1]) {
      const val = Number(m[1].replace(/,/g, ''));
      if (Number.isFinite(val) && val > 0) {
        return Math.round(val * 100) / 100;
      }
    }
  }
  return 0;
}

export function isAllowedSender(
  sender: string,
  allowedSenders: string[] = DEFAULT_SMS_SETTINGS.allowedSenders
): boolean {
  const clean = sender.trim().toLowerCase();
  if (!clean) return false;
  return allowedSenders.some((s) => s.trim().toLowerCase() === clean);
}

/**
 * Parses exact Ethiopian payment SMS formats:
 * - telebirr (sender 127)
 * - CBE (sender CBE) — paid_at uses arrivedAtIso; verifies receiver_last4 === companyCbeLast4
 * - EBIRR (sender COOPayEBIRR)
 */
export function parsePaymentSms(
  rawText: string,
  options?: {
    smsSender?: string;
    arrivedAtIso?: string;
    companyCbeLast4?: string;
  }
): ParsedSmsPayment | null {
  const cleaned = rawText.replace(/\s+/g, ' ').trim();
  if (!cleaned) return null;

  const arrivedAtIso = options?.arrivedAtIso ?? new Date().toISOString();
  const companyCbeLast4 = (options?.companyCbeLast4 ?? DEFAULT_SMS_SETTINGS.companyCbeLast4).trim();
  const senderClean = options?.smsSender?.trim() ?? '';
  const senderMapped = senderClean ? ALLOWED_SENDER_TO_PROVIDER[senderClean.toLowerCase()] : undefined;
  const providerKey = senderMapped ?? normalizeProviderKey(cleaned);

  const amount = parseAmountEtb(cleaned);
  if (amount <= 0) return null;

  let reference = '';
  let payer = '';
  let senderPhone = '';
  let paidAt = arrivedAtIso;
  let receiptUrl = '';
  let receiverLast4 = '';

  if (providerKey === 'telebirr') {
    // Dear [Name] You have received ETB 140.00 from [Payer](2519****0000) on 24/12/2026 20:30:34. Your transaction number is ABC123XYZ0.
    const txnMatch = cleaned.match(/transaction\s+number\s+is\s+([A-Z0-9_-]{5,32})/i);
    if (txnMatch?.[1]) reference = txnMatch[1].trim();

    const fromMatch = cleaned.match(/\bfrom\s+([^()]+?)\s*\(([^)]+)\)/i);
    if (fromMatch) {
      payer = fromMatch[1].trim();
      senderPhone = fromMatch[2].trim();
    } else {
      const simpleFrom = cleaned.match(/\bfrom\s+([A-Za-z][A-Za-z\s.'-]{1,40}?)(?:\s+on\b|\s+your|[.,])/i);
      if (simpleFrom) payer = simpleFrom[1].trim();
    }

    const dtMatch = cleaned.match(/\bon\s+(\d{2})\/(\d{2})\/(\d{2,4})\s+(\d{2}:\d{2}(?::\d{2})?)/i);
    if (dtMatch) {
      paidAt = parseAddisAbabaDateToIso(dtMatch[1], dtMatch[2], dtMatch[3], dtMatch[4]) ?? arrivedAtIso;
    }

    const urlMatch = cleaned.match(/https?:\/\/\S+/i);
    if (urlMatch) receiptUrl = urlMatch[0].replace(/[.,;]+$/, '');
  } else if (providerKey === 'cbe') {
    // Dear [Name] You have received ETB 40.00 from account 1********0000 ([Payer]) to your account 1********4559. ... https://mbreciept.cbe.com.et/v2-TOKEN
    const receiptMatch = cleaned.match(/https?:\/\/mbrec(?:ei|ie)pt\.cbe\.com\.et\/([A-Za-z0-9._-]+)/i);
    if (receiptMatch) {
      receiptUrl = receiptMatch[0];
      reference = receiptMatch[1].trim();
    } else {
      const ftMatch = cleaned.match(/\b(FT[A-Z0-9]{6,20})\b/);
      if (ftMatch) reference = ftMatch[1];
    }

    const fromAccMatch = cleaned.match(/from\s+account\s+[0-9*]+\s*\(([^)]+)\)/i);
    if (fromAccMatch?.[1]) payer = fromAccMatch[1].trim();

    const toAccMatch = cleaned.match(/to\s+your\s+account\s+[0-9*]*(\d{4})\b/i);
    if (toAccMatch?.[1]) receiverLast4 = toAccMatch[1];

    // Spec rule: CBE paid_at is always the SMS arrival time
    paidAt = arrivedAtIso;
  } else if (providerKey === 'ebirr') {
    // [-EBIRR-COOPay-] Ref:1234567890 Confirmed. ETB75 Received from [payer] (900000000),Date: 22/12/26 21:29:59, ... https://receipt.ebirr.com/coopay/TOKEN
    const refMatch = cleaned.match(/\bRef\s*[:#-]?\s*([A-Z0-9_-]{5,32})/i);
    if (refMatch?.[1]) reference = refMatch[1].trim();

    const fromMatch = cleaned.match(/Received\s+from\s+([^()]+?)\s*\(([^)]+)\)/i);
    if (fromMatch) {
      payer = fromMatch[1].trim();
      senderPhone = fromMatch[2].trim();
    } else {
      const simpleFrom = cleaned.match(/Received\s+from\s+([A-Za-z][A-Za-z\s.'-]{1,40}?)(?:,|\s+Date|[.])/i);
      if (simpleFrom) payer = simpleFrom[1].trim();
    }

    const dtMatch = cleaned.match(/Date\s*:\s*(\d{2})\/(\d{2})\/(\d{2,4})\s+(\d{2}:\d{2}(?::\d{2})?)/i);
    if (dtMatch) {
      paidAt = parseAddisAbabaDateToIso(dtMatch[1], dtMatch[2], dtMatch[3], dtMatch[4]) ?? arrivedAtIso;
    }

    const urlMatch = cleaned.match(/https?:\/\/receipt\.ebirr\.com\/\S+/i);
    if (urlMatch) receiptUrl = urlMatch[0].replace(/[.,;]+$/, '');
  }

  // Fallback reference extraction for uncategorized bank messages
  if (!reference) {
    const genericRef = cleaned.match(
      /(?:transaction\s*(?:number|no\.?|id)|txn\s*(?:id|no\.?)|receipt\s*(?:no\.?|number)|ref(?:erence)?\s*(?:no\.?|number|id)?)\s*[:#-]?\s*([A-Z0-9_-]{5,24})/i
    );
    if (genericRef?.[1]) {
      reference = genericRef[1].trim();
    } else {
      reference = `SMS_${Date.now().toString(36).toUpperCase()}`;
    }
  }

  if (!payer) {
    const genericPayer = cleaned.match(
      /(?:from|by)\s+([A-Za-z][A-Za-z\s.'-]{2,40}?)(?:\s*\(|\s+on\b|\s+at\b|\s+with\b|[.,])/i
    );
    if (genericPayer?.[1]) payer = genericPayer[1].trim();
  }

  if (!senderPhone) {
    const phoneMatch = cleaned.match(/(?:\+?251|0)?(9\d{8}|7\d{8})\b/);
    if (phoneMatch) senderPhone = phoneMatch[0];
  }

  const isWrongCbeAccount =
    providerKey === 'cbe' &&
    Boolean(companyCbeLast4) &&
    receiverLast4 !== companyCbeLast4;

  return {
    id: `${providerKey}_${reference.toLowerCase().replace(/[^a-z0-9_-]/g, '')}`,
    amount,
    currency: 'ETB',
    provider: providerDisplayName(providerKey),
    providerKey,
    senderName: payer,
    senderPhone,
    reference,
    rawText: cleaned,
    receivedAt: paidAt,
    receiptUrl,
    receiverLast4,
    smsSender: senderClean || (providerKey === 'telebirr' ? '127' : providerKey === 'cbe' ? 'CBE' : providerKey === 'ebirr' ? 'COOPayEBIRR' : ''),
    companyIncome: !isWrongCbeAccount,
    rejectionReason: isWrongCbeAccount
      ? receiverLast4
        ? `CBE receiving account ends in ${receiverLast4}, expected ${companyCbeLast4}.`
        : `CBE receiving account last 4 digits missing (expected ${companyCbeLast4}).`
      : undefined,
    source: 'pasted_sms',
  };
}

/**
 * Validates an incoming SMS forwarded from the business phone.
 * Strictly rejects unknown senders and CBE payments to non-company accounts.
 */
export function captureIncomingSms(input: {
  sender: string;
  rawSms: string;
  arrivedAtIso?: string;
  settings?: Partial<SmsVerificationSettings>;
}): CaptureResult {
  const allowed = input.settings?.allowedSenders ?? DEFAULT_SMS_SETTINGS.allowedSenders;
  const companyCbeLast4 = input.settings?.companyCbeLast4 ?? DEFAULT_SMS_SETTINGS.companyCbeLast4;

  if (!isAllowedSender(input.sender, allowed)) {
    return {
      accepted: false,
      status: 'UNKNOWN_SENDER',
      error: `Sender "${input.sender || 'empty'}" is not allowed. Accepted senders: ${allowed.join(', ')}.`,
    };
  }

  const parsed = parsePaymentSms(input.rawSms, {
    smsSender: input.sender,
    arrivedAtIso: input.arrivedAtIso,
    companyCbeLast4,
  });

  if (!parsed) {
    return {
      accepted: true,
      status: 'UNPARSED_REVIEW',
      error: 'SMS arrived from an allowed sender but could not be parsed. Sent to Supervisor review queue.',
    };
  }

  if (!parsed.companyIncome) {
    return {
      accepted: false,
      status: 'NOT_COMPANY_INCOME',
      error: parsed.rejectionReason ?? 'NOT_COMPANY_INCOME: Wrong CBE receiving account.',
      payment: parsed,
    };
  }

  return {
    accepted: true,
    status: 'PARSED',
    payment: parsed,
  };
}

export function toParsedTransaction(
  tx: ConfirmedTransaction,
  source: 'firestore' | 'pasted_sms' = 'firestore',
  companyCbeLast4: string = DEFAULT_SMS_SETTINGS.companyCbeLast4
): ParsedSmsPayment {
  const reparsed = tx.rawText
    ? parsePaymentSms(tx.rawText, {
        smsSender: tx.provider,
        arrivedAtIso: tx.receivedAt || undefined,
        companyCbeLast4,
      })
    : null;
  if (reparsed) {
    return {
      ...reparsed,
      id: tx.id || reparsed.id,
      amount: tx.amount > 0 ? tx.amount : reparsed.amount,
      reference: tx.reference || reparsed.reference,
      senderName: tx.senderName || reparsed.senderName,
      receivedAt: tx.receivedAt || reparsed.receivedAt,
      source,
    };
  }
  const providerKey = normalizeProviderKey(`${tx.provider} ${tx.rawText}`);
  const phoneMatch = tx.rawText.match(/(?:\+?251|0)?(9\d{8}|7\d{8})\b/);
  return {
    ...tx,
    provider: providerDisplayName(providerKey, tx.provider),
    providerKey,
    senderPhone: phoneMatch ? phoneMatch[0] : '',
    receiptUrl: '',
    receiverLast4: '',
    smsSender: '',
    companyIncome: true,
    source,
  };
}

/**
 * Evaluates cashier verification lookup against captured payments using exact business rules:
 * - NOT_COMPANY_INCOME (CBE wrong last4, no override)
 * - ALREADY_USED (shows original sale & cashier)
 * - VERIFIED (provider + amount + unique_id match an unused payment <= maxPaymentAgeMinutes)
 * - REVIEW (payer-name-only match, multiple matches, older payment, or unparsed)
 * - NOT_FOUND (no match)
 */
export function evaluatePaymentVerification(params: {
  provider: ParsedProvider;
  expectedAmountEtb: number;
  lookupIdOrName: string;
  payments: ParsedSmsPayment[];
  claimedMap: Map<string, ClaimRecord>;
  maxPaymentAgeMinutes?: number;
  companyCbeLast4?: string;
  nowMs?: number;
}): VerificationResult {
  const maxAgeMin = params.maxPaymentAgeMinutes ?? DEFAULT_SMS_SETTINGS.maxPaymentAgeMinutes;
  const companyCbeLast4 = params.companyCbeLast4 ?? DEFAULT_SMS_SETTINGS.companyCbeLast4;
  const nowMs = params.nowMs ?? Date.now();
  const needle = params.lookupIdOrName.trim();
  const needleLower = needle.toLowerCase();

  // Strictly match provider first
  const sameProviderPayments = params.payments.filter((p) => p.providerKey === params.provider);

  if (!needle) {
    return {
      status: 'NOT_FOUND',
      title: 'NOT_FOUND',
      message: 'Enter a transaction ID / receipt token or payer name to check received SMS payments.',
      canOverride: false,
      matchedTx: null,
      candidateMatches: [],
    };
  }

  // 1. Check exact unique_id matches for this provider
  const idMatches = sameProviderPayments.filter(
    (p) => p.reference.toLowerCase() === needleLower
  );

  if (idMatches.length > 0) {
    const exact = idMatches[0];

    // Wrong CBE account rule (no override allowed)
    if (
      exact.providerKey === 'cbe' &&
      (!exact.companyIncome || (companyCbeLast4 && exact.receiverLast4 && exact.receiverLast4 !== companyCbeLast4))
    ) {
      return {
        status: 'NOT_COMPANY_INCOME',
        title: 'NOT_COMPANY_INCOME',
        message:
          exact.rejectionReason ??
          `This CBE deposit went to an account ending in ${exact.receiverLast4 || 'unknown'}, not ${companyCbeLast4}. Override is disabled.`,
        canOverride: false,
        matchedTx: exact,
        candidateMatches: [exact],
      };
    }

    // Already claimed rule
    const uniqueKey = buildPaymentUniqueKey(exact.providerKey, exact.reference);
    const existingClaim = params.claimedMap.get(uniqueKey);
    if (existingClaim) {
      return {
        status: 'ALREADY_USED',
        title: 'ALREADY_USED',
        message: `Already claimed on sale ${existingClaim.sessionCode} (${existingClaim.stationName}) by ${existingClaim.cashierName}.`,
        canOverride: false,
        matchedTx: exact,
        candidateMatches: [exact],
        claimedBy: existingClaim,
      };
    }

    // Amount check
    const amountMatches = Math.abs(exact.amount - params.expectedAmountEtb) < 0.01;
    if (!amountMatches) {
      return {
        status: 'REVIEW',
        title: 'REVIEW — AMOUNT MISMATCH',
        message: `Payment ${exact.reference} is ${exact.amount.toFixed(2)} ETB, expected ${params.expectedAmountEtb.toFixed(2)} ETB. Supervisor must review.`,
        canOverride: true,
        matchedTx: exact,
        candidateMatches: [exact],
      };
    }

    // Age check
    const paidMs = Date.parse(exact.receivedAt);
    const ageMinutes = Number.isNaN(paidMs) ? 0 : Math.max(0, Math.round((nowMs - paidMs) / 60000));
    if (ageMinutes > maxAgeMin) {
      return {
        status: 'REVIEW',
        title: 'REVIEW — OLDER PAYMENT',
        message: `Payment ${exact.reference} arrived ${ageMinutes} min ago (limit is ${maxAgeMin} min). Supervisor must approve.`,
        canOverride: true,
        matchedTx: exact,
        candidateMatches: [exact],
        ageMinutes,
      };
    }

    return {
      status: 'VERIFIED',
      title: 'VERIFIED',
      message: `${exact.provider} ${exact.amount.toFixed(2)} ETB (${exact.reference}) confirmed unused and within ${maxAgeMin} min.`,
      canOverride: false,
      matchedTx: exact,
      candidateMatches: [exact],
      ageMinutes,
    };
  }

  // 2. Payer-name-only / partial lookup -> REVIEW if matched
  const nameMatches = sameProviderPayments.filter((p) => {
    const payerMatch = p.senderName.toLowerCase().includes(needleLower);
    const phoneMatch = p.senderPhone.toLowerCase().includes(needleLower);
    const amountMatch = Math.abs(p.amount - params.expectedAmountEtb) < 0.01;
    return (payerMatch || phoneMatch) && (params.expectedAmountEtb <= 0 || amountMatch);
  });

  if (nameMatches.length > 0) {
    const wrongCbe = nameMatches.find((p) => p.providerKey === 'cbe' && !p.companyIncome);
    if (wrongCbe && nameMatches.length === 1) {
      return {
        status: 'NOT_COMPANY_INCOME',
        title: 'NOT_COMPANY_INCOME',
        message:
          wrongCbe.rejectionReason ??
          `CBE receiving account does not end in ${companyCbeLast4}. Override is disabled.`,
        canOverride: false,
        matchedTx: wrongCbe,
        candidateMatches: nameMatches,
      };
    }

    return {
      status: 'REVIEW',
      title: nameMatches.length > 1 ? 'REVIEW — MULTIPLE MATCHES' : 'REVIEW — NAME MATCH ONLY',
      message:
        nameMatches.length > 1
          ? `Found ${nameMatches.length} matching ${providerDisplayName(params.provider)} payments. Supervisor must verify the exact transaction.`
          : `Matched by payer name only (no unique transaction ID). Supervisor approval required.`,
      canOverride: true,
      matchedTx: nameMatches[0],
      candidateMatches: nameMatches,
    };
  }

  return {
    status: 'NOT_FOUND',
    title: 'NOT_FOUND',
    message: 'No matching SMS payment found on the business phone. Customer screenshots are never proof of payment.',
    canOverride: false,
    matchedTx: null,
    candidateMatches: [],
  };
}

export function rankSmsMatches(
  transactions: ParsedSmsPayment[],
  expectedAmountEtb: number,
  preferredProvider: string | undefined,
  usedRefToSessionCode: Map<string, string>
): RankedSmsMatch[] {
  const prefKey = preferredProvider ? normalizeProviderKey(preferredProvider) : null;
  return transactions
    .map((tx) => {
      const diff = Math.round((tx.amount - expectedAmountEtb) * 100) / 100;
      const exactAmount = Math.abs(diff) < 0.01;
      const sameProvider = Boolean(prefKey && prefKey !== 'bank' && tx.providerKey === prefKey);
      const uniqueKey = buildPaymentUniqueKey(tx.providerKey, tx.reference);
      const usedBySessionCode =
        usedRefToSessionCode.get(uniqueKey) ??
        usedRefToSessionCode.get(tx.reference.toLowerCase()) ??
        null;
      return {
        tx,
        exactAmount,
        sameProvider,
        amountDiffEtb: diff,
        usedBySessionCode,
      };
    })
    .sort((a, b) => {
      const aAvail = a.usedBySessionCode ? 0 : 1;
      const bAvail = b.usedBySessionCode ? 0 : 1;
      const aValid = a.tx.companyIncome ? 1 : 0;
      const bValid = b.tx.companyIncome ? 1 : 0;
      const aScore =
        (aValid ? 8 : 0) +
        (a.exactAmount ? 4 : 0) +
        (a.sameProvider ? 2 : 0) +
        (a.exactAmount && aAvail ? 1 : 0);
      const bScore =
        (bValid ? 8 : 0) +
        (b.exactAmount ? 4 : 0) +
        (b.sameProvider ? 2 : 0) +
        (b.exactAmount && bAvail ? 1 : 0);
      if (bScore !== aScore) return bScore - aScore;
      return b.tx.receivedAt.localeCompare(a.tx.receivedAt);
    });
}
