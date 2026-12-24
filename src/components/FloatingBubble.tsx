import { useMemo, useRef, useState } from 'react';
import { ChevronDown, ChevronUp, Clock, Minus, Pause, Play, Plus, X } from 'lucide-react';
import {
  ActiveBillingMode,
  ActivityEntity,
  BubblePreferences,
  SessionEntity,
  StationEntity,
  isSessionActive,
} from '../types';
import {
  formatCompactEtb,
  formatDuration,
  formatLastAddedLabel,
} from '../lib/billing';
import { computeLiveActiveSeconds, getLiveBreakdown } from '../lib/stateMachine';

interface FloatingBubbleProps {
  bubble: BubblePreferences;
  stations: StationEntity[];
  activities: ActivityEntity[];
  sessions: SessionEntity[];
  nowMs: number;
  currency: string;
  intervalMinutes: number;
  onUpdateBubble: (next: Partial<BubblePreferences>) => void;
  onDismissBubble: () => void;
  onStartSession: (params: {
    stationId: string;
    activityId?: string | null;
    initialMatches?: number;
    initialBillingMode?: ActiveBillingMode | null;
  }) => boolean;
  onAdjustMatches: (sessionId: string, delta: number) => void;
  onToggleStartPause: (sessionId: string) => void;
  onAdjustMinutes: (sessionId: string, deltaMinutes: number) => void;
  onOpenCheckout: (sessionId: string) => void;
}

