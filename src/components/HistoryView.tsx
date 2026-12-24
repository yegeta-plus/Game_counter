import { useMemo, useState } from 'react';
import { CheckCircle2, History, MessageSquareText, Pencil, Search, X } from 'lucide-react';
import { AuditLogEntity, STATUS_LABELS, SessionEntity, WalletEntity } from '../types';
import { formatDuration, formatEtb } from '../lib/billing';

interface HistoryViewProps {
  finishedSessions: SessionEntity[];
  auditLogs: AuditLogEntity[];
  wallets: WalletEntity[];
  currency: string;
  onApplyCorrection: (params: {
    sessionId: string;
    newMatchCount: number;
    newActiveMinutes: number;
    newExtrasTotalEtb: number;
    newManualTotalEtb: number | null;
    newWalletId: string | null;
    newStatus: 'PAID' | 'PARTIALLY_PAID' | 'UNPAID';
    reason: string;
  }) => void;
  onOpenVerifySms?: (session: SessionEntity) => void;
}

type StatusFilter = 'ALL' | 'PAID' | 'PARTIALLY_PAID' | 'UNPAID';

export function HistoryView({
  finishedSessions,
  auditLogs,
  wallets,
  currency,
  onApplyCorrection,
  onOpenVerifySms,
}: HistoryViewProps) {
  const [query, setQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL');
  const [editing, setEditing] = useState<SessionEntity | null>(null);
  const [auditSessionId, setAuditSessionId] = useState<string | null>(null);

  // Correction modal state
  const [matchesInput, setMatchesInput] = useState('0');
  const [minsInput, setMinsInput] = useState('0');
  const [extrasInput, setExtrasInput] = useState('0');
  const [overrideInput, setOverrideInput] = useState('');
  const [walletInput, setWalletInput] = useState('');
  const [statusInput, setStatusInput] = useState<'PAID' | 'PARTIALLY_PAID' | 'UNPAID'>('PAID');
  const [reasonInput, setReasonInput] = useState('');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return finishedSessions.filter((s) => {
      if (statusFilter !== 'ALL' && s.status !== statusFilter) return false;
      if (!q) return true;
      return (
        s.sessionCode.toLowerCase().includes(q) ||
        s.stationNameSnapshot.toLowerCase().includes(q) ||
        s.activityNameSnapshot.toLowerCase().includes(q) ||
        s.customerNameSnapshot.toLowerCase().includes(q)
      );
    });
  }, [finishedSessions, query, statusFilter]);

  const auditCounts = useMemo(() => {
    const map = new Map<string, number>();
    auditLogs.forEach((log) => {
      map.set(log.sessionId, (map.get(log.sessionId) ?? 0) + 1);
    });
    return map;
  }, [auditLogs]);

  const openCorrection = (s: SessionEntity) => {
    setEditing(s);
    setMatchesInput(String(s.matchCount));
    setMinsInput(String(Math.round(s.accumulatedActiveSeconds / 60)));
    setExtrasInput(String(s.extrasTotalEtb));
    setOverrideInput(s.manualTotalOverrideEtb !== null ? String(s.manualTotalOverrideEtb) : '');
    setWalletInput(s.primaryWalletId ?? wallets[0]?.id ?? '');
    setStatusInput(
      s.status === 'UNPAID' ? 'UNPAID' : s.status === 'PARTIALLY_PAID' ? 'PARTIALLY_PAID' : 'PAID'
    );
    setReasonInput('');
  };

  const sessionAuditLogs = useMemo(
    () =>
      auditSessionId
        ? auditLogs.filter((l) => l.sessionId === auditSessionId).sort((a, b) => b.timestampMs - a.timestampMs)
        : [],
    [auditLogs, auditSessionId]
  );

  const hasFilters = Boolean(query.trim() || statusFilter !== 'ALL');

  return (
    <div className="space-y-5">
      <div className="flex flex-col sm:flex-row sm:items-end sm:justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-[#22302A] tracking-tight">History & Audit Log</h1>
          <p className="text-xs text-[#5D6F66] mt-0.5">
            {finishedSessions.length} completed sessions · {auditLogs.length} immutable audit entries
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="relative flex-1 sm:w-64">
            <Search className="w-4 h-4 text-[#5D6F66] absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Search code, station, customer..."
              className="w-full h-10 pl-9 pr-3 rounded-xl border border-[#DCE8DF] bg-white text-sm focus:outline-none focus:border-[#2E9E5B]"
            />
          </div>
          {hasFilters && (
            <button
              type="button"
              onClick={() => {
                setQuery('');
                setStatusFilter('ALL');
              }}
              className="h-10 px-3 rounded-xl border border-[#DCE8DF] bg-white text-xs font-semibold text-[#5D6F66] hover:text-[#22302A] cursor-pointer"
            >
              Clear
            </button>
          )}
        </div>
      </div>

      <div className="flex items-center gap-1.5 bg-white border border-[#DCE8DF] rounded-xl p-1 w-fit">
        {([
          ['ALL', 'All'],
          ['PAID', 'Paid'],
          ['PARTIALLY_PAID', 'Partial'],
          ['UNPAID', 'Unpaid'],
        ] as [StatusFilter, string][]).map(([key, label]) => (
          <button
            key={key}
            type="button"
            onClick={() => setStatusFilter(key)}
            className={`min-h-[34px] px-3 rounded-lg text-xs font-semibold cursor-pointer ${
              statusFilter === key ? 'bg-[#2E9E5B] text-white' : 'text-[#5D6F66] hover:text-[#22302A]'
            }`}
          >
            {label}
          </button>
        ))}
      </div>

      {filtered.length === 0 ? (
        <div className="bg-white border border-[#DCE8DF] rounded-2xl p-10 text-center text-sm text-[#5D6F66]">
          No completed sessions match your filter.
        </div>
      ) : (
        <div className="space-y-2.5">
          {filtered.map((s) => {
            const count = auditCounts.get(s.id) ?? 0;
            const wallet = wallets.find((w) => w.id === s.primaryWalletId);
            const walletName = wallet?.name;
            const isDigital = Boolean(wallet?.isDigital);
            return (
              <article
                key={s.id}
                className="bg-white border border-[#DCE8DF] rounded-2xl p-4 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3"
              >
                <div className="min-w-0 space-y-0.5">
                  <div className="flex items-baseline gap-2 flex-wrap">
                    <h3 className="text-sm font-bold text-[#22302A]">
                      {s.stationNameSnapshot} · {s.activityNameSnapshot}
                    </h3>
                    <span
                      className={`text-xs font-semibold ${
                        s.status === 'PAID'
                          ? 'text-[#2E9E5B]'
                          : s.status === 'PARTIALLY_PAID'
                            ? 'text-[#D9822B]'
                            : 'text-[#D9433B]'
                      }`}
                    >
                      {STATUS_LABELS[s.status]}
                    </span>
                    {s.smsVerified && (
                      <span className="text-[11px] font-semibold text-[#2E9E5B] inline-flex items-center gap-1">
                        <CheckCircle2 className="w-3.5 h-3.5" />
                        SMS Verified ({s.smsVerificationRef})
                      </span>
                    )}
                    {isDigital && !s.smsVerified && (
                      <span className="text-[11px] font-semibold text-[#D9822B]">
                        SMS Unverified
                      </span>
                    )}
                  </div>
                  <p className="text-xs text-[#5D6F66] font-mono tabular-nums">
                    {s.sessionCode} · {s.dateKey} · {s.matchCount}g · {formatDuration(s.accumulatedActiveSeconds)}
                    {walletName ? ` · ${walletName}` : ''}
                    {s.customerNameSnapshot ? ` · ${s.customerNameSnapshot}` : ''}
                  </p>
                  {s.notes && <p className="text-xs text-[#5D6F66] italic">“{s.notes}”</p>}
                </div>

                <div className="flex items-center justify-between sm:justify-end gap-3 shrink-0">
                  <div className="text-left sm:text-right font-mono tabular-nums">
                    <p className="text-sm font-bold text-[#22302A]">{formatEtb(s.finalTotalEtb, currency)}</p>
                    {s.outstandingBalanceEtb > 0 && (
                      <p className="text-xs text-[#D9433B]">Owed {formatEtb(s.outstandingBalanceEtb, currency)}</p>
                    )}
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {onOpenVerifySms && isDigital && (
                      <button
                        type="button"
                        onClick={() => onOpenVerifySms(s)}
                        className={`h-9 px-3 rounded-lg border text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer ${
                          s.smsVerified
                            ? 'border-[#DCE8DF] text-[#2E9E5B] hover:bg-[#E6F6EC]'
                            : 'border-[#2E9E5B]/40 bg-[#E6F6EC] text-[#22302A] hover:border-[#2E9E5B]'
                        }`}
                      >
                        <MessageSquareText className="w-3.5 h-3.5" />
                        {s.smsVerified ? 'SMS Proof' : 'Verify SMS'}
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={() => openCorrection(s)}
                      className="h-9 px-3 rounded-lg border border-[#DCE8DF] text-xs font-semibold text-[#22302A] hover:bg-[#F6FBF7] inline-flex items-center gap-1.5 cursor-pointer"
                    >
                      <Pencil className="w-3.5 h-3.5" />
                      Correct
                    </button>
                    <button
                      type="button"
                      onClick={() => setAuditSessionId(s.id)}
                      className="h-9 px-3 rounded-lg border border-[#DCE8DF] text-xs font-semibold text-[#5D6F66] hover:text-[#22302A] hover:bg-[#F6FBF7] inline-flex items-center gap-1.5 cursor-pointer"
                    >
                      <History className="w-3.5 h-3.5" />
                      Audit ({count})
                    </button>
                  </div>
                </div>
              </article>
            );
          })}
        </div>
      )}

      {/* Post-Finish Correction Modal */}
      {editing && (
        <div
          className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-[#22302A]/45 p-0 sm:p-4"
          onClick={() => setEditing(null)}
        >
          <div
            className="w-full sm:max-w-lg bg-white border border-[#DCE8DF] rounded-t-2xl sm:rounded-2xl p-5 space-y-4 max-h-[90vh] overflow-y-auto"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between">
              <div>
                <h2 className="text-base font-bold text-[#22302A]">Correct Session · {editing.sessionCode}</h2>
                <p className="text-xs text-[#5D6F66]">
                  Locked segment ({formatEtb(editing.lockedSegmentChargeEtb, currency)}) is preserved. Every change is logged.
                </p>
              </div>
              <button type="button" onClick={() => setEditing(null)} className="p-1.5 text-[#5D6F66] cursor-pointer">
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Matches</span>
                <input
                  type="number"
                  min="0"
                  value={matchesInput}
                  onChange={(e) => setMatchesInput(e.target.value)}
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-sm"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Active minutes</span>
                <input
                  type="number"
                  min="0"
                  value={minsInput}
                  onChange={(e) => setMinsInput(e.target.value)}
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-sm"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Extras total ({currency})</span>
                <input
                  type="number"
                  min="0"
                  step="0.5"
                  value={extrasInput}
                  onChange={(e) => setExtrasInput(e.target.value)}
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-sm"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Manual total override</span>
                <input
                  type="number"
                  min="0"
                  step="0.5"
                  value={overrideInput}
                  onChange={(e) => setOverrideInput(e.target.value)}
                  placeholder="Auto"
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] font-mono text-sm"
                />
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Status</span>
                <select
                  value={statusInput}
                  onChange={(e) => setStatusInput(e.target.value as 'PAID' | 'PARTIALLY_PAID' | 'UNPAID')}
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] bg-white text-sm"
                >
                  <option value="PAID">Paid</option>
                  <option value="PARTIALLY_PAID">Partial</option>
                  <option value="UNPAID">Unpaid</option>
                </select>
              </label>
              <label className="block">
                <span className="text-xs font-semibold text-[#5D6F66]">Wallet</span>
                <select
                  value={walletInput}
                  onChange={(e) => setWalletInput(e.target.value)}
                  className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] bg-white text-sm"
                >
                  {wallets.map((w) => (
                    <option key={w.id} value={w.id}>
                      {w.name}
                    </option>
                  ))}
                </select>
              </label>
            </div>

            <label className="block">
              <span className="text-xs font-semibold text-[#5D6F66]">Correction reason</span>
              <input
                type="text"
                value={reasonInput}
                onChange={(e) => setReasonInput(e.target.value)}
                placeholder="e.g. Controller issue, miscounted game"
                className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm"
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
                onClick={() => {
                  onApplyCorrection({
                    sessionId: editing.id,
                    newMatchCount: Math.max(0, Number(matchesInput) || 0),
                    newActiveMinutes: Math.max(0, Number(minsInput) || 0),
                    newExtrasTotalEtb: Math.max(0, Number(extrasInput) || 0),
                    newManualTotalEtb: overrideInput.trim() === '' ? null : Math.max(0, Number(overrideInput) || 0),
                    newWalletId: walletInput || null,
                    newStatus: statusInput,
                    reason: reasonInput,
                  });
                  setEditing(null);
                }}
                className="min-h-[42px] px-5 rounded-lg bg-[#2E9E5B] text-white text-sm font-semibold cursor-pointer"
              >
                Save Correction
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Immutable Audit Viewer */}
      {auditSessionId && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-[#22302A]/45 p-4"
          onClick={() => setAuditSessionId(null)}
        >
          <div
            className="w-full max-w-lg bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4 max-h-[85vh] overflow-y-auto"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between">
              <h2 className="text-base font-bold text-[#22302A]">Immutable Audit Trail</h2>
              <button type="button" onClick={() => setAuditSessionId(null)} className="p-1.5 text-[#5D6F66] cursor-pointer">
                <X className="w-4 h-4" />
              </button>
            </div>
            {sessionAuditLogs.length === 0 ? (
              <p className="text-sm text-[#5D6F66] py-6 text-center">No post-finish edits recorded for this session.</p>
            ) : (
              <ul className="space-y-2.5">
                {sessionAuditLogs.map((log) => (
                  <li key={log.id} className="border border-[#DCE8DF] rounded-xl p-3 bg-[#F6FBF7] text-xs space-y-1">
                    <div className="flex items-center justify-between">
                      <span className="font-bold text-[#22302A]">{log.action}</span>
                      <span className="font-mono text-[#5D6F66]">
                        {new Date(log.timestampMs).toLocaleString()}
                      </span>
                    </div>
                    <p className="text-[#5D6F66]">
                      Before: <span className="font-mono text-[#D9433B]">{log.previousValue}</span>
                    </p>
                    <p className="text-[#5D6F66]">
                      After: <span className="font-mono text-[#2E9E5B]">{log.newValue}</span>
                    </p>
                    <p className="text-[#22302A]">Reason: {log.reason}</p>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
