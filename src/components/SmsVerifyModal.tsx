import { useEffect, useMemo, useState } from 'react';
import { CheckCircle2, MessageSquareText, RefreshCw, ShieldAlert, X } from 'lucide-react';
import { SessionEntity, WalletEntity } from '../types';
import { formatEtb } from '../lib/billing';
import { ConfirmedTransaction } from '../lib/firestoreSync';
import {
  ParsedSmsPayment,
  parsePaymentSms,
  rankSmsMatches,
  toParsedTransaction,
} from '../lib/smsParser';

interface SmsVerifyModalProps {
  session: SessionEntity;
  wallet: WalletEntity | null;
  expectedAmountEtb: number;
  currency: string;
  confirmedTransactions: ConfirmedTransaction[];
  localSmsTransactions: ParsedSmsPayment[];
  loadingConfirmed: boolean;
  usedRefToSessionCode: Map<string, string>;
  companyCbeLast4?: string;
  onRefreshConfirmed: () => void;
  onSaveLocalSms: (tx: ParsedSmsPayment) => void;
  onVerifyWithSms: (params: {
    sessionId: string;
    tx: ParsedSmsPayment;
  }) => void;
  onFlagPendingErp: (sessionId: string, expectedAmountEtb: number, wallet: WalletEntity | null) => void;
  onClose: () => void;
}

