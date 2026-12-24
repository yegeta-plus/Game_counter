import { useMemo, useState } from 'react';
import {
  AlertTriangle,
  Ban,
  CheckCircle2,
  Clock,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  XCircle,
} from 'lucide-react';
import { ReviewQueueItem, SessionEntity, isSessionActive } from '../types';
import { formatEtb } from '../lib/billing';
import { ConfirmedTransaction } from '../lib/firestoreSync';
import {
  captureIncomingSms,
  ClaimRecord,
  evaluatePaymentVerification,
  ParsedProvider,
  ParsedSmsPayment,
  SmsVerificationSettings,
  toParsedTransaction,
  VerificationResult,
} from '../lib/smsParser';

interface VerifyPaymentsViewProps {
  sessions: SessionEntity[];
  currency: string;
  confirmedTransactions: ConfirmedTransaction[];
  localSmsTransactions: ParsedSmsPayment[];
  claimedPaymentMap: Map<string, ClaimRecord>;
  loadingConfirmed: boolean;
  smsSettings: SmsVerificationSettings;
  reviewQueue: ReviewQueueItem[];
  onUpdateSmsSettings: (next: Partial<SmsVerificationSettings>) => void;
  onRefreshConfirmed: () => void;
  onSaveLocalSms: (tx: ParsedSmsPayment) => void;
  onVerifyWithSms: (params: {
    sessionId: string;
    tx: ParsedSmsPayment;
    overrideReason?: string;
  }) => void;
  onEnqueueReview: (item: Omit<ReviewQueueItem, 'id' | 'createdAtMs' | 'status'>) => void;
  onResolveReview: (params: {
    itemId: string;
    decision: 'approved' | 'rejected';
    reason: string;
    sessionId?: string | null;
  }) => void;
  onNotify: (message: string, tone: 'info' | 'error' | 'success') => void;
}

const SAMPLE_SMS = {
  telebirr: {
    sender: '127',
    raw: 'Dear PlusZone You have received ETB 140.00 from Abebe Kebede(2519****0000)  on 24/12/2026 20:30:34. Your transaction number is ABC123XYZ0. Your current E-Money Account balance is ETB 2,000.00. Thank you for using telebirr Ethio telecom',
  },
  cbe: {
    sender: 'CBE',
    raw: 'Dear PlusZone You have received ETB 40.00 from account 1********0000 (Sara Bekele) to your account 1********4559. Your current balance is ETB 1,000.00. Thanks for Banking with CBE. https://mbreciept.cbe.com.et/v2-TOKEN for feedback: https://example.com',
  },
  cbeWrong: {
    sender: 'CBE',
    raw: 'Dear PlusZone You have received ETB 40.00 from account 1********0000 (Sara Bekele) to your account 1********9999. Your current balance is ETB 1,000.00. Thanks for Banking with CBE. https://mbreciept.cbe.com.et/v2-WRONG99 for feedback: https://example.com',
  },
  ebirr: {
    sender: 'COOPayEBIRR',
    raw: '[-EBIRR-COOPay-] Ref:1234567890 Confirmed. ETB75 Received from Dawit Ali (900000000),Date: 22/12/26 21:29:59, your new A/C balance is ETB96.21 https://receipt.ebirr.com/coopay/TOKEN',
  },
};

