import { AlarmClock, BellOff } from 'lucide-react';
import { SessionEntity } from '../types';
import { formatCompactEtb, formatDuration } from '../lib/billing';

interface FullScreenAlarmModalProps {
  session: SessionEntity;
  currency: string;
  onStopAlarm: () => void;
  onExtend: () => void;
  onCheckout: () => void;
}

export function FullScreenAlarmModal({
  session,
  currency,
  onStopAlarm,
  onExtend,
  onCheckout,
}: FullScreenAlarmModalProps) {
  const supportsTimed = session.allowedBillingMode !== 'GAME' && session.snapshotTimedPriceEtb > 0;
  return (
    <div className="fixed inset-0 z-[70] bg-[#D9433B] text-white flex flex-col items-center justify-center p-6 text-center no-print">
      <AlarmClock className="w-16 h-16 mb-4" />
      <p className="text-xs font-bold uppercase tracking-[0.2em] text-white/80">Time&apos;s Up</p>
      <h1 className="text-3xl sm:text-4xl font-extrabold mt-2">{session.stationNameSnapshot}</h1>
      <p className="text-base text-white/90 mt-1">
        {session.activityNameSnapshot} · {session.sessionCode}
      </p>
      <p className="font-mono text-2xl font-bold mt-4 tabular-nums">
        {formatDuration(session.accumulatedActiveSeconds)}
      </p>

      <div className="mt-8 w-full max-w-sm space-y-3">
        <button
          type="button"
          onClick={onStopAlarm}
          className="w-full min-h-[52px] rounded-2xl bg-white text-[#D9433B] font-bold text-sm flex items-center justify-center gap-2 cursor-pointer"
        >
          <BellOff className="w-4 h-4" />
          Stop Alarm (Keep Session)
        </button>
        <button
          type="button"
          onClick={onExtend}
          className="w-full min-h-[52px] rounded-2xl bg-[#2E9E5B] text-white font-bold text-sm cursor-pointer"
        >
          {supportsTimed
            ? `Extend +${formatCompactEtb(session.snapshotTimedPriceEtb)} ${currency} (+${session.snapshotIntervalMinutes}m)`
            : 'Extend +5m Alert'}
        </button>
        <button
          type="button"
          onClick={onCheckout}
          className="w-full min-h-[48px] rounded-2xl bg-[#22302A] text-white font-semibold text-sm cursor-pointer"
        >
          Go to Checkout
        </button>
      </div>
    </div>
  );
}