export function FloatingBubble({
  bubble,
  stations,
  activities,
  sessions,
  nowMs,
  currency,
  intervalMinutes,
  onUpdateBubble,
  onDismissBubble,
  onStartSession,
  onAdjustMatches,
  onToggleStartPause,
  onAdjustMinutes,
  onOpenCheckout,
}: FloatingBubbleProps) {
  const [dragging, setDragging] = useState(false);
  const [overDismiss, setOverDismiss] = useState(false);
  const [dragPos, setDragPos] = useState<{ x: number; y: number } | null>(null);
  const [qaOpen, setQaOpen] = useState(true);
  const [qaStationId, setQaStationId] = useState(stations[0]?.id ?? '');
  const [qaActivityId, setQaActivityId] = useState('');

  const pointerStartRef = useRef<{ x: number; y: number; origX: number; origY: number; moved: boolean } | null>(null);
  const dismissTargetRef = useRef<HTMLDivElement>(null);
  const vibratedRef = useRef(false);

  const activeSessions = useMemo(() => sessions.filter((s) => isSessionActive(s.status)), [sessions]);
  const hasAlarm = activeSessions.some((s) => s.status === 'ALARM_DUE');

  const latestAddedMs = useMemo(() => {
    let maxTs = 0;
    sessions.forEach((s) => {
      if (s.lastAddedAtMs && s.lastAddedAtMs > maxTs) maxTs = s.lastAddedAtMs;
    });
    return maxTs || null;
  }, [sessions]);

  const lastAddedText = latestAddedMs ? formatLastAddedLabel(latestAddedMs, nowMs) : 'No items added yet';

  const activeByStation = useMemo(() => {
    const map = new Map<string, SessionEntity>();
    activeSessions.forEach((s) => map.set(s.stationId, s));
    return map;
  }, [activeSessions]);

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

  const isInsideDismiss = (clientX: number, clientY: number) => {
    const el = dismissTargetRef.current;
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    const cx = rect.left + rect.width / 2;
    const cy = rect.top + rect.height / 2;
    const nearCircle = Math.hypot(clientX - cx, clientY - cy) <= 72;
    const nearBottomCenter =
      clientY >= window.innerHeight - 140 && Math.abs(clientX - window.innerWidth / 2) <= 110;
    return nearCircle || nearBottomCenter;
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLButtonElement>) => {
    e.currentTarget.setPointerCapture(e.pointerId);
    const rightOffset = bubble.x;
    const bottomOffset = bubble.y;
    pointerStartRef.current = {
      x: e.clientX,
      y: e.clientY,
      origX: rightOffset,
      origY: bottomOffset,
      moved: false,
    };
    setDragPos({ x: rightOffset, y: bottomOffset });
    setDragging(true);
    vibratedRef.current = false;
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLButtonElement>) => {
    const start = pointerStartRef.current;
    if (!start) return;
    const dx = e.clientX - start.x;
    const dy = e.clientY - start.y;
    if (!start.moved && Math.hypot(dx, dy) > 6) {
      start.moved = true;
    }
    const maxX = Math.max(12, window.innerWidth - 68);
    const maxY = Math.max(12, window.innerHeight - 68);
    const nextX = Math.max(12, Math.min(maxX, start.origX - dx));
    const nextY = Math.max(12, Math.min(maxY, start.origY - dy));
    setDragPos({ x: nextX, y: nextY });

    const inside = start.moved && isInsideDismiss(e.clientX, e.clientY);
    setOverDismiss(inside);
    if (inside && !vibratedRef.current) {
      vibratedRef.current = true;
      navigator.vibrate?.(15);
    } else if (!inside) {
      vibratedRef.current = false;
    }
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLButtonElement>) => {
    const start = pointerStartRef.current;
    pointerStartRef.current = null;
    setDragging(false);

    if (start && start.moved && isInsideDismiss(e.clientX, e.clientY)) {
      setOverDismiss(false);
      setDragPos(null);
      onDismissBubble();
      return;
    }

    if (start && !start.moved) {
      setOverDismiss(false);
      setDragPos(null);
      if (!bubble.isExpanded) {
        setQaOpen(true);
      }
      onUpdateBubble({ isExpanded: !bubble.isExpanded });
      return;
    }

    if (dragPos) {
      onUpdateBubble({ x: dragPos.x, y: dragPos.y });
    }
    setOverDismiss(false);
    setDragPos(null);
  };

  const handleQaAdd = () => {
    if (!qaStation || !qaActivity) return;
    if (qaActiveSession) {
      if (qaActivity.billingMode === 'TIME' || qaActiveSession.activeBillingMode === 'TIME') {
        onAdjustMinutes(qaActiveSession.id, intervalMinutes);
      } else {
        onAdjustMatches(qaActiveSession.id, 1);
      }
      return;
    }
    const mode: ActiveBillingMode = qaActivity.billingMode === 'TIME' ? 'TIME' : 'GAME';
    onStartSession({
      stationId: qaStation.id,
      activityId: qaActivity.id,
      initialMatches: mode === 'GAME' ? 1 : 0,
      initialBillingMode: mode,
    });
  };

  const posStyle = dragPos ?? { x: bubble.x, y: bubble.y };

  return (
    <div className="no-print">
      {/* Bottom-center red X drag-to-close target */}
      {dragging && (
        <div className="fixed inset-x-0 bottom-8 z-[60] flex flex-col items-center gap-2 pointer-events-none">
          <div
            ref={dismissTargetRef}
            className={`w-16 h-16 rounded-full bg-[#D9433B] text-white border-2 border-white flex items-center justify-center transition-transform duration-150 ${
              overDismiss ? 'scale-120' : 'scale-100'
            }`}
          >
            <X className="w-7 h-7" />
          </div>
          <span
            className={`px-2.5 py-1 rounded-lg text-[11px] font-bold text-white ${
              overDismiss ? 'bg-[#D9433B]' : 'bg-[#22302A]/85'
            }`}
          >
            {overDismiss ? 'Release to close' : 'Drag here to close'}
          </span>
        </div>
      )}

      {/* Expanded Quick Panel */}
      {bubble.isExpanded ? (
        <div className="fixed right-4 bottom-20 lg:bottom-6 z-50 w-[min(360px,calc(100vw-2rem))] max-h-[75vh] bg-white border border-[#DCE8DF] rounded-2xl overflow-hidden flex flex-col">
          {/* Header */}
          <div className="px-4 py-3 bg-[#22302A] text-white flex items-center justify-between gap-2">
            <div className="min-w-0">
              <p className="text-sm font-bold leading-tight">PlusZone Quick Panel</p>
              <p className="text-[11px] text-white/75 font-mono truncate">{lastAddedText}</p>
            </div>
            <button
              type="button"
              onClick={() => onUpdateBubble({ isExpanded: false })}
              className="h-8 px-2.5 rounded-lg bg-white/10 hover:bg-white/20 text-xs font-semibold flex items-center gap-1 cursor-pointer shrink-0"
            >
              Collapse
            </button>
          </div>

          <div className="overflow-y-auto p-3 space-y-3">
            {/* Collapsible Quick Add */}
            <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-2.5 space-y-2">
              <button
                type="button"
                onClick={() => setQaOpen((v) => !v)}
                className="w-full flex items-center justify-between text-xs font-bold text-[#22302A] cursor-pointer"
              >
                <span>Quick Add · {lastAddedText}</span>
                {qaOpen ? <ChevronUp className="w-4 h-4" /> : <ChevronDown className="w-4 h-4" />}
              </button>

              {qaOpen && (
                <div className="space-y-2 pt-1">
                  <div className="flex gap-1 overflow-x-auto no-scrollbar">
                    {stations.map((st) => {
                      const active = st.id === qaStation?.id;
                      return (
                        <button
                          key={st.id}
                          type="button"
                          onClick={() => {
                            setQaStationId(st.id);
                            const first = activities
                              .filter((a) => a.stationId === st.id && a.isEnabled)
                              .sort((a, b) => a.sortOrder - b.sortOrder)[0];
                            setQaActivityId(first?.id ?? '');
                          }}
                          className={`h-8 px-2.5 rounded-lg border text-[11px] font-semibold whitespace-nowrap shrink-0 cursor-pointer ${
                            active
                              ? 'bg-[#22302A] border-[#22302A] text-white'
                              : 'bg-white border-[#DCE8DF] text-[#22302A]'
                          }`}
                        >
                          {st.name}
                        </button>
                      );
                    })}
                  </div>
                  <div className="flex flex-wrap gap-1">
                    {qaActivities.map((act) => (
                      <button
                        key={act.id}
                        type="button"
                        onClick={() => setQaActivityId(act.id)}
                        className={`h-7 px-2 rounded-md border text-[11px] font-semibold cursor-pointer ${
                          act.id === qaActivity?.id
                            ? 'bg-[#E6F6EC] border-[#2E9E5B] text-[#22302A]'
                            : 'bg-white border-[#DCE8DF] text-[#5D6F66]'
                        }`}
                      >
                        {act.name}
                      </button>
                    ))}
                  </div>
                  <button
                    type="button"
                    onClick={handleQaAdd}
                    className={`w-full h-9 rounded-lg text-xs font-semibold text-white flex items-center justify-center gap-1.5 cursor-pointer ${
                      qaActivity?.billingMode === 'TIME' || qaActiveSession?.activeBillingMode === 'TIME'
                        ? 'bg-[#2F7FD8]'
                        : 'bg-[#2E9E5B]'
                    }`}
                  >
                    {qaActivity?.billingMode === 'TIME' || qaActiveSession?.activeBillingMode === 'TIME' ? (
                      <>
                        <Clock className="w-3.5 h-3.5" />
                        {qaActiveSession ? `+${intervalMinutes}m` : 'Start Timed'}
                      </>
                    ) : (
                      <>
                        <Plus className="w-3.5 h-3.5" />
                        +1 Game
                      </>
                    )}
                  </button>
                </div>
              )}
            </div>

            {/* Mode-smart Station Rows */}
            <div className="space-y-1.5">
              {activeSessions.length === 0 ? (
                <p className="text-xs text-[#5D6F66] text-center py-4">No active sessions right now.</p>
              ) : (
                activeSessions.map((s) => {
                  const elapsed = computeLiveActiveSeconds(
                    s.accumulatedActiveSeconds,
                    s.status,
                    s.runningSinceEpochMs,
                    nowMs
                  );
                  const brk = getLiveBreakdown(s, nowMs);
                  const isGame = s.activeBillingMode === 'GAME';
                  const isAlarm = s.status === 'ALARM_DUE';
                  return (
                    <div
                      key={s.id}
                      className={`rounded-xl border p-2.5 space-y-2 ${
                        isAlarm ? 'border-[#D9433B] bg-[#FDECEB]/60' : 'border-[#DCE8DF] bg-white'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-2 text-xs">
                        <div className="min-w-0">
                          <p className="font-bold text-[#22302A] truncate">
                            {s.stationNameSnapshot} · {s.activityNameSnapshot}
                          </p>
                          <p className="font-mono text-[11px] text-[#5D6F66] tabular-nums">
                            {formatDuration(elapsed)} · {formatCompactEtb(brk.finalTotalEtb)} {currency}
                          </p>
                        </div>
                        <button
                          type="button"
                          onClick={() => {
                            onUpdateBubble({ isExpanded: false });
                            onOpenCheckout(s.id);
                          }}
                          className="h-8 px-2.5 rounded-lg bg-[#22302A] text-white text-[11px] font-semibold cursor-pointer shrink-0"
                        >
                          Finish
                        </button>
                      </div>

                      {isGame ? (
                        <div className="flex items-center gap-1.5">
                          <button
                            type="button"
                            onClick={() => onAdjustMatches(s.id, -1)}
                            className="h-8 w-8 rounded-lg border border-[#DCE8DF] flex items-center justify-center cursor-pointer"
                          >
                            <Minus className="w-3.5 h-3.5" />
                          </button>
                          <span className="flex-1 text-center font-mono text-xs font-bold tabular-nums">
                            {s.matchCount}g
                          </span>
                          <button
                            type="button"
                            onClick={() => onAdjustMatches(s.id, 1)}
                            className="h-8 w-8 rounded-lg bg-[#2E9E5B] text-white flex items-center justify-center cursor-pointer"
                          >
                            <Plus className="w-3.5 h-3.5" />
                          </button>
                        </div>
                      ) : (
                        <div className="flex items-center gap-1.5">
                          <button
                            type="button"
                            onClick={() => onToggleStartPause(s.id)}
                            className="flex-1 h-8 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] text-[11px] font-semibold flex items-center justify-center gap-1 cursor-pointer"
                          >
                            {s.status === 'RUNNING' ? (
                              <>
                                <Pause className="w-3 h-3" /> Pause
                              </>
                            ) : (
                              <>
                                <Play className="w-3 h-3" /> Resume
                              </>
                            )}
                          </button>
                          <button
                            type="button"
                            onClick={() => onAdjustMinutes(s.id, intervalMinutes)}
                            className="h-8 px-3 rounded-lg bg-[#2F7FD8] text-white text-[11px] font-mono font-semibold cursor-pointer"
                          >
                            +{intervalMinutes}m
                          </button>
                        </div>
                      )}
                    </div>
                  );
                })
              )}
            </div>
          </div>
        </div>
      ) : (
        <button
          type="button"
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={handlePointerUp}
          onPointerCancel={handlePointerUp}
          aria-label="Open PlusZone Quick Panel"
          style={{ right: `${posStyle.x}px`, bottom: `${posStyle.y}px`, touchAction: 'none' }}
          className={`fixed z-50 w-14 h-14 rounded-full text-white flex items-center justify-center cursor-grab active:cursor-grabbing select-none ${
            hasAlarm ? 'bg-[#D9433B]' : 'bg-[#2E9E5B]'
          }`}
        >
          <Plus className="w-6 h-6" />
          {activeSessions.length > 0 && (
            <span className="absolute -top-1 -right-1 min-w-[20px] h-5 px-1 rounded-full bg-[#22302A] text-white font-mono text-[10px] font-bold flex items-center justify-center tabular-nums">
              {activeSessions.length}
            </span>
          )}
        </button>
      )}
    </div>
  );
}
