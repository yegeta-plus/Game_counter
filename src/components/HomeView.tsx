import { useMemo, useState } from 'react';
import { AlarmClock, BellOff, ChevronDown, ChevronUp, Clock, Plus } from 'lucide-react';
import {
  ActiveBillingMode,
  ActivityEntity,
  ExtraCategory,
  LoserPaysTarget,
  PlayerMode,
  SessionEntity,
  SessionExtraEntity,
  StationEntity,
  isSessionActive,
} from '../types';
import {
  calculatePrepaidMinutesPreview,
  formatCompactEtb,
  formatEtb,
  formatLastAddedLabel,
  formatMinutesLabel,
} from '../lib/billing';
import { StationCard } from './StationCard';

interface HomeViewProps {
  stations: StationEntity[];
  activities: ActivityEntity[];
  sessions: SessionEntity[];
  extras: SessionExtraEntity[];
  alarmSessions: SessionEntity[];
  nowMs: number;
  todayCollectedEtb: number;
  currency: string;
  intervalMinutes: number;
  quickDeposits: number[];
  quickExtras: number[];
  onStartSession: (params: {
    stationId: string;
    activityId?: string | null;
    initialMatches?: number;
    prepaidDepositEtb?: number;
    backdatedReferenceMs?: number | null;
    initialBillingMode?: ActiveBillingMode | null;
    initialElapsedSeconds?: number;
    alertAtMinutes?: number | null;
  }) => boolean;
  onAdjustMatches: (sessionId: string, delta: number) => void;
  onToggleStartPause: (sessionId: string) => void;
  onAdjustMinutes: (sessionId: string, deltaMinutes: number) => void;
  onSwitchBillingMode: (sessionId: string, mode: ActiveBillingMode) => void;
  onChangeActivity: (sessionId: string, activityId: string) => void;
  onMoveStation: (sessionId: string, targetStationId: string) => void;
  onAddDeposit: (sessionId: string, addedEtb: number, customAlertAtMinutes?: number | null) => void;
  onSetAlertAt: (sessionId: string, alertAtMinutes: number) => void;
  onStopAlarm: (sessionId: string) => void;
  onAddExtra: (
    sessionId: string,
    name: string,
    category: ExtraCategory,
    qty: number,
    unitPriceEtb: number,
    showUndo?: boolean
  ) => void;
  onRemoveExtra: (extraId: string) => void;
  onUpdatePlayerMode: (sessionId: string, playerMode: PlayerMode, loserPays: LoserPaysTarget) => void;
  onOpenCheckout: (sessionId: string) => void;
}

type StationFilter = 'all' | 'active' | 'idle';

