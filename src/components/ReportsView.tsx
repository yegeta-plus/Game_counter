import { useMemo, useState } from 'react';
import { Download, MessageSquareText, Printer, RefreshCw } from 'lucide-react';
import { PaymentEntity, SessionEntity, isSessionActive } from '../types';
import { formatEtb, roundCurrency } from '../lib/billing';
import { toLocalDateKey } from '../lib/stateMachine';
import { triggerFileDownload } from '../lib/storage';
import { ConfirmedTransaction } from '../lib/firestoreSync';
import {
  ParsedSmsPayment,
  parsePaymentSms,
  toParsedTransaction,
} from '../lib/smsParser';

interface ReportsViewProps {
  sessions: SessionEntity[];
  payments: PaymentEntity[];
  currency: string;
  confirmedTransactions?: ConfirmedTransaction[];
  localSmsTransactions?: ParsedSmsPayment[];
  usedSmsRefMap?: Map<string, string>;
  loadingConfirmed?: boolean;
  onRefreshConfirmed?: () => void;
  onSaveLocalSms?: (tx: ParsedSmsPayment) => void;
  onVerifyWithSms?: (params: { sessionId: string; tx: ParsedSmsPayment }) => void;
}

type DatePreset = 'today' | '7d' | '30d' | 'custom';
type SmsFilter = 'all' | 'telebirr' | 'ebirr' | 'cbe' | 'unmatched';

function shiftDateKey(daysAgo: number): string {
  const d = new Date();
  d.setDate(d.getDate() - daysAgo);
  return toLocalDateKey(d.getTime());
}