export function SmsVerifyModal({
  session,
  wallet,
  expectedAmountEtb,
  currency,
  confirmedTransactions,
  localSmsTransactions,
  loadingConfirmed,
  usedRefToSessionCode,
  companyCbeLast4 = '4559',
  onRefreshConfirmed,
  onSaveLocalSms,
  onVerifyWithSms,
  onFlagPendingErp,
  onClose,
}: SmsVerifyModalProps) {
  const [tab, setTab] = useState<'synced' | 'paste'>('synced');
  const [smsText, setSmsText] = useState('');

  useEffect(() => {
    // Automatically refresh synced SMS confirmations right after opening post-payment
    onRefreshConfirmed();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [session.id]);

  const parsedInput = useMemo(
    () => parsePaymentSms(smsText, { companyCbeLast4 }),
    [smsText, companyCbeLast4]
  );

  const combinedTransactions = useMemo(() => {
    const byRef = new Map<string, ParsedSmsPayment>();
    localSmsTransactions.forEach((tx) => byRef.set(tx.reference.toLowerCase(), tx));
    confirmedTransactions.forEach((tx) => {
      const converted = toParsedTransaction(tx, 'firestore', companyCbeLast4);
      byRef.set(converted.reference.toLowerCase(), converted);
    });
    return Array.from(byRef.values());
  }, [confirmedTransactions, localSmsTransactions, companyCbeLast4]);

  const rankedMatches = useMemo(
    () =>
      rankSmsMatches(
        combinedTransactions,
        expectedAmountEtb,
        wallet?.name ?? wallet?.id,
        usedRefToSessionCode
      ),
    [combinedTransactions, expectedAmountEtb, wallet, usedRefToSessionCode]
  );

  const exactMatchCount = rankedMatches.filter((m) => m.exactAmount && !m.usedBySessionCode).length;

  const handleConfirmPasted = () => {
    if (!parsedInput) return;
    onSaveLocalSms(parsedInput);
    onVerifyWithSms({ sessionId: session.id, tx: parsedInput });
    onClose();
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-[#22302A]/50 p-0 sm:p-4"
      onClick={onClose}
    >
      <div
        className="w-full sm:max-w-xl bg-white border border-[#DCE8DF] rounded-t-2xl sm:rounded-2xl max-h-[92vh] overflow-y-auto"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-3 px-5 py-4 border-b border-[#DCE8DF]">
          <div>
            <h2 className="text-lg font-bold text-[#22302A]">Verify Digital Payment</h2>
            <p className="text-xs text-[#5D6F66] font-mono tabular-nums mt-0.5">
              {session.sessionCode} · {session.stationNameSnapshot} · {wallet?.name ?? 'Digital'} ·{' '}
              <span className="font-bold text-[#22302A]">{formatEtb(expectedAmountEtb, currency)}</span>
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close SMS verification"
            className="w-9 h-9 rounded-lg flex items-center justify-center text-[#5D6F66] hover:bg-[#F6FBF7] cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-4">
          {session.smsVerified && (
            <div className="bg-[#E6F6EC] border border-[#2E9E5B]/30 rounded-xl px-3.5 py-2.5 flex items-center gap-2 text-xs text-[#22302A]">
              <CheckCircle2 className="w-4 h-4 text-[#2E9E5B] shrink-0" />
              <span>
                Already verified with <strong>{session.smsVerificationProvider}</strong>{' '}
                <span className="font-mono">({session.smsVerificationRef})</span>
              </span>
            </div>
          )}

          {/* Switch between synced Firestore feed and manual SMS paste */}
          <div className="grid grid-cols-2 gap-1 bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-1">
            <button
              type="button"
              onClick={() => setTab('synced')}
              className={`min-h-[38px] rounded-lg text-xs font-semibold cursor-pointer ${
                tab === 'synced' ? 'bg-[#2E9E5B] text-white' : 'text-[#5D6F66] hover:text-[#22302A]'
              }`}
            >
              Synced SMS ({combinedTransactions.length})
            </button>
            <button
              type="button"
              onClick={() => setTab('paste')}
              className={`min-h-[38px] rounded-lg text-xs font-semibold cursor-pointer ${
                tab === 'paste' ? 'bg-[#2E9E5B] text-white' : 'text-[#5D6F66] hover:text-[#22302A]'
              }`}
            >
              Paste Bank SMS
            </button>
          </div>

          {tab === 'synced' ? (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <p className="text-xs text-[#5D6F66]">
                  {exactMatchCount > 0
                    ? `${exactMatchCount} unlinked exact match(es) found for ${formatEtb(expectedAmountEtb, currency)}.`
                    : 'Checking Telebirr, E-birr, and CBE parsed SMS messages.'}
                </p>
                <button
                  type="button"
                  disabled={loadingConfirmed}
                  onClick={onRefreshConfirmed}
                  className="h-8 px-2.5 rounded-lg border border-[#DCE8DF] bg-white hover:border-[#2E9E5B] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1 disabled:opacity-50 cursor-pointer shrink-0"
                >
                  <RefreshCw className={`w-3.5 h-3.5 ${loadingConfirmed ? 'animate-spin' : ''}`} />
                  Refresh
                </button>
              </div>

              {rankedMatches.length === 0 ? (
                <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-6 text-center space-y-2">
                  <MessageSquareText className="w-6 h-6 text-[#5D6F66] mx-auto" />
                  <p className="text-xs font-semibold text-[#22302A]">No synced SMS notifications yet</p>
                  <p className="text-[11px] text-[#5D6F66]">
                    Paste the Telebirr, E-birr, or CBE SMS text directly using the Paste Bank SMS tab, or flag this payment for ERP review.
                  </p>
                </div>
              ) : (
                <div className="space-y-2 max-h-[300px] overflow-y-auto pr-0.5">
                  {rankedMatches.slice(0, 15).map(({ tx, exactAmount, sameProvider, amountDiffEtb, usedBySessionCode }) => {
                    const isUsedByOther = Boolean(usedBySessionCode && usedBySessionCode !== session.sessionCode);
                    return (
                      <div
                        key={`${tx.source}_${tx.reference}`}
                        className={`rounded-xl border p-3 flex flex-wrap items-center justify-between gap-2.5 text-xs ${
                          exactAmount && !isUsedByOther
                            ? 'border-[#2E9E5B] bg-[#E6F6EC]/50'
                            : 'border-[#DCE8DF] bg-white'
                        }`}
                      >
                        <div className="min-w-0 flex-1 space-y-0.5">
                          <div className="flex items-center gap-2 flex-wrap">
                            <span className="font-bold text-[#22302A]">{tx.provider}</span>
                            {exactAmount && !isUsedByOther && (
                              <span className="text-[11px] font-bold text-[#2E9E5B]">Exact match</span>
                            )}
                            {sameProvider && !exactAmount && (
                              <span className="text-[11px] font-semibold text-[#2F7FD8]">Same wallet</span>
                            )}
                            {isUsedByOther && (
                              <span className="text-[11px] font-semibold text-[#D9822B]">
                                Used by {usedBySessionCode}
                              </span>
                            )}
                          </div>
                          <p className="font-mono text-[11px] text-[#5D6F66] truncate">
                            {tx.reference}
                            {tx.senderName ? ` · ${tx.senderName}` : ''}
                            {tx.source === 'pasted_sms' ? ' · Local SMS' : ''}
                          </p>
                          {!exactAmount && (
                            <p className="text-[11px] text-[#D9433B] font-mono tabular-nums">
                              Diff: {amountDiffEtb > 0 ? '+' : ''}
                              {formatEtb(amountDiffEtb, currency)}
                            </p>
                          )}
                        </div>
                        <div className="flex items-center gap-2.5 shrink-0">
                          <span className="font-mono font-bold text-[#22302A] tabular-nums">
                            {formatEtb(tx.amount, tx.currency || currency)}
                          </span>
                          <button
                            type="button"
                            disabled={isUsedByOther}
                            onClick={() => {
                              onVerifyWithSms({ sessionId: session.id, tx });
                              onClose();
                            }}
                            className={`h-8 px-3 rounded-lg text-xs font-semibold cursor-pointer disabled:opacity-40 ${
                              exactAmount
                                ? 'bg-[#2E9E5B] text-white'
                                : 'border border-[#DCE8DF] bg-white text-[#22302A] hover:border-[#2E9E5B]'
                            }`}
                          >
                            Verify
                          </button>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          ) : (
            <div className="space-y-3">
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">
                  Paste Telebirr, E-birr, or CBE SMS notification
                </span>
                <textarea
                  rows={4}
                  value={smsText}
                  onChange={(e) => setSmsText(e.target.value)}
                  placeholder="e.g. You have received ETB 60.00 from Abebe Kebede on 24/12/2026 09:45. Your transaction number is BL12AB34CD."
                  className="mt-1.5 w-full p-3 rounded-xl border border-[#DCE8DF] text-xs leading-relaxed text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
                />
              </label>

              {smsText.trim().length > 0 && !parsedInput && (
                <p className="text-xs text-[#D9433B]">
                  Could not find a valid ETB amount in this message. Include the full SMS text (e.g. "ETB 60.00").
                </p>
              )}

              {parsedInput && (() => {
                const diff = Math.round((parsedInput.amount - expectedAmountEtb) * 100) / 100;
                const matched = Math.abs(diff) < 0.01;
                const usedBy = usedRefToSessionCode.get(parsedInput.reference.toLowerCase());
                const conflict = Boolean(usedBy && usedBy !== session.sessionCode);
                return (
                  <div
                    className={`rounded-xl border p-3.5 space-y-2 text-xs ${
                      matched && !conflict
                        ? 'border-[#2E9E5B] bg-[#E6F6EC]/60'
                        : 'border-[#D9822B] bg-[#FFF8EB]'
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-bold text-[#22302A]">{parsedInput.provider} SMS Parsed</span>
                      <span className="font-mono font-bold text-[#22302A] tabular-nums">
                        {formatEtb(parsedInput.amount, currency)}
                      </span>
                    </div>
                    <p className="font-mono text-[11px] text-[#5D6F66] break-all">
                      Ref: {parsedInput.reference}
                      {parsedInput.senderName ? ` · From: ${parsedInput.senderName}` : ''}
                      {parsedInput.senderPhone ? ` · ${parsedInput.senderPhone}` : ''}
                    </p>
                    {!parsedInput.companyIncome ? (
                      <p className="text-[11px] font-bold text-[#D9433B]">
                        NOT_COMPANY_INCOME: {parsedInput.rejectionReason} Override is disabled.
                      </p>
                    ) : conflict ? (
                      <p className="text-[11px] font-semibold text-[#D9433B]">
                        ALREADY_USED: This reference is already linked to session {usedBy}.
                      </p>
                    ) : matched ? (
                      <p className="text-[11px] font-semibold text-[#2E9E5B]">
                        Exact amount match with {formatEtb(expectedAmountEtb, currency)}.
                      </p>
                    ) : (
                      <p className="text-[11px] font-semibold text-[#D9822B]">
                        Amount differs by {diff > 0 ? '+' : ''}
                        {formatEtb(diff, currency)} from expected {formatEtb(expectedAmountEtb, currency)}.
                      </p>
                    )}
                    <button
                      type="button"
                      disabled={conflict || !parsedInput.companyIncome}
                      onClick={handleConfirmPasted}
                      className="w-full min-h-[40px] rounded-lg bg-[#2E9E5B] hover:bg-[#27894E] text-white text-xs font-semibold disabled:opacity-40 cursor-pointer"
                    >
                      Verify Payment with Parsed SMS
                    </button>
                  </div>
                );
              })()}
            </div>
          )}

          {/* Footer actions */}
          <div className="flex flex-wrap items-center justify-between gap-2 pt-3 border-t border-[#DCE8DF]">
            <button
              type="button"
              onClick={() => {
                onFlagPendingErp(session.id, expectedAmountEtb, wallet);
                onClose();
              }}
              className="min-h-[40px] px-3.5 rounded-xl border border-[#D9822B]/40 text-[#D9822B] hover:bg-[#FFF8EB] text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer"
            >
              <ShieldAlert className="w-3.5 h-3.5" />
              No SMS Yet — Flag in ERP
            </button>
            <button
              type="button"
              onClick={onClose}
              className="min-h-[40px] px-4 rounded-xl border border-[#DCE8DF] text-xs font-semibold text-[#5D6F66] hover:bg-[#F6FBF7] cursor-pointer"
            >
              Skip for Now
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
