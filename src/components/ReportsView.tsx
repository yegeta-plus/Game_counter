import { useMemo, useState } from 'react';
import { Download, Printer } from 'lucide-react';
import { PaymentEntity, SessionEntity, isSessionActive } from '../types';
import { formatEtb, roundCurrency } from '../lib/billing';
import { toLocalDateKey } from '../lib/stateMachine';
import { triggerFileDownload } from '../lib/storage';

interface ReportsViewProps {
  sessions: SessionEntity[];
  payments: PaymentEntity[];
  currency: string;
}

type DatePreset = 'today' | '7d' | '30d' | 'custom';

function shiftDateKey(daysAgo: number): string {
  const d = new Date();
  d.setDate(d.getDate() - daysAgo);
  return toLocalDateKey(d.getTime());
}

export function ReportsView({ sessions, payments, currency }: ReportsViewProps) {
  const todayKey = toLocalDateKey(Date.now());
  const [preset, setPreset] = useState<DatePreset>('today');
  const [customStart, setCustomStart] = useState(shiftDateKey(6));
  const [customEnd, setCustomEnd] = useState(todayKey);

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
    </div>
  );
}