export function ReportsView({
  sessions,
  payments,
  currency,
  confirmedTransactions = [],
  localSmsTransactions = [],
  usedSmsRefMap,
  loadingConfirmed = false,
  onRefreshConfirmed,
  onSaveLocalSms,
  onVerifyWithSms,
}: ReportsViewProps) {
  const todayKey = toLocalDateKey(Date.now());
  const [preset, setPreset] = useState<DatePreset>('today');
  const [customStart, setCustomStart] = useState(shiftDateKey(6));
  const [customEnd, setCustomEnd] = useState(todayKey);
  const [smsFilter, setSmsFilter] = useState<SmsFilter>('all');
  const [pasteOpen, setPasteOpen] = useState(false);
  const [smsInput, setSmsInput] = useState('');

  const range = useMemo(() => {
    if (preset === 'today') return { start: todayKey, end: todayKey };
    if (preset === '7d') return { start: shiftDateKey(6), end: todayKey };
    if (preset === '30d') return { start: shiftDateKey(29), end: todayKey };
    return {
      start: customStart <= customEnd ? customStart : customEnd,
      end: customStart <= customEnd ? customEnd : customStart,
    };
  }, [preset, todayKey, customStart, customEnd]);

  const finishedInRange = useMemo(
    () =>
      sessions.filter(
        (s) => !isSessionActive(s.status) && s.dateKey >= range.start && s.dateKey <= range.end
      ),
    [sessions, range]
  );

  const paymentsInRange = useMemo(
    () =>
      payments.filter((p) => {
        const dk = toLocalDateKey(p.paidAtMs);
        return dk >= range.start && dk <= range.end;
      }),
    [payments, range]
  );

  const kpis = useMemo(() => {
    const billed = roundCurrency(finishedInRange.reduce((acc, s) => acc + s.finalTotalEtb, 0));
    const collected = roundCurrency(paymentsInRange.reduce((acc, p) => acc + p.amountEtb, 0));
    const unpaid = roundCurrency(finishedInRange.reduce((acc, s) => acc + s.outstandingBalanceEtb, 0));
    const matches = finishedInRange.reduce((acc, s) => acc + s.matchCount, 0);
    return { billed, collected, unpaid, sessionsCount: finishedInRange.length, matches };
  }, [finishedInRange, paymentsInRange]);

  const byStation = useMemo(() => {
    const map = new Map<string, { label: string; count: number; total: number }>();
    finishedInRange.forEach((s) => {
      const curr = map.get(s.stationNameSnapshot) ?? { label: s.stationNameSnapshot, count: 0, total: 0 };
      curr.count += 1;
      curr.total = roundCurrency(curr.total + s.finalTotalEtb);
      map.set(s.stationNameSnapshot, curr);
    });
    return Array.from(map.values()).sort((a, b) => b.total - a.total);
  }, [finishedInRange]);

  const byGame = useMemo(() => {
    const map = new Map<string, { label: string; count: number; total: number }>();
    finishedInRange.forEach((s) => {
      const curr = map.get(s.activityNameSnapshot) ?? { label: s.activityNameSnapshot, count: 0, total: 0 };
      curr.count += 1;
      curr.total = roundCurrency(curr.total + s.finalTotalEtb);
      map.set(s.activityNameSnapshot, curr);
    });
    return Array.from(map.values()).sort((a, b) => b.total - a.total);
  }, [finishedInRange]);

  const byWallet = useMemo(() => {
    const map = new Map<string, { label: string; count: number; total: number }>();
    paymentsInRange.forEach((p) => {
      const curr = map.get(p.walletNameSnapshot) ?? { label: p.walletNameSnapshot, count: 0, total: 0 };
      curr.count += 1;
      curr.total = roundCurrency(curr.total + p.amountEtb);
      map.set(p.walletNameSnapshot, curr);
    });
    return Array.from(map.values()).sort((a, b) => b.total - a.total);
  }, [paymentsInRange]);

  const exportCsv = () => {
    const header = ['Session Code', 'Date', 'Station', 'Game', 'Matches', 'Minutes', 'Status', 'Total', 'Paid', 'Owed', 'Customer'];
    const rows = finishedInRange.map((s) => [
      s.sessionCode,
      s.dateKey,
      `"${s.stationNameSnapshot.replace(/"/g, '""')}"`,
      `"${s.activityNameSnapshot.replace(/"/g, '""')}"`,
      s.matchCount,
      Math.round(s.accumulatedActiveSeconds / 60),
      s.status,
      s.finalTotalEtb.toFixed(2),
      s.paidAmountEtb.toFixed(2),
      s.outstandingBalanceEtb.toFixed(2),
      `"${s.customerNameSnapshot.replace(/"/g, '""')}"`,
    ]);
    const csv = [header.join(','), ...rows.map((r) => r.join(','))].join('\n');
    triggerFileDownload(`pluszone-report-${range.start}-to-${range.end}.csv`, csv, 'text/csv;charset=utf-8;');
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-[#22302A] tracking-tight">Reports</h1>
          <p className="text-xs text-[#5D6F66] font-mono mt-0.5">
            {range.start === range.end ? range.start : `${range.start} → ${range.end}`}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 no-print">
          <button
            type="button"
            onClick={exportCsv}
            className="min-h-[38px] px-3.5 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1.5 cursor-pointer"
          >
            <Download className="w-3.5 h-3.5" />
            Export CSV
          </button>
          <button
            type="button"
            onClick={() => window.print()}
            className="min-h-[38px] px-3.5 rounded-lg bg-[#22302A] text-white text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer"
          >
            <Printer className="w-3.5 h-3.5" />
            Print / PDF
          </button>
        </div>
      </div>

      {/* Date preset filters */}
      <div className="flex flex-wrap items-center gap-2 no-print">
        <div className="flex items-center gap-1 bg-white border border-[#DCE8DF] rounded-xl p-1">
          {([
            ['today', 'Today'],
            ['7d', '7 Days'],
            ['30d', '30 Days'],
            ['custom', 'Custom'],
          ] as [DatePreset, string][]).map(([key, label]) => (
            <button
              key={key}
              type="button"
              onClick={() => setPreset(key)}
              className={`min-h-[34px] px-3 rounded-lg text-xs font-semibold cursor-pointer ${
                preset === key ? 'bg-[#2E9E5B] text-white' : 'text-[#5D6F66] hover:text-[#22302A]'
              }`}
            >
              {label}
            </button>
          ))}
        </div>

        {preset === 'custom' && (
          <div className="flex items-center gap-2">
            <input
              type="date"
              value={customStart}
              onChange={(e) => setCustomStart(e.target.value)}
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs font-mono"
            />
            <span className="text-xs text-[#5D6F66]">to</span>
            <input
              type="date"
              value={customEnd}
              onChange={(e) => setCustomEnd(e.target.value)}
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs font-mono"
            />
          </div>
        )}
      </div>

      {/* KPI Strip */}
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">
        {[
          { label: 'Collected', value: formatEtb(kpis.collected, currency), tone: 'text-[#2E9E5B]' },
          { label: 'Total billed', value: formatEtb(kpis.billed, currency), tone: 'text-[#22302A]' },
          { label: 'Receivable / Unpaid', value: formatEtb(kpis.unpaid, currency), tone: 'text-[#D9433B]' },
          { label: 'Completed sessions', value: `${kpis.sessionsCount} (${kpis.matches}g)`, tone: 'text-[#2F7FD8]' },
        ].map((card) => (
          <div key={card.label} className="bg-white border border-[#DCE8DF] rounded-2xl p-4">
            <p className="text-xs text-[#5D6F66] font-medium">{card.label}</p>
            <p className={`font-mono text-lg sm:text-xl font-bold tabular-nums mt-1 ${card.tone}`}>
              {card.value}
            </p>
          </div>
        ))}
      </div>

      {/* Breakdown tables */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
        {[
          { title: 'By Station', rows: byStation, empty: 'No station data in range.' },
          { title: 'By Game', rows: byGame, empty: 'No game data in range.' },
          { title: 'By Wallet (Collected)', rows: byWallet, empty: 'No payments in range.' },
        ].map((section) => {
          const maxVal = Math.max(1, ...section.rows.map((r) => r.total));
          return (
            <section key={section.title} className="bg-white border border-[#DCE8DF] rounded-2xl p-4 space-y-3">
              <h2 className="text-sm font-bold text-[#22302A]">{section.title}</h2>
              {section.rows.length === 0 ? (
                <p className="text-xs text-[#5D6F66] py-6 text-center">{section.empty}</p>
              ) : (
                <ul className="space-y-2.5">
                  {section.rows.map((row) => {
                    const pct = Math.max(4, Math.round((row.total / maxVal) * 100));
                    return (
                      <li key={row.label} className="space-y-1">
                        <div className="flex items-baseline justify-between text-xs gap-2">
                          <span className="font-semibold text-[#22302A] truncate">
                            {row.label} <span className="font-normal text-[#5D6F66]">({row.count})</span>
                          </span>
                          <span className="font-mono font-semibold text-[#22302A] tabular-nums shrink-0">
                            {formatEtb(row.total, currency)}
                          </span>
                        </div>
                        <div className="h-1.5 rounded-full bg-[#F6FBF7] overflow-hidden">
                          <div className="h-full bg-[#2E9E5B] rounded-full" style={{ width: `${pct}%` }} />
                        </div>
                      </li>
                    );
                  })}
                </ul>
              )}
            </section>
          );
        })}
      </div>

      {/* Read-only & Parsed SMS Payment Confirmations */}
      {(onRefreshConfirmed || onSaveLocalSms) && (() => {
        const byRef = new Map<string, ParsedSmsPayment>();
        localSmsTransactions.forEach((tx) => byRef.set(tx.reference.toLowerCase(), tx));
        confirmedTransactions.forEach((tx) => {
          const parsed = toParsedTransaction(tx, 'firestore');
          byRef.set(parsed.reference.toLowerCase(), parsed);
        });
        const allSms = Array.from(byRef.values()).sort((a, b) =>
          b.receivedAt.localeCompare(a.receivedAt)
        );
        const filteredSms = allSms.filter((tx) => {
          if (smsFilter === 'all') return true;
          if (smsFilter === 'unmatched') {
            return !usedSmsRefMap?.has(tx.reference.toLowerCase());
          }
          return tx.providerKey === smsFilter;
        });
        const liveParsed = parsePaymentSms(smsInput);

        return (
          <section className="bg-white border border-[#DCE8DF] rounded-2xl p-4 space-y-3 no-print">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h2 className="text-sm font-bold text-[#22302A]">SMS Payment Confirmations</h2>
                <p className="text-[11px] text-[#5D6F66]">
                  Synced Telebirr, E-birr & CBE alerts from <span className="font-mono">transactions_confirmed</span> plus pasted bank SMS messages.
                </p>
              </div>
              <div className="flex items-center gap-2">
                {onSaveLocalSms && (
                  <button
                    type="button"
                    onClick={() => setPasteOpen((v) => !v)}
                    className="h-9 px-3 rounded-lg border border-[#DCE8DF] bg-white hover:border-[#2E9E5B] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1.5 cursor-pointer"
                  >
                    <MessageSquareText className="w-3.5 h-3.5" />
                    Paste SMS
                  </button>
                )}
                {onRefreshConfirmed && (
                  <button
                    type="button"
                    disabled={loadingConfirmed}
                    onClick={onRefreshConfirmed}
                    className="h-9 px-3 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1.5 disabled:opacity-50 cursor-pointer"
                  >
                    <RefreshCw className={`w-3.5 h-3.5 ${loadingConfirmed ? 'animate-spin' : ''}`} />
                    {loadingConfirmed ? 'Loading...' : 'Refresh'}
                  </button>
                )}
              </div>
            </div>

            {pasteOpen && onSaveLocalSms && (
              <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-3 space-y-2.5">
                <textarea
                  rows={3}
                  value={smsInput}
                  onChange={(e) => setSmsInput(e.target.value)}
                  placeholder="Paste Telebirr, E-birr, or CBE SMS text here..."
                  className="w-full p-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
                />
                {smsInput.trim() && !liveParsed && (
                  <p className="text-[11px] text-[#D9433B]">
                    No valid ETB amount detected yet. Include the full SMS notification.
                  </p>
                )}
                {liveParsed && (
                  <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                    <span className="font-mono text-[#22302A]">
                      <strong>{liveParsed.provider}</strong> · {formatEtb(liveParsed.amount, currency)} · Ref: {liveParsed.reference}
                    </span>
                    <button
                      type="button"
                      onClick={() => {
                        onSaveLocalSms(liveParsed);
                        setSmsInput('');
                        setPasteOpen(false);
                      }}
                      className="h-8 px-3 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold cursor-pointer"
                    >
                      Save Parsed SMS
                    </button>
                  </div>
                )}
              </div>
            )}

            <div className="flex flex-wrap items-center gap-1.5">
              {([
                ['all', `All (${allSms.length})`],
                ['telebirr', 'Telebirr'],
                ['ebirr', 'E-birr'],
                ['cbe', 'CBE'],
                ['unmatched', 'Unmatched'],
              ] as [SmsFilter, string][]).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => setSmsFilter(key)}
                  className={`h-8 px-2.5 rounded-lg border text-xs font-semibold cursor-pointer ${
                    smsFilter === key
                      ? 'bg-[#22302A] border-[#22302A] text-white'
                      : 'bg-white border-[#DCE8DF] text-[#5D6F66] hover:text-[#22302A]'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>

            {filteredSms.length === 0 ? (
              <p className="text-xs text-[#5D6F66] py-5 text-center">
                No SMS confirmations match this view. Click Refresh or Paste SMS.
              </p>
            ) : (
              <div className="divide-y divide-[#DCE8DF] border border-[#DCE8DF] rounded-xl overflow-hidden">
                {filteredSms.slice(0, 25).map((tx) => {
                  const linkedCode = usedSmsRefMap?.get(tx.reference.toLowerCase()) ?? null;
                  const candidateSession = !linkedCode
                    ? sessions.find(
                        (s) =>
                          !isSessionActive(s.status) &&
                          !s.smsVerified &&
                          Math.abs(s.finalTotalEtb - tx.amount) < 0.01
                      )
                    : undefined;
                  return (
                    <div
                      key={`${tx.source}_${tx.reference}`}
                      className="px-3.5 py-2.5 flex flex-wrap items-center justify-between gap-2 text-xs"
                    >
                      <div className="min-w-0">
                        <p className="font-semibold text-[#22302A] truncate">
                          {tx.provider} {tx.senderName ? `· ${tx.senderName}` : ''}
                          {tx.source === 'pasted_sms' ? ' · Parsed SMS' : ''}
                        </p>
                        <p className="font-mono text-[11px] text-[#5D6F66] truncate">
                          {tx.reference}
                          {tx.receivedAt ? ` · ${tx.receivedAt.slice(0, 16).replace('T', ' ')}` : ''}
                        </p>
                      </div>
                      <div className="flex items-center gap-2.5 shrink-0">
                        <div className="text-right">
                          <p className="font-mono font-bold text-[#2E9E5B] tabular-nums">
                            {formatEtb(tx.amount, tx.currency || currency)}
                          </p>
                          {linkedCode ? (
                            <p className="text-[11px] text-[#2E9E5B] font-mono">
                              Linked {linkedCode}
                            </p>
                          ) : candidateSession ? (
                            <p className="text-[11px] text-[#2F7FD8] font-mono">
                              Matches {candidateSession.sessionCode}
                            </p>
                          ) : null}
                        </div>
                        {onVerifyWithSms && candidateSession && (
                          <button
                            type="button"
                            onClick={() =>
                              onVerifyWithSms({ sessionId: candidateSession.id, tx })
                            }
                            className="h-8 px-2.5 rounded-lg bg-[#2E9E5B] text-white text-[11px] font-semibold cursor-pointer"
                          >
                            Link
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        );
      })()}
    </div>
  );
}