export function HomeView({
  stations,
  activities,
  sessions,
  extras,
  alarmSessions,
  nowMs,
  todayCollectedEtb,
  currency,
  intervalMinutes,
  quickDeposits,
  quickExtras,
  onStartSession,
  onAdjustMatches,
  onToggleStartPause,
  onAdjustMinutes,
  onSwitchBillingMode,
  onChangeActivity,
  onMoveStation,
  onAddDeposit,
  onSetAlertAt,
  onStopAlarm,
  onAddExtra,
  onRemoveExtra,
  onUpdatePlayerMode,
  onOpenCheckout,
}: HomeViewProps) {
  const [filter, setFilter] = useState<StationFilter>('all');
  const [qaExpanded, setQaExpanded] = useState(false);
  const [qaStationId, setQaStationId] = useState<string>(stations[0]?.id ?? '');
  const [qaActivityId, setQaActivityId] = useState<string>('');
  const [qaDepositInput, setQaDepositInput] = useState('');

  const activeByStation = useMemo(() => {
    const map = new Map<string, SessionEntity>();
    sessions.forEach((s) => {
      if (isSessionActive(s.status)) map.set(s.stationId, s);
    });
    return map;
  }, [sessions]);

  const idleStations = useMemo(
    () => stations.filter((st) => !activeByStation.has(st.id)),
    [stations, activeByStation]
  );

  const qaStation = stations.find((s) => s.id === qaStationId) ?? stations[0] ?? null;
  const qaActivities = useMemo(
    () =>
      qaStation
        ? activities.filter((a) => a.stationId === qaStation.id && a.isEnabled).sort((a, b) => a.sortOrder - b.sortOrder)
        : [],
    [activities, qaStation]
  );
  const qaActivity = qaActivities.find((a) => a.id === qaActivityId) ?? qaActivities[0] ?? null;
  const qaActiveSession = qaStation ? activeByStation.get(qaStation.id) ?? null : null;
  const qaDeposit = Math.max(0, Number(qaDepositInput) || 0);
  const qaPreviewMins =
    qaActivity && qaActivity.billingMode !== 'GAME' && qaActivity.timedPricePerIntervalEtb > 0 && qaDeposit > 0
      ? calculatePrepaidMinutesPreview(qaDeposit, qaActivity.timedPricePerIntervalEtb, intervalMinutes)
      : 0;

  const filteredStations = useMemo(() => {
    const list = stations.filter((st) => {
      const hasActive = activeByStation.has(st.id);
      if (filter === 'active') return hasActive;
      if (filter === 'idle') return !hasActive;
      return true;
    });
    if (filter === 'all') {
      return [...list].sort((a, b) => {
        const sa = activeByStation.get(a.id);
        const sb = activeByStation.get(b.id);
        const rank = (s?: SessionEntity) => (!s ? 2 : s.status === 'ALARM_DUE' ? 0 : 1);
        return rank(sa) - rank(sb) || a.sortOrder - b.sortOrder;
      });
    }
    return list;
  }, [stations, activeByStation, filter]);

  const handleQuickAdd = () => {
    if (!qaStation || !qaActivity) return;
    if (qaActiveSession) {
      if (qaActiveSession.activityId !== qaActivity.id) {
        onChangeActivity(qaActiveSession.id, qaActivity.id);
        if (qaDeposit > 0) onAddDeposit(qaActiveSession.id, qaDeposit, null);
      } else if (qaActivity.billingMode === 'TIME' || qaActiveSession.activeBillingMode === 'TIME') {
        if (qaDeposit > 0) {
          onAddDeposit(qaActiveSession.id, qaDeposit, null);
        } else {
          onAdjustMinutes(qaActiveSession.id, intervalMinutes);
        }
      } else {
        onAdjustMatches(qaActiveSession.id, 1);
        if (qaDeposit > 0) onAddDeposit(qaActiveSession.id, qaDeposit, null);
      }
      setQaDepositInput('');
      return;
    }
    const mode: ActiveBillingMode = qaActivity.billingMode === 'TIME' ? 'TIME' : 'GAME';
    const ok = onStartSession({
      stationId: qaStation.id,
      activityId: qaActivity.id,
      initialMatches: mode === 'GAME' ? 1 : 0,
      prepaidDepositEtb: qaDeposit,
      initialBillingMode: mode,
    });
    if (ok) setQaDepositInput('');
  };

  return (
    <div className="space-y-5">
      {/* Sticky TIME'S UP Alarm Banner */}
      {alarmSessions.length > 0 && (
        <div className="sticky top-2 z-30 bg-[#FDECEB] border-2 border-[#D9433B] rounded-2xl p-3.5 space-y-2.5">
          {alarmSessions.map((s) => {
            const supportsTimed = s.allowedBillingMode !== 'GAME' && s.snapshotTimedPriceEtb > 0;
            const extendCost = supportsTimed ? s.snapshotTimedPriceEtb : 0;
            return (
              <div key={s.id} className="flex flex-wrap items-center justify-between gap-2.5">
                <div className="flex items-center gap-2.5 min-w-0">
                  <AlarmClock className="w-5 h-5 text-[#D9433B] shrink-0" />
                  <div className="min-w-0">
                    <p className="text-sm font-bold text-[#D9433B] leading-tight">
                      TIME&apos;S UP · {s.stationNameSnapshot}
                    </p>
                    <p className="text-xs text-[#22302A] truncate">
                      {s.activityNameSnapshot} · {s.sessionCode}
                    </p>
                  </div>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    onClick={() => onStopAlarm(s.id)}
                    className="min-h-[38px] px-3 rounded-lg bg-white border border-[#D9433B]/40 text-xs font-semibold text-[#D9433B] flex items-center gap-1.5 cursor-pointer"
                  >
                    <BellOff className="w-3.5 h-3.5" />
                    Stop Alarm
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      if (supportsTimed) {
                        onAddDeposit(s.id, extendCost, null);
                      } else {
                        const baseMin = Math.ceil(s.prepaidLimitSeconds / 60);
                        onSetAlertAt(s.id, baseMin + 5);
                      }
                    }}
                    className="min-h-[38px] px-3 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold cursor-pointer"
                  >
                    {supportsTimed
                      ? `+${formatCompactEtb(extendCost)} ${currency} (+${s.snapshotIntervalMinutes}m)`
                      : '+5m Alert'}
                  </button>
                  <button
                    type="button"
                    onClick={() => onOpenCheckout(s.id)}
                    className="min-h-[38px] px-3 rounded-lg bg-[#22302A] text-white text-xs font-semibold cursor-pointer"
                  >
                    Checkout
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      )}

      {/* Summary & Filters Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <p className="text-xs font-medium text-[#5D6F66]">Today collected</p>
          <p className="font-mono text-2xl font-bold text-[#22302A] tabular-nums tracking-tight">
            {formatEtb(todayCollectedEtb, currency)}
          </p>
        </div>

        <div className="flex items-center gap-1.5 bg-white border border-[#DCE8DF] rounded-xl p-1 self-start sm:self-auto">
          {([
            ['all', `All (${stations.length})`],
            ['active', `Active (${activeByStation.size})`],
            ['idle', `Idle (${idleStations.length})`],
          ] as [StationFilter, string][]).map(([key, label]) => (
            <button
              key={key}
              type="button"
              onClick={() => setFilter(key)}
              className={`min-h-[36px] px-3.5 rounded-lg text-xs font-semibold transition-colors cursor-pointer ${
                filter === key
                  ? 'bg-[#2E9E5B] text-white'
                  : 'text-[#5D6F66] hover:text-[#22302A] hover:bg-[#F6FBF7]'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
      </div>

      {/* Collapsible Quick Add Card with all stations pinned at top */}
      <section className="bg-white border border-[#DCE8DF] rounded-2xl p-4 space-y-3">
        <button
          type="button"
          onClick={() => setQaExpanded((v) => !v)}
          className="w-full flex items-center justify-between gap-2 text-left cursor-pointer"
        >
          <div className="min-w-0">
            <h2 className="text-sm font-bold text-[#22302A]">Quick Add</h2>
            <p className="text-xs text-[#5D6F66] truncate">
              {qaActiveSession
                ? `${qaActiveSession.stationNameSnapshot} · ${formatLastAddedLabel(
                    qaActiveSession.lastAddedAtMs ?? qaActiveSession.startedAtMs,
                    nowMs
                  )}`
                : 'Tap a station to start or expand'}
            </p>
          </div>
          {qaExpanded ? (
            <ChevronUp className="w-4 h-4 text-[#5D6F66] shrink-0" />
          ) : (
            <ChevronDown className="w-4 h-4 text-[#5D6F66] shrink-0" />
          )}
        </button>

        {/* All stations always visible at the top */}
        <div className="flex gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
          {stations.map((st) => {
            const isSelected = qaExpanded && st.id === qaStation?.id;
            const sess = activeByStation.get(st.id);
            const isAlarm = sess?.status === 'ALARM_DUE';
            return (
              <button
                key={st.id}
                type="button"
                onClick={() => {
                  if (qaExpanded && qaStation?.id === st.id) {
                    setQaExpanded(false);
                  } else {
                    setQaStationId(st.id);
                    const first = activities
                      .filter((a) => a.stationId === st.id && a.isEnabled)
                      .sort((a, b) => a.sortOrder - b.sortOrder)[0];
                    setQaActivityId(first?.id ?? '');
                    setQaExpanded(true);
                  }
                }}
                className={`min-h-[38px] px-3 rounded-lg border text-xs font-semibold whitespace-nowrap shrink-0 cursor-pointer transition-colors ${
                  isSelected
                    ? isAlarm
                      ? 'bg-[#D9433B] border-[#D9433B] text-white'
                      : 'bg-[#2E9E5B] border-[#2E9E5B] text-white'
                    : isAlarm
                      ? 'bg-[#FDECEB] border-[#D9433B] text-[#D9433B]'
                      : sess
                        ? 'bg-[#E6F6EC] border-[#2E9E5B]/40 text-[#22302A]'
                        : 'bg-[#F6FBF7] border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                }`}
              >
                {st.name}
                {isAlarm ? ' · Alarm' : sess ? ' · Live' : ''}
              </button>
            );
          })}
        </div>

        {/* Collapsible game strip + deposit + action */}
        {qaExpanded && (
          <div className="flex flex-col lg:flex-row lg:items-center gap-2.5 pt-2 border-t border-[#DCE8DF]">
            <div className="flex flex-wrap gap-1.5 flex-1">
              {qaActivities.map((act) => {
                const selected = act.id === qaActivity?.id;
                return (
                  <button
                    key={act.id}
                    type="button"
                    onClick={() => setQaActivityId(act.id)}
                    className={`min-h-[38px] px-3 rounded-lg border text-xs font-semibold cursor-pointer transition-colors ${
                      selected
                        ? 'bg-[#E6F6EC] border-[#2E9E5B] text-[#22302A]'
                        : 'bg-white border-[#DCE8DF] text-[#5D6F66] hover:text-[#22302A]'
                    }`}
                  >
                    {act.name}
                    <span className="ml-1 font-normal text-[#5D6F66]">
                      ({act.billingMode === 'TIME' ? 'Timer' : act.billingMode === 'BOTH' ? 'Both' : 'Game'})
                    </span>
                  </button>
                );
              })}
            </div>

            <div className="flex items-center gap-2">
              <div className="relative">
                <input
                  type="number"
                  min="0"
                  step="1"
                  value={qaDepositInput}
                  onChange={(e) => setQaDepositInput(e.target.value)}
                  placeholder={`Deposit (${currency})`}
                  className="w-32 h-10 px-3 rounded-lg border border-[#DCE8DF] text-xs font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
                />
                {qaPreviewMins > 0 && (
                  <span className="absolute right-2 top-1/2 -translate-y-1/2 text-[10px] font-mono text-[#2E9E5B] pointer-events-none">
                    ≈{formatMinutesLabel(qaPreviewMins)}m
                  </span>
                )}
              </div>

              <button
                type="button"
                disabled={!qaStation || !qaActivity}
                onClick={handleQuickAdd}
                className={`min-h-[40px] px-4 rounded-xl text-xs font-semibold text-white flex items-center gap-1.5 whitespace-nowrap cursor-pointer disabled:opacity-40 ${
                  qaActivity?.billingMode === 'TIME' ||
                  (qaActiveSession && qaActiveSession.activityId === qaActivity?.id && qaActiveSession.activeBillingMode === 'TIME')
                    ? 'bg-[#2F7FD8] hover:bg-[#256DC0]'
                    : 'bg-[#2E9E5B] hover:bg-[#27894E]'
                }`}
              >
                {qaActivity?.billingMode === 'TIME' ||
                (qaActiveSession && qaActiveSession.activityId === qaActivity?.id && qaActiveSession.activeBillingMode === 'TIME') ? (
                  <>
                    <Clock className="w-4 h-4" />
                    {qaActiveSession
                      ? qaActiveSession.activityId !== qaActivity?.id
                        ? 'Switch to Timer'
                        : qaDeposit > 0
                          ? 'Add Deposit'
                          : `+${intervalMinutes}m`
                      : 'Start Timed'}
                  </>
                ) : (
                  <>
                    <Plus className="w-4 h-4" />
                    {qaActiveSession && qaActiveSession.activityId !== qaActivity?.id ? 'Switch Game' : '+1 Game'}
                  </>
                )}
              </button>
            </div>
          </div>
        )}
      </section>

      {/* Station Cards Below Quick Add */}
      {filteredStations.length === 0 ? (
        <div className="bg-white border border-[#DCE8DF] rounded-2xl p-10 text-center">
          <p className="text-sm font-semibold text-[#22302A]">No stations match this filter.</p>
          <button
            type="button"
            onClick={() => setFilter('all')}
            className="mt-3 min-h-[40px] px-4 rounded-lg border border-[#DCE8DF] text-xs font-semibold text-[#2E9E5B] hover:bg-[#E6F6EC] cursor-pointer"
          >
            Show all stations
          </button>
        </div>
      ) : (
        <section className="grid grid-cols-1 lg:grid-cols-2 gap-4 items-start">
          {filteredStations.map((st) => {
            const activeSession = activeByStation.get(st.id) ?? null;
            const stActivities = activities.filter((a) => a.stationId === st.id);
            const stExtras = activeSession ? extras.filter((e) => e.sessionId === activeSession.id) : [];
            return (
              <StationCard
                key={st.id}
                station={st}
                activities={stActivities}
                activeSession={activeSession}
                sessionExtras={stExtras}
                idleStations={idleStations.filter((i) => i.id !== st.id)}
                nowMs={nowMs}
                currency={currency}
                intervalMinutes={intervalMinutes}
                quickDeposits={quickDeposits}
                quickExtras={quickExtras}
                onStartSession={onStartSession}
                onAdjustMatches={onAdjustMatches}
                onToggleStartPause={onToggleStartPause}
                onAdjustMinutes={onAdjustMinutes}
                onSwitchBillingMode={onSwitchBillingMode}
                onChangeActivity={onChangeActivity}
                onMoveStation={onMoveStation}
                onAddDeposit={onAddDeposit}
                onSetAlertAt={onSetAlertAt}
                onStopAlarm={onStopAlarm}
                onAddExtra={onAddExtra}
                onRemoveExtra={onRemoveExtra}
                onUpdatePlayerMode={onUpdatePlayerMode}
                onOpenCheckout={onOpenCheckout}
              />
            );
          })}
        </section>
      )}
    </div>
  );
}
