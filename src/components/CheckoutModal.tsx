import { useMemo, useState } from 'react';
import { X } from 'lucide-react';
import {
  CustomerEntity,
  LOSER_PAYS_LABELS,
  LoserPaysTarget,
  SessionEntity,
  SessionExtraEntity,
  WalletEntity,
} from '../types';
import { formatDuration, formatEtb, roundCurrency } from '../lib/billing';
import { computeLiveActiveSeconds, getLiveBreakdown } from '../lib/stateMachine';

interface CheckoutModalProps {
  session: SessionEntity;
  extras: SessionExtraEntity[];
  wallets: WalletEntity[];
  customers: CustomerEntity[];
  nowMs: number;
  currency: string;
  onConfirm: (params: {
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
  }) => boolean;
  onClose: () => void;
}

export function CheckoutModal({
  session,
  extras,
  wallets,
  customers,
  nowMs,
  currency,
  onConfirm,
  onClose,
}: CheckoutModalProps) {
  const [status, setStatus] = useState<'PAID' | 'PARTIALLY_PAID' | 'UNPAID'>('PAID');
  const [walletId, setWalletId] = useState<string>(wallets[0]?.id ?? '');
  const [overrideInput, setOverrideInput] = useState<string>(
    session.manualTotalOverrideEtb !== null ? String(session.manualTotalOverrideEtb) : ''
  );
  const [partialInput, setPartialInput] = useState<string>('');
  const [loserPays, setLoserPays] = useState<LoserPaysTarget>(session.loserPaysTarget);
  const [selectedCustomerId, setSelectedCustomerId] = useState<string>(session.customerId ?? '');
  const [customerName, setCustomerName] = useState<string>(session.customerNameSnapshot);
  const [customerPhone, setCustomerPhone] = useState<string>(session.customerPhoneSnapshot);
  const [notes, setNotes] = useState<string>(session.notes);
  const [sendToErpPending, setSendToErpPending] = useState(false);

  const liveElapsed = computeLiveActiveSeconds(
    session.accumulatedActiveSeconds,
    session.status,
    session.runningSinceEpochMs,
    nowMs
  );
  const parsedOverride =
    overrideInput.trim() === '' ? null : Math.max(0, roundCurrency(Number(overrideInput) || 0));

  const breakdown = useMemo(
    () => getLiveBreakdown({ ...session, manualTotalOverrideEtb: parsedOverride }, nowMs),
    [session, parsedOverride, nowMs]
  );

  const netDue = roundCurrency(Math.max(0, breakdown.finalTotalEtb - session.prepaidDepositEtb));
  const refundEtb = breakdown.refundEtb;
  const parsedPartial = roundCurrency(Number(partialInput) || 0);
  const effectivePayNow = status === 'PAID' ? netDue : status === 'UNPAID' ? 0 : parsedPartial;
  const remainingAfter = roundCurrency(Math.max(0, netDue - effectivePayNow));

  const needsCustomer = status !== 'PAID';
  const hasCustomer = Boolean(selectedCustomerId || customerName.trim() || customerPhone.trim());
  const invalidPartial = status === 'PARTIALLY_PAID' && (parsedPartial <= 0 || parsedPartial > netDue + 0.001);

  const handleSubmit = () => {
    const ok = onConfirm({
      sessionId: session.id,
      status,
      walletId,
      paymentAmountEtb: effectivePayNow,
      manualTotalOverrideEtb: parsedOverride,
      loserPaysTarget: loserPays,
      customerId: selectedCustomerId || null,
      customerName,
      customerPhone,
      notes,
      sendToErpPending,
    });
    if (ok) onClose();
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-[#22302A]/45 p-0 sm:p-4"
      onClick={onClose}
    >
      <div
        className="w-full sm:max-w-xl bg-white border border-[#DCE8DF] rounded-t-2xl sm:rounded-2xl max-h-[92vh] overflow-y-auto"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-3 px-5 py-4 border-b border-[#DCE8DF]">
          <div>
            <h2 className="text-lg font-bold text-[#22302A]">Checkout · {session.stationNameSnapshot}</h2>
            <p className="text-xs text-[#5D6F66] font-mono tabular-nums">
              {session.sessionCode} · {session.activityNameSnapshot} · {formatDuration(liveElapsed)}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close checkout"
            className="w-9 h-9 rounded-lg flex items-center justify-center text-[#5D6F66] hover:bg-[#F6FBF7] cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-4">
          {/* Breakdown */}
          <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-4 space-y-1.5 text-xs">
            <div className="flex justify-between">
              <span className="text-[#5D6F66]">Matches / Game charge ({session.matchCount}g)</span>
              <span className="font-mono text-[#22302A] tabular-nums">
                {formatEtb(breakdown.gameChargeEtb, currency)}
              </span>
            </div>
            <div className="flex justify-between">
              <span className="text-[#5D6F66]">Timed charge ({formatDuration(liveElapsed)})</span>
              <span className="font-mono text-[#22302A] tabular-nums">
                {formatEtb(breakdown.timedChargeEtb, currency)}
              </span>
            </div>
            {breakdown.lockedSegmentChargeEtb > 0 && (
              <div className="flex justify-between">
                <span className="text-[#5D6F66]">Previous segment (locked)</span>
                <span className="font-mono text-[#22302A] tabular-nums">
                  {formatEtb(breakdown.lockedSegmentChargeEtb, currency)}
                </span>
              </div>
            )}
            <div className="flex justify-between">
              <span className="text-[#5D6F66]">Extras ({extras.length} items)</span>
              <span className="font-mono text-[#22302A] tabular-nums">
                {formatEtb(breakdown.extrasTotalEtb, currency)}
              </span>
            </div>
            <div className="flex justify-between pt-2 border-t border-[#DCE8DF] text-sm font-bold">
              <span className="text-[#22302A]">Final total</span>
              <span className="font-mono text-[#22302A] tabular-nums">
                {formatEtb(breakdown.finalTotalEtb, currency)}
              </span>
            </div>
            {session.prepaidDepositEtb > 0 && (
              <div className="flex justify-between text-[#2E9E5B]">
                <span>Prepaid deposit applied</span>
                <span className="font-mono tabular-nums">−{formatEtb(session.prepaidDepositEtb, currency)}</span>
              </div>
            )}
            <div className="flex justify-between pt-1.5 border-t border-[#DCE8DF] text-sm font-bold">
              <span className="text-[#22302A]">{refundEtb > 0 ? 'Refund to customer' : 'Balance due now'}</span>
              <span
                className={`font-mono tabular-nums ${refundEtb > 0 ? 'text-[#2E9E5B]' : 'text-[#22302A]'}`}
              >
                {formatEtb(refundEtb > 0 ? refundEtb : netDue, currency)}
              </span>
            </div>
          </div>

          {/* Override + Loser pays */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <label className="block">
              <span className="text-xs font-semibold text-[#5D6F66]">Manual total override ({currency})</span>
              <input
                type="number"
                min="0"
                step="0.5"
                value={overrideInput}
                onChange={(e) => setOverrideInput(e.target.value)}
                placeholder={`Auto (${breakdown.subtotalEtb.toFixed(2)})`}
                className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
              />
            </label>
            <label className="block">
              <span className="text-xs font-semibold text-[#5D6F66]">Who pays</span>
              <select
                value={loserPays}
                onChange={(e) => setLoserPays(e.target.value as LoserPaysTarget)}
                className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] bg-white text-sm text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
              >
                {(Object.keys(LOSER_PAYS_LABELS) as LoserPaysTarget[]).map((k) => (
                  <option key={k} value={k}>
                    {LOSER_PAYS_LABELS[k]}
                  </option>
                ))}
              </select>
            </label>
          </div>

          {/* Payment status */}
          <div>
            <p className="text-xs font-semibold text-[#5D6F66] mb-2">Payment status</p>
            <div className="grid grid-cols-3 gap-2">
              {([
                ['PAID', 'Paid'],
                ['PARTIALLY_PAID', 'Partial'],
                ['UNPAID', 'Unpaid (Credit)'],
              ] as const).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => setStatus(key)}
                  className={`min-h-[42px] rounded-xl border text-xs font-semibold cursor-pointer transition-colors ${
                    status === key
                      ? key === 'UNPAID'
                        ? 'bg-[#D9433B] border-[#D9433B] text-white'
                        : key === 'PARTIALLY_PAID'
                          ? 'bg-[#D9822B] border-[#D9822B] text-white'
                          : 'bg-[#2E9E5B] border-[#2E9E5B] text-white'
                      : 'bg-white border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          {status === 'PARTIALLY_PAID' && (
            <label className="block">
              <span className="text-xs font-semibold text-[#5D6F66]">
                Amount paid now ({currency}, max {netDue.toFixed(2)})
              </span>
              <input
                type="number"
                min="0"
                step="0.5"
                value={partialInput}
                onChange={(e) => setPartialInput(e.target.value)}
                placeholder="Enter partial amount"
                className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
              />
              <span className="text-xs text-[#5D6F66] mt-1 block">
                Remaining on credit:{' '}
                <span className="font-mono font-semibold text-[#D9433B] tabular-nums">
                  {formatEtb(remainingAfter, currency)}
                </span>
              </span>
            </label>
          )}

          {/* Wallet selector */}
          {status !== 'UNPAID' && (
            <div>
              <p className="text-xs font-semibold text-[#5D6F66] mb-2">Wallet</p>
              <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                {wallets.map((w) => (
                  <button
                    key={w.id}
                    type="button"
                    onClick={() => setWalletId(w.id)}
                    className={`min-h-[40px] px-3 rounded-lg border text-xs font-semibold cursor-pointer transition-colors ${
                      walletId === w.id
                        ? 'bg-[#22302A] border-[#22302A] text-white'
                        : 'bg-[#F6FBF7] border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                    }`}
                  >
                    {w.name}
                  </button>
                ))}
              </div>
            </div>
          )}

          {/* Customer section */}
          <div className="border-t border-[#DCE8DF] pt-3 space-y-2.5">
            <div className="flex items-center justify-between">
              <p className="text-xs font-semibold text-[#5D6F66]">
                Customer {needsCustomer ? '(required for credit)' : '(optional)'}
              </p>
              {customers.length > 0 && (
                <select
                  value={selectedCustomerId}
                  onChange={(e) => {
                    const id = e.target.value;
                    setSelectedCustomerId(id);
                    const found = customers.find((c) => c.id === id);
                    if (found) {
                      setCustomerName(found.name);
                      setCustomerPhone(found.phone);
                    }
                  }}
                  className="h-8 px-2 rounded-lg border border-[#DCE8DF] text-xs bg-white text-[#22302A]"
                >
                  <option value="">Existing customer...</option>
                  {customers.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.name} {c.phone ? `(${c.phone})` : ''}
                    </option>
                  ))}
                </select>
              )}
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              <input
                type="text"
                value={customerName}
                onChange={(e) => {
                  setCustomerName(e.target.value);
                  setSelectedCustomerId('');
                }}
                placeholder="Customer name"
                className="h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
              />
              <input
                type="tel"
                value={customerPhone}
                onChange={(e) => {
                  setCustomerPhone(e.target.value);
                  setSelectedCustomerId('');
                }}
                placeholder="Phone (e.g. 09...)"
                className="h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
              />
            </div>
            {needsCustomer && !hasCustomer && (
              <p className="text-xs text-[#D9433B]">Enter a customer name or phone to track credit balance.</p>
            )}
          </div>

          {/* Notes */}
          <input
            type="text"
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
            placeholder="Optional session note"
            className="w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
          />

          {/* Optional ERP Pending Payment Queue */}
          <label className="flex items-start gap-2.5 text-xs text-[#22302A] bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl px-3 py-2.5 cursor-pointer">
            <input
              type="checkbox"
              checked={sendToErpPending}
              onChange={(e) => setSendToErpPending(e.target.checked)}
              className="mt-0.5 w-4 h-4 accent-[#2E9E5B] shrink-0"
            />
            <span>
              <span className="font-semibold">Send to ERP pending confirmation</span>
              <span className="block text-[11px] text-[#5D6F66] mt-0.5">
                Writes to <span className="font-mono">income_pending_confirmation</span> as <span className="font-mono">pending</span> (ETB) for SMS/ERP review.
              </span>
            </span>
          </label>

          {/* Actions */}
          <div className="flex items-center justify-end gap-2 pt-2 border-t border-[#DCE8DF]">
            <button
              type="button"
              onClick={onClose}
              className="min-h-[44px] px-4 rounded-xl border border-[#DCE8DF] text-sm font-semibold text-[#5D6F66] hover:bg-[#F6FBF7] cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="button"
              disabled={(needsCustomer && !hasCustomer) || invalidPartial}
              onClick={handleSubmit}
              className="min-h-[44px] px-6 rounded-xl bg-[#2E9E5B] hover:bg-[#27894E] text-white text-sm font-semibold disabled:opacity-40 cursor-pointer"
            >
              Confirm Checkout
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
