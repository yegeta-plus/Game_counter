import { useMemo, useRef, useState } from 'react';
import {
  ArrowRightLeft,
  Bell,
  BellOff,
  ChevronDown,
  ChevronUp,
  Clock,
  Minus,
  Pause,
  Play,
  Plus,
  ShoppingBag,
  Trash2,
  Users,
  Wallet,
} from 'lucide-react';
import {
  ActiveBillingMode,
  ActivityEntity,
  ExtraCategory,
  LOSER_PAYS_LABELS,
  LoserPaysTarget,
  PlayerMode,
  STATUS_LABELS,
  SessionEntity,
  SessionExtraEntity,
  StationEntity,
} from '../types';
import {
  calculatePrepaidMinutesPreview,
  calculateRemainingPrepaidSeconds,
  formatCompactEtb,
  formatDuration,
  formatEtb,
  formatLastAddedLabel,
  formatMinutesLabel,
  roundCurrency,
} from '../lib/billing';
import { computeLiveActiveSeconds, getLiveBreakdown } from '../lib/stateMachine';
import {
  AddExtraModal,
  AlertAtModal,
  CustomTimeAdjustModal,
  DepositAlertModal,
  MoveSessionModal,
} from './HomeModals';

interface StationCardProps {
  station: StationEntity;
  activities: ActivityEntity[];
  activeSession: SessionEntity | null;
  sessionExtras: SessionExtraEntity[];
  idleStations: StationEntity[];
  nowMs: number;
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

function modeShortLabel(mode: ActivityEntity['billingMode']): string {
  if (mode === 'GAME') return 'Per game';
  if (mode === 'TIME') return 'Timer';
  return 'Game / Timer';
}

export function StationCard({
  station,
  activities,
  activeSession,
  sessionExtras,
  idleStations,
  nowMs,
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
}: StationCardProps) {
  const enabledActivities = useMemo(
    () => activities.filter((a) => a.isEnabled).sort((a, b) => a.sortOrder - b.sortOrder),
    [activities]
  );

  // Idle state
  const [selectedActivityId, setSelectedActivityId] = useState<string>(enabledActivities[0]?.id ?? '');
  const [idleBothMode, setIdleBothMode] = useState<ActiveBillingMode>('GAME');
  const [optionsOpen, setOptionsOpen] = useState(false);
  const [depositInput, setDepositInput] = useState('');
  const [earlyStartInput, setEarlyStartInput] = useState('');
  const [alertAtInput, setAlertAtInput] = useState('');

  // Active modals
  const [modal, setModal] = useState<'none' | 'deposit' | 'alert' | 'time' | 'extra' | 'move'>('none');
  const lastTapRef = useRef<number>(0);

  const selectedActivity =
    enabledActivities.find((a) => a.id === selectedActivityId) ?? enabledActivities[0] ?? null;

  const guardTap = (fn: () => void, cooldownMs = 220) => {
    const now = Date.now();
    if (now - lastTapRef.current < cooldownMs) return;
    lastTapRef.current = now;
    fn();
  };

  // --- IDLE CARD ---
  if (!activeSession) {
    const actMode = selectedActivity?.billingMode ?? 'GAME';
    const effectiveMode: ActiveBillingMode =
      actMode === 'TIME' ? 'TIME' : actMode === 'GAME' ? 'GAME' : idleBothMode;
    const supportsTimed =
      selectedActivity !== null &&
      selectedActivity.billingMode !== 'GAME' &&
      selectedActivity.timedPricePerIntervalEtb > 0;
    const parsedDeposit = Math.max(0, Number(depositInput) || 0);
    const parsedEarly = Math.max(0, Math.round(Number(earlyStartInput) || 0));
    const parsedAlert = Math.max(0, Math.round(Number(alertAtInput) || 0));
    const invalidAlert = parsedAlert > 0 && parsedEarly >= parsedAlert;
    const previewMinutes =
      supportsTimed && selectedActivity && parsedDeposit > 0
        ? calculatePrepaidMinutesPreview(parsedDeposit, selectedActivity.timedPricePerIntervalEtb, intervalMinutes)
        : 0;

    const handleStart = () => {
      if (!selectedActivity || invalidAlert) return;
      guardTap(() => {
        const ok = onStartSession({
          stationId: station.id,
          activityId: selectedActivity.id,
          initialMatches: effectiveMode === 'GAME' ? 1 : 0,
          prepaidDepositEtb: parsedDeposit,
          backdatedReferenceMs: parsedEarly > 0 ? Date.now() - parsedEarly * 60_000 : null,
          initialBillingMode: effectiveMode,
          initialElapsedSeconds: parsedEarly * 60,
          alertAtMinutes: parsedAlert > 0 ? parsedAlert : null,
        });
        if (ok) {
          setDepositInput('');
          setEarlyStartInput('');
          setAlertAtInput('');
          setOptionsOpen(false);
        }
      }, 300);
    };

    return (
      <article className="bg-white border border-[#DCE8DF] rounded-2xl p-4 flex flex-col gap-3">
        <div className="flex items-start justify-between gap-2">
          <div>
            <h3 className="text-base font-bold text-[#22302A] tracking-tight">{station.name}</h3>
            <p className="text-xs text-[#5D6F66] mt-0.5">
              Idle
              {selectedActivity ? ` · ${modeShortLabel(selectedActivity.billingMode)}` : ''}
            </p>
          </div>
          {selectedActivity && (
            <p className="text-xs font-mono text-[#5D6F66] tabular-nums text-right">
              {selectedActivity.billingMode === 'GAME'
                ? `${formatCompactEtb(selectedActivity.pricePerGameEtb)} ${currency}/g`
                : selectedActivity.billingMode === 'TIME'
                  ? `${formatCompactEtb(selectedActivity.timedPricePerIntervalEtb)} ${currency}/${intervalMinutes}m`
                  : `${formatCompactEtb(selectedActivity.pricePerGameEtb)}/g · ${formatCompactEtb(selectedActivity.timedPricePerIntervalEtb)}/${intervalMinutes}m`}
            </p>
          )}
        </div>

        {/* Game buttons */}
        <div className="flex flex-wrap gap-1.5">
          {enabledActivities.map((act) => {
            const active = act.id === selectedActivity?.id;
            return (
              <button
                key={act.id}
                type="button"
                onClick={() => {
                  setSelectedActivityId(act.id);
                  if (act.billingMode === 'TIME') setIdleBothMode('TIME');
                  if (act.billingMode === 'GAME') setIdleBothMode('GAME');
                }}
                className={`min-h-[38px] px-3 py-1.5 rounded-lg border text-xs font-semibold transition-colors cursor-pointer ${
                  active
                    ? 'bg-[#22302A] border-[#22302A] text-white'
                    : 'bg-[#F6FBF7] border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                }`}
              >
                {act.name}
                <span className={`ml-1.5 font-normal ${active ? 'text-white/75' : 'text-[#5D6F66]'}`}>
                  {act.billingMode === 'TIME' ? 'Timer' : act.billingMode === 'BOTH' ? 'Both' : 'Game'}
                </span>
              </button>
            );
          })}
        </div>

        {/* Mode selector ONLY for hybrid BOTH games (PS4 1 Car Simulator) */}
        {actMode === 'BOTH' && (
          <div className="grid grid-cols-2 gap-1.5 bg-[#F6FBF7] p-1 rounded-lg border border-[#DCE8DF]">
            <button
              type="button"
              onClick={() => setIdleBothMode('GAME')}
              className={`min-h-[34px] rounded-md text-xs font-semibold cursor-pointer transition-colors ${
                idleBothMode === 'GAME' ? 'bg-white text-[#22302A] border border-[#DCE8DF]' : 'text-[#5D6F66]'
              }`}
            >
              Per game
            </button>
            <button
              type="button"
              onClick={() => setIdleBothMode('TIME')}
              className={`min-h-[34px] rounded-md text-xs font-semibold cursor-pointer transition-colors ${
                idleBothMode === 'TIME' ? 'bg-white text-[#2F7FD8] border border-[#DCE8DF]' : 'text-[#5D6F66]'
              }`}
            >
              Timer
            </button>
          </div>
        )}

        {/* Collapsible Deposit · Early start · Alert options */}
        <div className="border-t border-[#DCE8DF] pt-2.5">
          <button
            type="button"
            onClick={() => setOptionsOpen((v) => !v)}
            className="w-full flex items-center justify-between text-xs font-semibold text-[#5D6F66] hover:text-[#22302A] py-1 cursor-pointer"
          >
            <span>
              Deposit · Early start · Alert
              {(parsedDeposit > 0 || parsedEarly > 0 || parsedAlert > 0) && (
                <span className="ml-1.5 font-mono text-[#2E9E5B]">
                  (
                  {[
                    parsedDeposit > 0 ? `${formatCompactEtb(parsedDeposit)} ${currency}` : '',
                    parsedEarly > 0 ? `${parsedEarly}m ago` : '',
                    parsedAlert > 0 ? `alert ${parsedAlert}m` : '',
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                  )
                </span>
              )}
            </span>
            {optionsOpen ? <ChevronUp className="w-4 h-4" /> : <ChevronDown className="w-4 h-4" />}
          </button>

          {optionsOpen && (
            <div className="mt-2.5 space-y-3 pt-2 border-t border-[#DCE8DF]/70">
              {supportsTimed && selectedActivity && (
                <div>
                  <p className="text-[11px] font-semibold text-[#5D6F66] mb-1.5">Exact timer presets</p>
                  <div className="grid grid-cols-4 gap-1.5">
                    {[10, 20, 30, 60].map((mins) => {
                      const exactEtb = roundCurrency(
                        (mins / Math.max(1, intervalMinutes)) * selectedActivity.timedPricePerIntervalEtb
                      );
                      return (
                        <button
                          key={mins}
                          type="button"
                          onClick={() => {
                            setDepositInput(String(exactEtb));
                            setAlertAtInput(String(mins));
                            if (actMode === 'BOTH') setIdleBothMode('TIME');
                          }}
                          className="min-h-[34px] rounded-md border border-[#DCE8DF] bg-[#E6F6EC] text-[11px] font-mono font-semibold text-[#22302A] hover:border-[#2E9E5B] tabular-nums cursor-pointer"
                        >
                          {mins}m·{formatCompactEtb(exactEtb)}
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}

              <div>
                <div className="flex items-center justify-between mb-1">
                  <span className="text-[11px] font-semibold text-[#5D6F66]">Deposit ({currency})</span>
                  {previewMinutes > 0 && (
                    <span className="text-[11px] font-mono text-[#2E9E5B] tabular-nums">
                      ≈ {formatMinutesLabel(previewMinutes)} min
                    </span>
                  )}
                </div>
                <div className="flex items-center gap-1.5">
                  <input
                    type="number"
                    min="0"
                    step="1"
                    value={depositInput}
                    onChange={(e) => setDepositInput(e.target.value)}
                    placeholder="0"
                    className="w-24 h-9 px-2.5 rounded-lg border border-[#DCE8DF] text-xs font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
                  />
                  <div className="flex flex-wrap gap-1 flex-1">
                    {quickDeposits.slice(0, 4).map((amt) => (
                      <button
                        key={amt}
                        type="button"
                        onClick={() => setDepositInput(String(amt))}
                        className="h-9 px-2 rounded-md border border-[#DCE8DF] bg-[#F6FBF7] text-[11px] font-mono text-[#22302A] hover:border-[#2E9E5B] tabular-nums cursor-pointer"
                      >
                        {formatCompactEtb(amt)}
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-2.5">
                <div>
                  <span className="text-[11px] font-semibold text-[#5D6F66]">Early start (min)</span>
                  <input
                    type="number"
                    min="0"
                    step="1"
                    value={earlyStartInput}
                    onChange={(e) => setEarlyStartInput(e.target.value)}
                    placeholder="0"
                    className="mt-1 w-full h-9 px-2.5 rounded-lg border border-[#DCE8DF] text-xs font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
                  />
                  <div className="flex gap-1 mt-1">
                    {[5, 10, 15].map((m) => (
                      <button
                        key={m}
                        type="button"
                        onClick={() => setEarlyStartInput(String(m))}
                        className={`flex-1 h-7 rounded border text-[11px] font-mono cursor-pointer ${
                          parsedEarly === m
                            ? 'bg-[#22302A] border-[#22302A] text-white'
                            : 'bg-[#F6FBF7] border-[#DCE8DF] text-[#5D6F66] hover:text-[#22302A]'
                        }`}
                      >
                        {m}m
                      </button>
                    ))}
                  </div>
                </div>

                <div>
                  <span className="text-[11px] font-semibold text-[#5D6F66]">Alert at (min)</span>
                  <input
                    type="number"
                    min="0"
                    step="1"
                    value={alertAtInput}
                    onChange={(e) => setAlertAtInput(e.target.value)}
                    placeholder="Off"
                    className="mt-1 w-full h-9 px-2.5 rounded-lg border border-[#DCE8DF] text-xs font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
                  />
                  <div className="flex gap-1 mt-1">
                    {[10, 20, 30].map((m) => (
                      <button
                        key={m}
                        type="button"
                        onClick={() => setAlertAtInput(String(m))}
                        className={`flex-1 h-7 rounded border text-[11px] font-mono cursor-pointer ${
                          parsedAlert === m
                            ? 'bg-[#2F7FD8] border-[#2F7FD8] text-white'
                            : 'bg-[#F6FBF7] border-[#DCE8DF] text-[#5D6F66] hover:text-[#22302A]'
                        }`}
                      >
                        {m}m
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              {invalidAlert && (
                <p className="text-xs text-[#D9433B] bg-[#FDECEB] border border-[#D9433B]/30 rounded-lg px-2.5 py-1.5">
                  Early start ({parsedEarly}m) must be less than Alert at ({parsedAlert}m).
                </p>
              )}
            </div>
          )}
        </div>

        <button
          type="button"
          disabled={!selectedActivity || invalidAlert}
          onClick={handleStart}
          className={`mt-auto min-h-[44px] w-full rounded-xl text-sm font-semibold flex items-center justify-center gap-2 transition-colors disabled:opacity-40 cursor-pointer ${
            effectiveMode === 'TIME'
              ? 'bg-[#2F7FD8] hover:bg-[#256DC0] text-white'
              : 'bg-[#2E9E5B] hover:bg-[#27894E] text-white'
          }`}
        >
          {effectiveMode === 'TIME' ? (
            <>
              <Clock className="w-4 h-4" />
              Start Timer
            </>
          ) : (
            <>
              <Plus className="w-4 h-4" />
              Start + 1 Match
            </>
          )}
        </button>
      </article>
    );
  }

  // --- ACTIVE CARD ---
  const isAlarm = activeSession.status === 'ALARM_DUE';
  const isRunning = activeSession.status === 'RUNNING';
  const isGameMode = activeSession.activeBillingMode === 'GAME';
  const liveElapsed = computeLiveActiveSeconds(
    activeSession.accumulatedActiveSeconds,
    activeSession.status,
    activeSession.runningSinceEpochMs,
    nowMs
  );
  const breakdown = getLiveBreakdown(activeSession, nowMs);
  const hasLimit = activeSession.prepaidLimitSeconds > 0;
  const remainingSecs = hasLimit
    ? calculateRemainingPrepaidSeconds(activeSession.prepaidLimitSeconds, liveElapsed)
    : 0;
  const progressPct = hasLimit
    ? Math.min(100, Math.round((liveElapsed / Math.max(1, activeSession.prepaidLimitSeconds)) * 100))
    : 0;

  const rateText =
    activeSession.activeBillingMode === 'TIME'
      ? `${formatCompactEtb(activeSession.snapshotTimedPriceEtb)} ${currency}/${activeSession.snapshotIntervalMinutes}m`
      : `${formatCompactEtb(activeSession.snapshotPricePerGameEtb)} ${currency}/g`;

  const lastAddedText = activeSession.lastAddedAtMs
    ? formatLastAddedLabel(activeSession.lastAddedAtMs, nowMs)
    : 'No recent add';

  return (
    <>
      <article
        className={`bg-white rounded-2xl p-4 flex flex-col gap-3 ${
          isAlarm ? 'border-2 border-[#D9433B]' : 'border border-[#2E9E5B]/40'
        }`}
      >
        {/* Header */}
        <div className="flex items-start justify-between gap-2">
          <div className="min-w-0">
            <div className="flex items-baseline gap-2 flex-wrap">
              <h3 className="text-base font-bold text-[#22302A] tracking-tight">{station.name}</h3>
              <span
                className={`text-xs font-semibold ${
                  isAlarm ? 'text-[#D9433B]' : isRunning ? 'text-[#2E9E5B]' : 'text-[#D9822B]'
                }`}
              >
                {STATUS_LABELS[activeSession.status]}
              </span>
            </div>
            <p className="text-[11px] text-[#5D6F66] font-mono mt-0.5 tabular-nums">
              {activeSession.sessionCode} · {rateText} · {lastAddedText}
            </p>
          </div>
          <div className="text-right shrink-0">
            <p className="font-mono text-lg font-bold text-[#22302A] tabular-nums leading-tight">
              {formatCompactEtb(breakdown.finalTotalEtb)} <span className="text-xs font-medium text-[#5D6F66]">{currency}</span>
            </p>
            <p className="font-mono text-xs text-[#5D6F66] tabular-nums">{formatDuration(liveElapsed)}</p>
          </div>
        </div>

        {/* Game Switcher Dropdown */}
        <div className="flex items-center gap-2">
          <select
            aria-label={`Change game on ${station.name}`}
            value={activeSession.activityId}
            onChange={(e) => onChangeActivity(activeSession.id, e.target.value)}
            className="flex-1 h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] text-xs font-semibold text-[#22302A] focus:outline-none focus:border-[#2E9E5B] cursor-pointer"
          >
            {enabledActivities.map((act) => (
              <option key={act.id} value={act.id}>
                {act.name} ({modeShortLabel(act.billingMode)})
              </option>
            ))}
          </select>

          {activeSession.allowedBillingMode === 'BOTH' && (
            <div className="flex rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] p-0.5 shrink-0">
              <button
                type="button"
                onClick={() => onSwitchBillingMode(activeSession.id, 'GAME')}
                className={`px-2.5 h-8 rounded-md text-xs font-semibold cursor-pointer ${
                  isGameMode ? 'bg-white text-[#22302A] border border-[#DCE8DF]' : 'text-[#5D6F66]'
                }`}
              >
                Game
              </button>
              <button
                type="button"
                onClick={() => onSwitchBillingMode(activeSession.id, 'TIME')}
                className={`px-2.5 h-8 rounded-md text-xs font-semibold cursor-pointer ${
                  !isGameMode ? 'bg-white text-[#2F7FD8] border border-[#DCE8DF]' : 'text-[#5D6F66]'
                }`}
              >
                Time
              </button>
            </div>
          )}
        </div>

        {/* Alert / Deposit Progress */}
        {(hasLimit || activeSession.prepaidDepositEtb > 0) && (
          <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl px-3 py-2 space-y-1.5">
            <div className="flex items-center justify-between text-xs gap-2">
              <span className="text-[#5D6F66] font-mono tabular-nums">
                Deposit {formatCompactEtb(activeSession.prepaidDepositEtb)} {currency}
                {breakdown.refundEtb > 0 ? ` · Refund ${formatCompactEtb(breakdown.refundEtb)}` : ''}
              </span>
              {hasLimit && (
                <span
                  className={`font-mono font-semibold tabular-nums ${
                    isAlarm || remainingSecs === 0 ? 'text-[#D9433B]' : 'text-[#2F7FD8]'
                  }`}
                >
                  {remainingSecs === 0
                    ? `Overdue`
                    : `${formatDuration(remainingSecs)} left`}
                </span>
              )}
            </div>
            {hasLimit && (
              <div className="h-1.5 w-full rounded-full bg-[#DCE8DF] overflow-hidden">
                <div
                  className={`h-full transition-all ${
                    isAlarm || progressPct >= 100
                      ? 'bg-[#D9433B]'
                      : progressPct >= 80
                        ? 'bg-[#D9822B]'
                        : 'bg-[#2E9E5B]'
                  }`}
                  style={{ width: `${progressPct}%` }}
                />
              </div>
            )}
          </div>
        )}

        {/* Stop Alarm inline CTA */}
        {isAlarm && (
          <button
            type="button"
            onClick={() => onStopAlarm(activeSession.id)}
            className="min-h-[42px] w-full rounded-xl bg-[#D9433B] hover:bg-[#C13831] text-white text-xs font-bold flex items-center justify-center gap-2 cursor-pointer"
          >
            <BellOff className="w-4 h-4" />
            Stop Alarm (Keep Session Paused)
          </button>
        )}

        {/* Mode-smart primary counter / timer */}
        {isGameMode ? (
          <div className="grid grid-cols-[44px_1fr_44px] items-center gap-2 bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-1.5">
            <button
              type="button"
              aria-label={`Remove 1 game on ${station.name}`}
              disabled={activeSession.matchCount <= 0}
              onClick={() => guardTap(() => onAdjustMatches(activeSession.id, -1), 180)}
              className="h-10 rounded-lg bg-white border border-[#DCE8DF] flex items-center justify-center text-[#22302A] hover:border-[#D9433B] hover:text-[#D9433B] disabled:opacity-40 cursor-pointer"
            >
              <Minus className="w-4 h-4" />
            </button>
            <div className="text-center">
              <p className="font-mono text-base font-bold text-[#22302A] tabular-nums">
                {activeSession.matchCount} {activeSession.matchCount === 1 ? 'Game' : 'Games'}
              </p>
              <p className="text-[11px] text-[#5D6F66]">
                {activeSession.currentSegmentMatches !== activeSession.matchCount
                  ? `${activeSession.currentSegmentMatches} in segment`
                  : 'Per-game mode'}
              </p>
            </div>
            <button
              type="button"
              aria-label={`Add 1 game on ${station.name}`}
              onClick={() => guardTap(() => onAdjustMatches(activeSession.id, 1), 180)}
              className="h-10 rounded-lg bg-[#2E9E5B] text-white flex items-center justify-center hover:bg-[#27894E] cursor-pointer"
            >
              <Plus className="w-4 h-4" />
            </button>
          </div>
        ) : (
          <div className="space-y-2">
            <button
              type="button"
              onClick={() => onToggleStartPause(activeSession.id)}
              className={`min-h-[42px] w-full rounded-xl text-xs font-semibold flex items-center justify-center gap-2 cursor-pointer transition-colors ${
                isRunning
                  ? 'bg-[#FEF4E8] border border-[#D9822B]/40 text-[#D9822B] hover:bg-[#FDEBD2]'
                  : 'bg-[#E8F1FC] border border-[#2F7FD8]/40 text-[#2F7FD8] hover:bg-[#D9E8FA]'
              }`}
            >
              {isRunning ? (
                <>
                  <Pause className="w-4 h-4" />
                  Pause Timer
                </>
              ) : (
                <>
                  <Play className="w-4 h-4" />
                  Resume Timer
                </>
              )}
            </button>
            <div className="grid grid-cols-5 gap-1">
              {[-1, 1, 5, 10].map((m) => (
                <button
                  key={m}
                  type="button"
                  onClick={() => onAdjustMinutes(activeSession.id, m)}
                  className="h-9 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] text-[11px] font-mono font-semibold text-[#22302A] hover:border-[#2E9E5B] tabular-nums cursor-pointer"
                >
                  {m > 0 ? `+${m}m` : `${m}m`}
                </button>
              ))}
              <button
                type="button"
                onClick={() => setModal('time')}
                className="h-9 rounded-lg border border-[#DCE8DF] bg-white text-[11px] font-semibold text-[#5D6F66] hover:text-[#22302A] hover:border-[#2E9E5B] cursor-pointer"
              >
                ±m
              </button>
            </div>
          </div>
        )}

        {/* Multiplayer & Loser-pays */}
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() =>
              onUpdatePlayerMode(
                activeSession.id,
                activeSession.playerMode === 'SINGLE_PLAYER' ? 'MULTIPLAYER' : 'SINGLE_PLAYER',
                activeSession.playerMode === 'SINGLE_PLAYER' ? 'SPLIT' : 'NONE'
              )
            }
            className={`h-8 px-2.5 rounded-lg border text-[11px] font-semibold flex items-center gap-1.5 cursor-pointer shrink-0 ${
              activeSession.playerMode === 'MULTIPLAYER'
                ? 'bg-[#E8F1FC] border-[#2F7FD8]/40 text-[#2F7FD8]'
                : 'bg-white border-[#DCE8DF] text-[#5D6F66] hover:text-[#22302A]'
            }`}
          >
            <Users className="w-3.5 h-3.5" />
            {activeSession.playerMode === 'MULTIPLAYER' ? 'Multi' : '1P'}
          </button>
          {activeSession.playerMode === 'MULTIPLAYER' && (
            <select
              aria-label="Loser pays target"
              value={activeSession.loserPaysTarget}
              onChange={(e) =>
                onUpdatePlayerMode(activeSession.id, 'MULTIPLAYER', e.target.value as LoserPaysTarget)
              }
              className="flex-1 h-8 px-2 rounded-lg border border-[#DCE8DF] bg-white text-[11px] font-medium text-[#22302A] cursor-pointer"
            >
              {(Object.keys(LOSER_PAYS_LABELS) as LoserPaysTarget[]).map((k) => (
                <option key={k} value={k}>
                  {LOSER_PAYS_LABELS[k]}
                </option>
              ))}
            </select>
          )}
        </div>

        {/* Utility row */}
        <div className="grid grid-cols-4 gap-1.5">
          <button
            type="button"
            onClick={() => setModal('deposit')}
            className="h-9 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-[11px] font-semibold text-[#22302A] flex items-center justify-center gap-1 cursor-pointer"
          >
            <Wallet className="w-3.5 h-3.5 text-[#2E9E5B]" />
            Deposit
          </button>
          <button
            type="button"
            onClick={() => setModal('alert')}
            className="h-9 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-[11px] font-semibold text-[#22302A] flex items-center justify-center gap-1 cursor-pointer"
          >
            <Bell className="w-3.5 h-3.5 text-[#2F7FD8]" />
            Alert
          </button>
          <button
            type="button"
            onClick={() => setModal('extra')}
            className="h-9 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-[11px] font-semibold text-[#22302A] flex items-center justify-center gap-1 cursor-pointer"
          >
            <ShoppingBag className="w-3.5 h-3.5 text-[#D9822B]" />
            ({sessionExtras.length})
          </button>
          <button
            type="button"
            onClick={() => setModal('move')}
            className="h-9 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-[11px] font-semibold text-[#22302A] flex items-center justify-center gap-1 cursor-pointer"
          >
            <ArrowRightLeft className="w-3.5 h-3.5 text-[#5D6F66]" />
            Move
          </button>
        </div>

        {/* Add Birr quick extra strip */}
        {quickExtras.length > 0 && (
          <div className="flex items-center gap-1.5 flex-wrap">
            <span className="text-[11px] text-[#5D6F66] font-medium">Add {currency}:</span>
            {quickExtras.map((amt) => (
              <button
                key={amt}
                type="button"
                onClick={() =>
                  onAddExtra(activeSession.id, `Quick +${formatCompactEtb(amt)}`, 'EXTRA_FEE', 1, amt, true)
                }
                className="h-7 px-2 rounded-md border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] hover:bg-[#E6F6EC] text-[11px] font-mono font-semibold text-[#22302A] tabular-nums cursor-pointer"
              >
                +{formatCompactEtb(amt)}
              </button>
            ))}
          </div>
        )}

        {/* Extras list */}
        {sessionExtras.length > 0 && (
          <ul className="divide-y divide-[#DCE8DF] border-t border-[#DCE8DF] pt-1">
            {sessionExtras.map((ex) => (
              <li key={ex.id} className="flex items-center justify-between gap-2 py-1.5 text-xs">
                <span className="text-[#22302A] truncate">
                  {ex.quantity}× {ex.name}
                </span>
                <div className="flex items-center gap-2 shrink-0">
                  <span className="font-mono text-[#5D6F66] tabular-nums">
                    {formatCompactEtb(ex.totalEtb)} {currency}
                  </span>
                  <button
                    type="button"
                    aria-label={`Remove ${ex.name}`}
                    onClick={() => onRemoveExtra(ex.id)}
                    className="p-1 text-[#5D6F66] hover:text-[#D9433B] cursor-pointer"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>
              </li>
            ))}
          </ul>
        )}

        {/* Checkout CTA */}
        <button
          type="button"
          onClick={() => onOpenCheckout(activeSession.id)}
          className="mt-auto min-h-[44px] w-full rounded-xl bg-[#22302A] hover:bg-[#19241F] text-white text-sm font-semibold flex items-center justify-center gap-2 cursor-pointer transition-colors"
        >
          Finish & Checkout · {formatEtb(breakdown.finalTotalEtb, currency)}
        </button>
      </article>

      {modal === 'deposit' && (
        <DepositAlertModal
          session={activeSession}
          nowMs={nowMs}
          currency={currency}
          quickDeposits={quickDeposits}
          onApply={(amt, alertMin) => onAddDeposit(activeSession.id, amt, alertMin)}
          onClose={() => setModal('none')}
        />
      )}
      {modal === 'alert' && (
        <AlertAtModal
          session={activeSession}
          nowMs={nowMs}
          onSave={(alertMin) => onSetAlertAt(activeSession.id, alertMin)}
          onClose={() => setModal('none')}
        />
      )}
      {modal === 'time' && (
        <CustomTimeAdjustModal
          stationName={station.name}
          onApply={(deltaMin) => onAdjustMinutes(activeSession.id, deltaMin)}
          onClose={() => setModal('none')}
        />
      )}
      {modal === 'extra' && (
        <AddExtraModal
          stationName={station.name}
          currency={currency}
          onAdd={(name, cat, qty, price) => onAddExtra(activeSession.id, name, cat, qty, price, true)}
          onClose={() => setModal('none')}
        />
      )}
      {modal === 'move' && (
        <MoveSessionModal
          session={activeSession}
          idleStations={idleStations}
          onMove={(targetId) => onMoveStation(activeSession.id, targetId)}
          onClose={() => setModal('none')}
        />
      )}
    </>
  );
}