export function VerifyPaymentsView({
  sessions,
  currency,
  confirmedTransactions,
  localSmsTransactions,
  claimedPaymentMap,
  loadingConfirmed,
  smsSettings,
  reviewQueue,
  onUpdateSmsSettings,
  onRefreshConfirmed,
  onSaveLocalSms,
  onVerifyWithSms,
  onEnqueueReview,
  onResolveReview,
  onNotify,
}: VerifyPaymentsViewProps) {
  const role = smsSettings.activeRole;

  // Cashier verification state
  const [provider, setProvider] = useState<ParsedProvider>('telebirr');
  const [amountInput, setAmountInput] = useState('');
  const [lookupInput, setLookupInput] = useState('');
  const [selectedSessionId, setSelectedSessionId] = useState('');
  const [result, setResult] = useState<VerificationResult | null>(null);

  // Supervisor resolution note per item
  const [resolutionNotes, setResolutionNotes] = useState<Record<string, string>>({});

  // Admin test forwarder state
  const [testSender, setTestSender] = useState('127');
  const [testRawSms, setTestRawSms] = useState('');
  const [lastCaptureMsg, setLastCaptureMsg] = useState<{
    tone: 'ok' | 'warn' | 'err';
    text: string;
  } | null>(null);
  const [rejectedCount, setRejectedCount] = useState(0);

  const allPayments = useMemo(() => {
    const map = new Map<string, ParsedSmsPayment>();
    localSmsTransactions.forEach((tx) => {
      map.set(`${tx.providerKey}:${tx.reference.toLowerCase()}`, tx);
    });
    confirmedTransactions.forEach((tx) => {
      const parsed = toParsedTransaction(tx, 'firestore', smsSettings.companyCbeLast4);
      map.set(`${parsed.providerKey}:${parsed.reference.toLowerCase()}`, parsed);
    });
    return Array.from(map.values()).sort((a, b) => b.receivedAt.localeCompare(a.receivedAt));
  }, [confirmedTransactions, localSmsTransactions, smsSettings.companyCbeLast4]);

  const unverifiedSessions = useMemo(
    () =>
      sessions
        .filter((s) => !s.smsVerified)
        .sort((a, b) => b.updatedAtMs - a.updatedAtMs)
        .slice(0, 40),
    [sessions]
  );

  const pendingReviews = useMemo(
    () => reviewQueue.filter((item) => item.status === 'pending'),
    [reviewQueue]
  );

  const handleCheck = () => {
    const amt = Number(amountInput.replace(/,/g, '').trim()) || 0;
    const evaluation = evaluatePaymentVerification({
      provider,
      expectedAmountEtb: amt,
      lookupIdOrName: lookupInput,
      payments: allPayments,
      claimedMap: claimedPaymentMap,
      maxPaymentAgeMinutes: smsSettings.maxPaymentAgeMinutes,
      companyCbeLast4: smsSettings.companyCbeLast4,
    });
    setResult(evaluation);
  };

  const handleClaimVerified = () => {
    if (!result?.matchedTx || result.status !== 'VERIFIED') return;
    if (!selectedSessionId) {
      onNotify('Select a session/sale to claim this payment.', 'error');
      return;
    }
    onVerifyWithSms({
      sessionId: selectedSessionId,
      tx: result.matchedTx,
    });
    setResult(null);
    setLookupInput('');
    setAmountInput('');
  };

  const handleSendToSupervisor = () => {
    if (!result) return;
    const session = sessions.find((s) => s.id === selectedSessionId) ?? null;
    onEnqueueReview({
      provider:
        provider === 'telebirr' ? 'telebirr' : provider === 'ebirr' ? 'EBIRR' : 'CBE',
      providerKey: provider,
      expectedAmountEtb: Number(amountInput.replace(/,/g, '')) || 0,
      lookupQuery: lookupInput.trim(),
      reason: result.message,
      reference: result.matchedTx?.reference,
      rawSms: result.matchedTx?.rawText,
      sessionId: session?.id ?? null,
      sessionCode: session?.sessionCode ?? null,
      requestedBy: smsSettings.cashierName || 'Counter Cashier',
    });
    setResult(null);
  };

  const handleRunForwarderTest = () => {
    const cap = captureIncomingSms({
      sender: testSender,
      rawSms: testRawSms,
      settings: smsSettings,
    });
    if (cap.status === 'UNKNOWN_SENDER') {
      setRejectedCount((c) => c + 1);
      setLastCaptureMsg({ tone: 'err', text: `REJECTED (UNKNOWN_SENDER): ${cap.error}` });
      return;
    }
    if (cap.status === 'NOT_COMPANY_INCOME') {
      setRejectedCount((c) => c + 1);
      if (cap.payment) onSaveLocalSms(cap.payment);
      setLastCaptureMsg({
        tone: 'err',
        text: `REJECTED (NOT_COMPANY_INCOME — no override): ${cap.error}`,
      });
      return;
    }
    if (cap.status === 'UNPARSED_REVIEW') {
      onEnqueueReview({
        provider: testSender,
        providerKey:
          testSender === '127' ? 'telebirr' : testSender.toUpperCase() === 'CBE' ? 'cbe' : 'ebirr',
        expectedAmountEtb: 0,
        lookupQuery: 'Unparsed SMS',
        reason: cap.error ?? 'Could not parse SMS text.',
        rawSms: testRawSms,
        requestedBy: 'SMS Forwarder',
      });
      setLastCaptureMsg({
        tone: 'warn',
        text: 'UNPARSED SMS: Saved to Supervisor Review Queue.',
      });
      return;
    }
    if (cap.payment) {
      onSaveLocalSms(cap.payment);
      setLastCaptureMsg({
        tone: 'ok',
        text: `PARSED ${cap.payment.provider} · ${formatEtb(cap.payment.amount, currency)} · ID: ${cap.payment.reference}${
          cap.payment.receiverLast4 ? ` · Acct ****${cap.payment.receiverLast4}` : ''
        }`,
      });
    }
  };

  return (
    <div className="space-y-5 max-w-4xl">
      {/* Header & Role Switcher */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-[#22302A] tracking-tight">Payment Verification</h1>
          <p className="text-xs text-[#5D6F66] mt-0.5">
            Verifies telebirr (127), CBE (****{smsSettings.companyCbeLast4}), and COOPayEBIRR SMS received on the business phone.
          </p>
        </div>
        <div className="flex items-center gap-1 bg-white border border-[#DCE8DF] rounded-xl p-1 w-fit">
          {([
            ['cashier', 'Cashier'],
            ['supervisor', `Supervisor${pendingReviews.length > 0 ? ` (${pendingReviews.length})` : ''}`],
            ['admin', 'Admin'],
          ] as ['cashier' | 'supervisor' | 'admin', string][]).map(([key, label]) => (
            <button
              key={key}
              type="button"
              onClick={() => onUpdateSmsSettings({ activeRole: key })}
              className={`min-h-[34px] px-3 rounded-lg text-xs font-semibold cursor-pointer ${
                role === key ? 'bg-[#2E9E5B] text-white' : 'text-[#5D6F66] hover:text-[#22302A]'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
      </div>

      {/* CASHIER SCREEN */}
      {role === 'cashier' && (
        <div className="space-y-4">
          <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="text-xs font-semibold text-[#5D6F66]">
                Customer screenshots are never proof of payment. Check received SMS only.
              </p>
              <button
                type="button"
                disabled={loadingConfirmed}
                onClick={onRefreshConfirmed}
                className="h-9 px-3 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1.5 disabled:opacity-50 cursor-pointer"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${loadingConfirmed ? 'animate-spin' : ''}`} />
                Sync SMS ({allPayments.length})
              </button>
            </div>

            {/* Provider selector */}
            <div className="grid grid-cols-3 gap-2">
              {([
                ['telebirr', 'telebirr (127)'],
                ['cbe', `CBE (****${smsSettings.companyCbeLast4})`],
                ['ebirr', 'COOPay EBIRR'],
              ] as [ParsedProvider, string][]).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => {
                    setProvider(key);
                    setResult(null);
                  }}
                  className={`min-h-[44px] rounded-xl border text-xs font-bold cursor-pointer ${
                    provider === key
                      ? 'bg-[#22302A] border-[#22302A] text-white'
                      : 'bg-[#F6FBF7] border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Amount ({currency})</span>
                <input
                  type="text"
                  inputMode="decimal"
                  value={amountInput}
                  onChange={(e) => setAmountInput(e.target.value)}
                  placeholder="e.g. 140.00"
                  className="mt-1 w-full h-11 px-3 rounded-xl border border-[#DCE8DF] font-mono text-sm focus:outline-none focus:border-[#2E9E5B]"
                />
              </label>
              <label className="block sm:col-span-2">
                <span className="text-xs font-semibold text-[#5D6F66]">
                  Transaction ID / Receipt Token or Payer Name
                </span>
                <input
                  type="text"
                  value={lookupInput}
                  onChange={(e) => setLookupInput(e.target.value)}
                  placeholder={
                    provider === 'telebirr'
                      ? 'e.g. ABC123XYZ0 or Abebe'
                      : provider === 'cbe'
                        ? 'e.g. v2-TOKEN or Sara'
                        : 'e.g. 1234567890 or Dawit'
                  }
                  className="mt-1 w-full h-11 px-3 rounded-xl border border-[#DCE8DF] font-mono text-sm focus:outline-none focus:border-[#2E9E5B]"
                />
              </label>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-[1fr_auto] gap-3 items-end">
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Attach to Sale / Session (optional)</span>
                <select
                  value={selectedSessionId}
                  onChange={(e) => setSelectedSessionId(e.target.value)}
                  className="mt-1 w-full h-11 px-3 rounded-xl border border-[#DCE8DF] bg-white text-sm"
                >
                  <option value="">Select session to claim...</option>
                  {unverifiedSessions.map((s) => (
                    <option key={s.id} value={s.id}>
                      {s.sessionCode} · {s.stationNameSnapshot} · {formatEtb(s.finalTotalEtb, currency)}
                      {isSessionActive(s.status) ? ' (Live)' : ''}
                    </option>
                  ))}
                </select>
              </label>
              <button
                type="button"
                onClick={handleCheck}
                className="min-h-[44px] px-6 rounded-xl bg-[#2E9E5B] hover:bg-[#27894E] text-white text-sm font-bold inline-flex items-center justify-center gap-2 cursor-pointer"
              >
                <Search className="w-4 h-4" />
                Check Payment
              </button>
            </div>
          </section>

          {/* LARGE COLOR-CODED RESULT BANNER */}
          {result && (
            <section
              className={`rounded-2xl border-2 p-6 space-y-3 ${
                result.status === 'VERIFIED'
                  ? 'bg-[#E6F6EC] border-[#2E9E5B] text-[#174A2B]'
                  : result.status === 'NOT_COMPANY_INCOME'
                    ? 'bg-[#FDECEB] border-[#D9433B] text-[#7A1E19]'
                    : result.status === 'ALREADY_USED'
                      ? 'bg-[#FFF4E5] border-[#D9822B] text-[#7A430D]'
                      : result.status === 'REVIEW'
                        ? 'bg-[#EBF3FE] border-[#2F7FD8] text-[#163F73]'
                        : 'bg-[#FDECEB]/60 border-[#D9433B]/60 text-[#5C1A16]'
              }`}
            >
              <div className="flex items-start gap-3">
                {result.status === 'VERIFIED' ? (
                  <CheckCircle2 className="w-9 h-9 text-[#2E9E5B] shrink-0" />
                ) : result.status === 'NOT_COMPANY_INCOME' ? (
                  <Ban className="w-9 h-9 text-[#D9433B] shrink-0" />
                ) : result.status === 'ALREADY_USED' ? (
                  <AlertTriangle className="w-9 h-9 text-[#D9822B] shrink-0" />
                ) : result.status === 'REVIEW' ? (
                  <Clock className="w-9 h-9 text-[#2F7FD8] shrink-0" />
                ) : (
                  <XCircle className="w-9 h-9 text-[#D9433B] shrink-0" />
                )}
                <div className="min-w-0 space-y-1">
                  <p className="text-2xl font-extrabold tracking-tight">{result.title}</p>
                  <p className="text-sm font-medium">{result.message}</p>
                  {result.matchedTx && (
                    <p className="text-xs font-mono opacity-85">
                      {result.matchedTx.provider} · {formatEtb(result.matchedTx.amount, currency)} · ID:{' '}
                      {result.matchedTx.reference}
                      {result.matchedTx.senderName ? ` · Payer: ${result.matchedTx.senderName}` : ''}
                      {result.matchedTx.receiverLast4 ? ` · Acct ****${result.matchedTx.receiverLast4}` : ''}
                    </p>
                  )}
                  {result.claimedBy && (
                    <p className="text-xs font-mono font-bold">
                      Original sale: {result.claimedBy.sessionCode} ({result.claimedBy.stationName}) · Cashier:{' '}
                      {result.claimedBy.cashierName} · {new Date(result.claimedBy.verifiedAtMs).toLocaleString()}
                    </p>
                  )}
                </div>
              </div>

              <div className="flex flex-wrap gap-2 pt-2">
                {result.status === 'VERIFIED' && (
                  <button
                    type="button"
                    onClick={handleClaimVerified}
                    className="min-h-[42px] px-5 rounded-xl bg-[#2E9E5B] text-white text-sm font-bold cursor-pointer"
                  >
                    Claim &amp; Mark Sale Verified
                  </button>
                )}
                {result.status === 'REVIEW' && result.canOverride && (
                  <button
                    type="button"
                    onClick={handleSendToSupervisor}
                    className="min-h-[42px] px-5 rounded-xl bg-[#2F7FD8] text-white text-sm font-bold cursor-pointer"
                  >
                    Send to Supervisor Review Queue
                  </button>
                )}
                {result.status === 'NOT_COMPANY_INCOME' && (
                  <p className="text-xs font-bold uppercase tracking-wide">
                    Blocked — Supervisor override disabled
                  </p>
                )}
              </div>
            </section>
          )}
        </div>
      )}

      {/* SUPERVISOR SCREEN */}
      {role === 'supervisor' && (
        <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
          <div className="flex items-center gap-2">
            <ShieldAlert className="w-5 h-5 text-[#2F7FD8]" />
            <div>
              <h2 className="text-sm font-bold text-[#22302A]">Supervisor Review Queue</h2>
              <p className="text-xs text-[#5D6F66]">
                Payer-name matches, multiple matches, older payments (&gt;{smsSettings.maxPaymentAgeMinutes}m), and unparsed SMS. Every decision is audited.
              </p>
            </div>
          </div>

          {reviewQueue.length === 0 ? (
            <p className="text-xs text-[#5D6F66] py-8 text-center">No items in the review queue.</p>
          ) : (
            <div className="space-y-3">
              {reviewQueue.map((item) => {
                const noteVal = resolutionNotes[item.id] ?? '';
                return (
                  <article
                    key={item.id}
                    className={`rounded-xl border p-4 space-y-2.5 text-xs ${
                      item.status === 'pending'
                        ? 'border-[#2F7FD8]/40 bg-[#F6FBF7]'
                        : 'border-[#DCE8DF] bg-white opacity-75'
                    }`}
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="font-bold text-[#22302A]">
                        {item.provider} · {item.expectedAmountEtb > 0 ? formatEtb(item.expectedAmountEtb, currency) : 'Unparsed'} ·{' '}
                        <span className="font-mono">{item.lookupQuery || item.reference || 'SMS'}</span>
                      </span>
                      <span
                        className={`font-bold uppercase ${
                          item.status === 'approved'
                            ? 'text-[#2E9E5B]'
                            : item.status === 'rejected'
                              ? 'text-[#D9433B]'
                              : 'text-[#2F7FD8]'
                        }`}
                      >
                        {item.status}
                      </span>
                    </div>
                    <p className="text-[#22302A]">{item.reason}</p>
                    {item.rawSms && (
                      <p className="font-mono text-[11px] bg-white border border-[#DCE8DF] rounded-lg p-2 break-words text-[#5D6F66]">
                        {item.rawSms}
                      </p>
                    )}
                    <p className="text-[11px] text-[#5D6F66] font-mono">
                      Requested by {item.requestedBy}
                      {item.sessionCode ? ` · Sale ${item.sessionCode}` : ''} ·{' '}
                      {new Date(item.createdAtMs).toLocaleString()}
                    </p>

                    {item.status === 'pending' ? (
                      <div className="flex flex-wrap items-center gap-2 pt-1">
                        <input
                          type="text"
                          value={noteVal}
                          onChange={(e) =>
                            setResolutionNotes((prev) => ({ ...prev, [item.id]: e.target.value }))
                          }
                          placeholder="Reason for approve/reject (audited)"
                          className="flex-1 min-w-[200px] h-9 px-3 rounded-lg border border-[#DCE8DF] bg-white text-xs"
                        />
                        <button
                          type="button"
                          onClick={() =>
                            onResolveReview({
                              itemId: item.id,
                              decision: 'approved',
                              reason: noteVal.trim() || 'Supervisor approved review item',
                              sessionId: item.sessionId,
                            })
                          }
                          className="h-9 px-3.5 rounded-lg bg-[#2E9E5B] text-white font-semibold cursor-pointer"
                        >
                          Approve
                        </button>
                        <button
                          type="button"
                          onClick={() =>
                            onResolveReview({
                              itemId: item.id,
                              decision: 'rejected',
                              reason: noteVal.trim() || 'Supervisor rejected review item',
                              sessionId: item.sessionId,
                            })
                          }
                          className="h-9 px-3.5 rounded-lg bg-[#D9433B] text-white font-semibold cursor-pointer"
                        >
                          Reject
                        </button>
                      </div>
                    ) : (
                      <p className="text-[11px] text-[#5D6F66]">
                        Resolved by <strong>{item.resolvedBy}</strong>: {item.resolutionNote}
                      </p>
                    )}
                  </article>
                );
              })}
            </div>
          )}
        </section>
      )}

      {/* ADMIN SCREEN */}
      {role === 'admin' && (
        <div className="space-y-4">
          <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
            <div className="flex items-center gap-2">
              <ShieldCheck className="w-5 h-5 text-[#2E9E5B]" />
              <h2 className="text-sm font-bold text-[#22302A]">Admin Rules &amp; Forwarder Settings</h2>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">CBE receiving last 4</span>
                <input
                  type="text"
                  maxLength={4}
                  value={smsSettings.companyCbeLast4}
                  onChange={(e) =>
                    onUpdateSmsSettings({
                      companyCbeLast4: e.target.value.replace(/\D/g, '').slice(0, 4),
                    })
                  }
                  placeholder="4559"
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-sm"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Max age (minutes)</span>
                <input
                  type="number"
                  min={1}
                  max={1440}
                  value={smsSettings.maxPaymentAgeMinutes}
                  onChange={(e) =>
                    onUpdateSmsSettings({
                      maxPaymentAgeMinutes: Math.max(1, Math.min(1440, Number(e.target.value) || 15)),
                    })
                  }
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-sm"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Allowed senders CSV</span>
                <input
                  type="text"
                  value={smsSettings.allowedSenders.join(', ')}
                  onChange={(e) =>
                    onUpdateSmsSettings({
                      allowedSenders: e.target.value
                        .split(',')
                        .map((s) => s.trim())
                        .filter(Boolean),
                    })
                  }
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-xs"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Current cashier name</span>
                <input
                  type="text"
                  value={smsSettings.cashierName}
                  onChange={(e) => onUpdateSmsSettings({ cashierName: e.target.value })}
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm"
                />
              </label>
            </div>

            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 pt-1">
              {[
                { label: 'Synced (Firestore)', value: String(confirmedTransactions.length) },
                { label: 'Captured local', value: String(localSmsTransactions.length) },
                { label: 'Pending review', value: String(pendingReviews.length) },
                { label: 'Rejected tests', value: String(rejectedCount) },
              ].map((stat) => (
                <div key={stat.label} className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-3">
                  <p className="text-[11px] text-[#5D6F66]">{stat.label}</p>
                  <p className="font-mono text-lg font-bold text-[#22302A] mt-0.5 tabular-nums">{stat.value}</p>
                </div>
              ))}
            </div>
          </section>

          {/* Forwarder Capture Simulator */}
          <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-3">
            <h3 className="text-sm font-bold text-[#22302A]">Test Incoming SMS Forwarder</h3>
            <p className="text-xs text-[#5D6F66]">
              Only senders <span className="font-mono">127</span>, <span className="font-mono">CBE</span>, and{' '}
              <span className="font-mono">COOPayEBIRR</span> are accepted. CBE requires receiving account ending in{' '}
              <span className="font-mono">{smsSettings.companyCbeLast4}</span>.
            </p>
            <div className="flex flex-wrap gap-1.5">
              {([
                ['Sample telebirr', SAMPLE_SMS.telebirr],
                ['Sample CBE (4559)', SAMPLE_SMS.cbe],
                ['Wrong CBE (9999)', SAMPLE_SMS.cbeWrong],
                ['Sample EBIRR', SAMPLE_SMS.ebirr],
                ['Unknown Sender', { sender: '0911999999', raw: SAMPLE_SMS.telebirr.raw }],
              ] as [string, { sender: string; raw: string }][]).map(([label, sample]) => (
                <button
                  key={label}
                  type="button"
                  onClick={() => {
                    setTestSender(sample.sender);
                    setTestRawSms(sample.raw);
                    setLastCaptureMsg(null);
                  }}
                  className="h-8 px-2.5 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] text-[11px] font-semibold text-[#22302A] cursor-pointer"
                >
                  {label}
                </button>
              ))}
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-[160px_1fr] gap-2.5">
              <input
                type="text"
                value={testSender}
                onChange={(e) => setTestSender(e.target.value)}
                placeholder="Sender (e.g. 127)"
                className="h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-xs"
              />
              <button
                type="button"
                onClick={handleRunForwarderTest}
                className="h-10 px-4 rounded-lg bg-[#22302A] text-white text-xs font-semibold sm:w-fit cursor-pointer"
              >
                Simulate Capture &amp; Parse
              </button>
            </div>
            <textarea
              rows={3}
              value={testRawSms}
              onChange={(e) => setTestRawSms(e.target.value)}
              placeholder="Paste raw SMS body from business phone..."
              className="w-full p-3 rounded-xl border border-[#DCE8DF] text-xs font-mono text-[#22302A]"
            />
            {lastCaptureMsg && (
              <p
                className={`text-xs font-semibold rounded-xl px-3.5 py-2.5 border ${
                  lastCaptureMsg.tone === 'ok'
                    ? 'bg-[#E6F6EC] border-[#2E9E5B]/40 text-[#174A2B]'
                    : lastCaptureMsg.tone === 'warn'
                      ? 'bg-[#FFF4E5] border-[#D9822B]/40 text-[#7A430D]'
                      : 'bg-[#FDECEB] border-[#D9433B]/40 text-[#7A1E19]'
                }`}
              >
                {lastCaptureMsg.text}
              </p>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
