import { useMemo, useState } from 'react';
import { Pencil, Search, Wallet, X } from 'lucide-react';
import {
  CustomerSummaryRow,
  PaymentEntity,
  STATUS_LABELS,
  SessionEntity,
  WalletEntity,
  isSessionActive,
} from '../types';
import { formatEtb } from '../lib/billing';

interface CustomersViewProps {
  summaries: CustomerSummaryRow[];
  sessions: SessionEntity[];
  payments: PaymentEntity[];
  wallets: WalletEntity[];
  currency: string;
  onUpdateCustomer: (customerId: string, name: string, phone: string) => void;
  onSettleReceivable: (sessionId: string, walletId: string, amountEtb: number) => boolean;
}

export function CustomersView({
  summaries,
  sessions,
  payments,
  wallets,
  currency,
  onUpdateCustomer,
  onSettleReceivable,
}: CustomersViewProps) {
  const [query, setQuery] = useState('');
  const [editing, setEditing] = useState<CustomerSummaryRow | null>(null);
  const [editName, setEditName] = useState('');
  const [editPhone, setEditPhone] = useState('');

  const [detailCustomerId, setDetailCustomerId] = useState<string | null>(null);
  const [settleSessionId, setSettleSessionId] = useState<string>('');
  const [settleWalletId, setSettleWalletId] = useState<string>(wallets[0]?.id ?? '');
  const [settleAmount, setSettleAmount] = useState<string>('');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return summaries;
    return summaries.filter(
      (row) =>
        row.customer.name.toLowerCase().includes(q) ||
        row.customer.phone.toLowerCase().includes(q)
    );
  }, [summaries, query]);

  const totalOutstanding = useMemo(
    () => summaries.reduce((acc, r) => acc + r.outstandingBalanceEtb, 0),
    [summaries]
  );

  const detailRow = summaries.find((r) => r.customer.id === detailCustomerId) ?? null;
  const detailSessions = useMemo(
    () =>
      detailRow
        ? sessions
            .filter((s) => s.customerId === detailRow.customer.id && !isSessionActive(s.status))
            .sort((a, b) => (b.finishedAtMs ?? b.updatedAtMs) - (a.finishedAtMs ?? a.updatedAtMs))
        : [],
    [detailRow, sessions]
  );
  const unpaidSessions = useMemo(
    () => detailSessions.filter((s) => s.outstandingBalanceEtb > 0.009),
    [detailSessions]
  );
  const detailPayments = useMemo(
    () =>
      detailRow
        ? payments
            .filter((p) => p.customerId === detailRow.customer.id)
            .sort((a, b) => b.paidAtMs - a.paidAtMs)
        : [],
    [detailRow, payments]
  );

  const selectedUnpaid =
    unpaidSessions.find((s) => s.id === settleSessionId) ?? unpaidSessions[0] ?? null;

  return (
    <div className="space-y-5">
      <div className="flex flex-col sm:flex-row sm:items-end sm:justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-[#22302A] tracking-tight">Customers</h1>
          <p className="text-xs text-[#5D6F66] mt-0.5">
            {summaries.length} saved · Total receivable{' '}
            <span className="font-mono font-semibold text-[#D9433B] tabular-nums">
              {formatEtb(totalOutstanding, currency)}
            </span>
          </p>
        </div>
        <div className="relative w-full sm:w-72">
          <Search className="w-4 h-4 text-[#5D6F66] absolute left-3 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Search name or phone..."
            className="w-full h-10 pl-9 pr-3 rounded-xl border border-[#DCE8DF] bg-white text-sm text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
          />
        </div>
      </div>

      {filtered.length === 0 ? (
        <div className="bg-white border border-[#DCE8DF] rounded-2xl p-10 text-center text-sm text-[#5D6F66]">
          No customers found yet. Customers are created automatically during checkout.
        </div>
      ) : (
        <div className="bg-white border border-[#DCE8DF] rounded-2xl overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="bg-[#F6FBF7] border-b border-[#DCE8DF] text-xs font-semibold text-[#5D6F66]">
                <tr>
                  <th className="px-4 py-3">Customer</th>
                  <th className="px-4 py-3">Sessions</th>
                  <th className="px-4 py-3 text-right">Total Paid</th>
                  <th className="px-4 py-3 text-right">Balance Owed</th>
                  <th className="px-4 py-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#DCE8DF]">
                {filtered.map((row) => (
                  <tr key={row.customer.id} className="hover:bg-[#F6FBF7]/60">
                    <td className="px-4 py-3">
                      <p className="font-semibold text-[#22302A]">{row.customer.name}</p>
                      <p className="text-xs text-[#5D6F66] font-mono">{row.customer.phone || 'No phone'}</p>
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-[#5D6F66] tabular-nums">
                      {row.totalSessionsCount} total
                      {row.unpaidSessionCount > 0 && ` · ${row.unpaidSessionCount} unpaid`}
                    </td>
                    <td className="px-4 py-3 text-right font-mono text-xs text-[#22302A] tabular-nums">
                      {formatEtb(row.totalPaidEtb, currency)}
                    </td>
                    <td className="px-4 py-3 text-right font-mono text-xs font-semibold tabular-nums">
                      <span className={row.outstandingBalanceEtb > 0 ? 'text-[#D9433B]' : 'text-[#2E9E5B]'}>
                        {formatEtb(row.outstandingBalanceEtb, currency)}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-right">
                      <div className="inline-flex items-center gap-1.5">
                        <button
                          type="button"
                          onClick={() => {
                            setEditing(row);
                            setEditName(row.customer.name);
                            setEditPhone(row.customer.phone);
                          }}
                          className="h-8 px-2.5 rounded-lg border border-[#DCE8DF] text-xs font-semibold text-[#5D6F66] hover:text-[#22302A] inline-flex items-center gap-1 cursor-pointer"
                        >
                          <Pencil className="w-3.5 h-3.5" />
                          Edit
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            setDetailCustomerId(row.customer.id);
                            setSettleSessionId('');
                            setSettleAmount('');
                          }}
                          className="h-8 px-3 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold inline-flex items-center gap-1 cursor-pointer hover:bg-[#27894E]"
                        >
                          <Wallet className="w-3.5 h-3.5" />
                          {row.outstandingBalanceEtb > 0 ? 'Settle' : 'History'}
                        </button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* Edit Modal */}
      {editing && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-[#22302A]/40 p-4"
          onClick={() => setEditing(null)}
        >
          <div
            className="w-full max-w-md bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between">
              <h2 className="text-base font-bold text-[#22302A]">Edit Customer</h2>
              <button type="button" onClick={() => setEditing(null)} className="p-1.5 text-[#5D6F66] cursor-pointer">
                <X className="w-4 h-4" />
              </button>
            </div>
            <label className="block">
              <span className="text-xs font-semibold text-[#5D6F66]">Name</span>
              <input
                type="text"
                value={editName}
                onChange={(e) => setEditName(e.target.value)}
                className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm"
              />
            </label>
            <label className="block">
              <span className="text-xs font-semibold text-[#5D6F66]">Phone</span>
              <input
                type="tel"
                value={editPhone}
                onChange={(e) => setEditPhone(e.target.value)}
                className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono"
              />
            </label>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setEditing(null)}
                className="min-h-[42px] px-4 rounded-lg border border-[#DCE8DF] text-sm font-semibold text-[#5D6F66] cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={!editName.trim()}
                onClick={() => {
                  onUpdateCustomer(editing.customer.id, editName, editPhone);
                  setEditing(null);
                }}
                className="min-h-[42px] px-5 rounded-lg bg-[#2E9E5B] text-white text-sm font-semibold disabled:opacity-40 cursor-pointer"
              >
                Save
              </button>
            </div>
          </div>
        </div>
      )}

      {/* History & Settlement Modal */}
      {detailRow && (
        <div
          className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-[#22302A]/45 p-0 sm:p-4"
          onClick={() => setDetailCustomerId(null)}
        >
          <div
            className="w-full sm:max-w-xl bg-white border border-[#DCE8DF] rounded-t-2xl sm:rounded-2xl max-h-[90vh] overflow-y-auto"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between px-5 py-4 border-b border-[#DCE8DF]">
              <div>
                <h2 className="text-base font-bold text-[#22302A]">{detailRow.customer.name}</h2>
                <p className="text-xs text-[#5D6F66] font-mono">
                  {detailRow.customer.phone || 'No phone'} · Owed{' '}
                  {formatEtb(detailRow.outstandingBalanceEtb, currency)}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setDetailCustomerId(null)}
                className="p-1.5 text-[#5D6F66] cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="p-5 space-y-5">
              {selectedUnpaid && (
                <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-4 space-y-3">
                  <p className="text-xs font-bold text-[#22302A]">Settle receivable</p>
                  <select
                    value={selectedUnpaid.id}
                    onChange={(e) => {
                      setSettleSessionId(e.target.value);
                      const found = unpaidSessions.find((s) => s.id === e.target.value);
                      if (found) setSettleAmount(String(found.outstandingBalanceEtb));
                    }}
                    className="w-full h-10 px-3 rounded-lg border border-[#DCE8DF] bg-white text-xs font-mono"
                  >
                    {unpaidSessions.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.sessionCode} · {s.stationNameSnapshot} · Owed {formatEtb(s.outstandingBalanceEtb, currency)}
                      </option>
                    ))}
                  </select>
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                    <select
                      value={settleWalletId}
                      onChange={(e) => setSettleWalletId(e.target.value)}
                      className="h-10 px-3 rounded-lg border border-[#DCE8DF] bg-white text-xs font-semibold"
                    >
                      {wallets.map((w) => (
                        <option key={w.id} value={w.id}>
                          {w.name}
                        </option>
                      ))}
                    </select>
                    <input
                      type="number"
                      min="0"
                      step="0.5"
                      value={settleAmount}
                      onChange={(e) => setSettleAmount(e.target.value)}
                      placeholder={`Max ${selectedUnpaid.outstandingBalanceEtb.toFixed(2)}`}
                      className="h-10 px-3 rounded-lg border border-[#DCE8DF] bg-white text-xs font-mono"
                    />
                  </div>
                  <div className="flex justify-end gap-2">
                    <button
                      type="button"
                      onClick={() => setSettleAmount(String(selectedUnpaid.outstandingBalanceEtb))}
                      className="h-9 px-3 rounded-lg border border-[#DCE8DF] bg-white text-xs font-semibold text-[#22302A] cursor-pointer"
                    >
                      Full balance
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        const ok = onSettleReceivable(selectedUnpaid.id, settleWalletId, Number(settleAmount) || 0);
                        if (ok) {
                          setSettleAmount('');
                          setSettleSessionId('');
                        }
                      }}
                      className="h-9 px-4 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold cursor-pointer"
                    >
                      Record Payment
                    </button>
                  </div>
                </div>
              )}

              <div>
                <h3 className="text-xs font-bold text-[#5D6F66] uppercase tracking-wider mb-2">
                  Sessions ({detailSessions.length})
                </h3>
                <ul className="divide-y divide-[#DCE8DF] border border-[#DCE8DF] rounded-xl overflow-hidden">
                  {detailSessions.map((s) => (
                    <li key={s.id} className="px-3.5 py-2.5 flex items-center justify-between text-xs gap-2">
                      <div>
                        <p className="font-semibold text-[#22302A]">
                          {s.stationNameSnapshot} · {s.activityNameSnapshot}
                        </p>
                        <p className="text-[#5D6F66] font-mono">
                          {s.sessionCode} · {STATUS_LABELS[s.status]}
                        </p>
                      </div>
                      <div className="text-right font-mono tabular-nums">
                        <p className="text-[#22302A] font-semibold">{formatEtb(s.finalTotalEtb, currency)}</p>
                        {s.outstandingBalanceEtb > 0 && (
                          <p className="text-[#D9433B]">Owed {formatEtb(s.outstandingBalanceEtb, currency)}</p>
                        )}
                      </div>
                    </li>
                  ))}
                  {detailSessions.length === 0 && (
                    <li className="px-3.5 py-4 text-center text-xs text-[#5D6F66]">No completed sessions.</li>
                  )}
                </ul>
              </div>

              <div>
                <h3 className="text-xs font-bold text-[#5D6F66] uppercase tracking-wider mb-2">
                  Payment History ({detailPayments.length})
                </h3>
                <ul className="divide-y divide-[#DCE8DF] border border-[#DCE8DF] rounded-xl overflow-hidden">
                  {detailPayments.map((p) => (
                    <li key={p.id} className="px-3.5 py-2 flex items-center justify-between text-xs gap-2">
                      <div>
                        <p className="font-semibold text-[#22302A]">{p.walletNameSnapshot}</p>
                        <p className="text-[#5D6F66]">{new Date(p.paidAtMs).toLocaleString()}</p>
                      </div>
                      <span className="font-mono font-semibold text-[#2E9E5B] tabular-nums">
                        +{formatEtb(p.amountEtb, currency)}
                      </span>
                    </li>
                  ))}
                  {detailPayments.length === 0 && (
                    <li className="px-3.5 py-4 text-center text-xs text-[#5D6F66]">No payments recorded yet.</li>
                  )}
                </ul>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
