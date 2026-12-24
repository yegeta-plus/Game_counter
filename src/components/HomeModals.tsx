import { useMemo, useState } from 'react';
import { X } from 'lucide-react';
import {
  EXTRA_CATEGORY_LABELS,
  ExtraCategory,
  SessionEntity,
  StationEntity,
} from '../types';
import {
  calculatePrepaidMinutesPreview,
  calculateRefund,
  formatCompactEtb,
  formatDuration,
  formatEtb,
  formatMinutesLabel,
  roundCurrency,
} from '../lib/billing';
import { computeLiveActiveSeconds, getLiveBreakdown } from '../lib/stateMachine';

function ModalFrame({
  title,
  subtitle,
  onClose,
  children,
}: {
  title: string;
  subtitle?: string;
  onClose: () => void;
  children: React.ReactNode;
}) {
  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-[#22302A]/40 p-0 sm:p-4"
      onClick={onClose}
    >
      <div
        className="w-full sm:max-w-lg bg-white border border-[#DCE8DF] rounded-t-2xl sm:rounded-2xl max-h-[90vh] overflow-y-auto"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-3 px-5 py-4 border-b border-[#DCE8DF]">
          <div>
            <h2 className="text-base font-bold text-[#22302A]">{title}</h2>
            {subtitle && <p className="text-xs text-[#5D6F66] mt-0.5">{subtitle}</p>}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close modal"
            className="w-9 h-9 rounded-lg flex items-center justify-center text-[#5D6F66] hover:bg-[#F6FBF7] hover:text-[#22302A] transition-colors cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
        <div className="p-5">{children}</div>
      </div>
    </div>
  );
}

export function DepositAlertModal({
  session,
  nowMs,
  currency,
  quickDeposits,
  onApply,
  onClose,
}: {
  session: SessionEntity;
  nowMs: number;
  currency: string;
  quickDeposits: number[];
  onApply: (addedDepositEtb: number, customAlertAtMinutes: number | null) => void;
  onClose: () => void;
}) {
  const [depositInput, setDepositInput] = useState('');
  const [alertInput, setAlertInput] = useState(
    session.prepaidLimitSeconds > 0 ? String(Math.ceil(session.prepaidLimitSeconds / 60)) : ''
  );

  const supportsTimed = session.allowedBillingMode !== 'GAME' && session.snapshotTimedPriceEtb > 0;
  const parsedDeposit = Math.max(0, Number(depositInput) || 0);
  const currentLimitMin = session.prepaidLimitSeconds > 0 ? Math.ceil(session.prepaidLimitSeconds / 60) : 0;
  const liveElapsed = computeLiveActiveSeconds(
    session.accumulatedActiveSeconds,
    session.status,
    session.runningSinceEpochMs,
    nowMs
  );
  const breakdown = getLiveBreakdown(session, nowMs);
  const projectedDeposit = roundCurrency(session.prepaidDepositEtb + parsedDeposit);
  const refundPreview = calculateRefund(projectedDeposit, breakdown.finalTotalEtb);
  const addedMinutesPreview = supportsTimed
    ? calculatePrepaidMinutesPreview(parsedDeposit, session.snapshotTimedPriceEtb, session.snapshotIntervalMinutes)
    : 0;

  const exactPresetMinutes = [10, 20, 30, 60];

  return (
    <ModalFrame
      title={`Deposit & Alert · ${session.stationNameSnapshot}`}
      subtitle={session.activityNameSnapshot}
      onClose={onClose}
    >
      <div className="space-y-4">
        <div className="grid grid-cols-2 gap-3 text-sm bg-[#F6FBF7] rounded-xl p-3 border border-[#DCE8DF]">
          <div>
            <p className="text-xs text-[#5D6F66]">Current deposit</p>
            <p className="font-mono font-semibold text-[#22302A] tabular-nums">
              {formatEtb(session.prepaidDepositEtb, currency)}
            </p>
          </div>
          <div>
            <p className="text-xs text-[#5D6F66]">Current alert</p>
            <p className="font-mono font-semibold text-[#22302A] tabular-nums">
              {currentLimitMin > 0 ? `${currentLimitMin} min` : 'Off'}
            </p>
          </div>
          <div>
            <p className="text-xs text-[#5D6F66]">Rate</p>
            <p className="font-mono text-xs text-[#22302A] tabular-nums mt-0.5">
              {supportsTimed
                ? `${formatCompactEtb(session.snapshotTimedPriceEtb)} ${currency} / ${session.snapshotIntervalMinutes}m`
                : `${formatCompactEtb(session.snapshotPricePerGameEtb)} ${currency} / game`}
            </p>
          </div>
          <div>
            <p className="text-xs text-[#5D6F66]">Elapsed</p>
            <p className="font-mono text-xs text-[#22302A] tabular-nums mt-0.5">
              {formatDuration(liveElapsed)}
            </p>
          </div>
        </div>

        {session.allowedBillingMode === 'BOTH' && session.activeBillingMode === 'GAME' && (
          <p className="text-xs text-[#D9822B] bg-[#FEF4E8] border border-[#D9822B]/30 rounded-lg px-3 py-2">
            Tip: Switch this Car Simulator session to Timer mode to auto-track prepaid minutes accurately.
          </p>
        )}

        {supportsTimed && (
          <div>
            <p className="text-xs font-semibold text-[#5D6F66] mb-2">Exact time deposit</p>
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
              {exactPresetMinutes.map((mins) => {
                const exactEtb = roundCurrency(
                  (mins / Math.max(1, session.snapshotIntervalMinutes)) * session.snapshotTimedPriceEtb
                );
                return (
                  <button
                    key={mins}
                    type="button"
                    onClick={() => {
                      onApply(exactEtb, null);
                      onClose();
                    }}
                    className="min-h-[44px] px-2.5 py-2 rounded-lg border border-[#DCE8DF] bg-[#E6F6EC] text-[#22302A] hover:border-[#2E9E5B] text-xs font-semibold tabular-nums cursor-pointer transition-colors"
                  >
                    +{mins}m · {formatCompactEtb(exactEtb)}
                  </button>
                );
              })}
            </div>
          </div>
        )}

        <div>
          <p className="text-xs font-semibold text-[#5D6F66] mb-2">Quick deposit ({currency})</p>
          <div className="flex flex-wrap gap-2">
            {quickDeposits.map((amt) => (
              <button
                key={amt}
                type="button"
                onClick={() => setDepositInput(String(amt))}
                className={`min-h-[40px] px-3 rounded-lg border text-xs font-mono font-semibold tabular-nums cursor-pointer transition-colors ${
                  parsedDeposit === amt
                    ? 'bg-[#2E9E5B] border-[#2E9E5B] text-white'
                    : 'bg-white border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                }`}
              >
                +{formatCompactEtb(amt)}
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Add deposit ({currency})</span>
            <input
              type="number"
              min="0"
              step="1"
              value={depositInput}
              onChange={(e) => setDepositInput(e.target.value)}
              placeholder="e.g. 50"
              className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] bg-white text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
            />
          </label>
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Custom alert at (min, 0 = off)</span>
            <input
              type="number"
              min="0"
              step="1"
              value={alertInput}
              onChange={(e) => setAlertInput(e.target.value)}
              placeholder="Auto from deposit"
              className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] bg-white text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
            />
          </label>
        </div>

        <div className="text-xs text-[#5D6F66] space-y-1 bg-[#F6FBF7] rounded-lg px-3 py-2 border border-[#DCE8DF]">
          {supportsTimed && parsedDeposit > 0 && (
            <p>
              Adds approx.{' '}
              <span className="font-mono font-semibold text-[#22302A] tabular-nums">
                +{formatMinutesLabel(addedMinutesPreview)} min
              </span>{' '}
              at current rate.
            </p>
          )}
          <p>
            Refund preview vs current total:{' '}
            <span className="font-mono font-semibold text-[#2E9E5B] tabular-nums">
              {formatEtb(refundPreview, currency)}
            </span>
          </p>
        </div>

        <div className="flex items-center justify-end gap-2 pt-1">
          <button
            type="button"
            onClick={onClose}
            className="min-h-[44px] px-4 rounded-lg border border-[#DCE8DF] text-sm font-semibold text-[#5D6F66] hover:bg-[#F6FBF7] cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="button"
            disabled={parsedDeposit <= 0}
            onClick={() => {
              const trimmedAlert = alertInput.trim();
              const customAlert = trimmedAlert === '' ? null : Math.max(0, Number(trimmedAlert) || 0);
              onApply(parsedDeposit, customAlert);
              onClose();
            }}
            className="min-h-[44px] px-5 rounded-lg bg-[#2E9E5B] text-white text-sm font-semibold disabled:opacity-40 hover:bg-[#27894E] cursor-pointer"
          >
            Apply Deposit
          </button>
        </div>
      </div>
    </ModalFrame>
  );
}

export function AlertAtModal({
  session,
  nowMs,
  onSave,
  onClose,
}: {
  session: SessionEntity;
  nowMs: number;
  onSave: (alertAtMinutes: number) => void;
  onClose: () => void;
}) {
  const liveElapsed = computeLiveActiveSeconds(
    session.accumulatedActiveSeconds,
    session.status,
    session.runningSinceEpochMs,
    nowMs
  );
  const elapsedMin = Math.ceil(liveElapsed / 60);
  const currentLimitMin = session.prepaidLimitSeconds > 0 ? Math.ceil(session.prepaidLimitSeconds / 60) : 0;
  const [customMin, setCustomMin] = useState(currentLimitMin > 0 ? String(currentLimitMin) : String(elapsedMin + 10));

  const baseForExtend = Math.max(currentLimitMin, elapsedMin);
  const parsedMin = Math.max(0, Math.round(Number(customMin) || 0));
  const ringInMins = parsedMin > 0 ? Math.max(0, parsedMin - Math.floor(liveElapsed / 60)) : 0;

  return (
    <ModalFrame
      title={`Alert at · ${session.stationNameSnapshot}`}
      subtitle={`Elapsed ${formatDuration(liveElapsed)} · Current alert ${currentLimitMin > 0 ? `${currentLimitMin} min` : 'Off'}`}
      onClose={onClose}
    >
      <div className="space-y-4">
        <div>
          <p className="text-xs font-semibold text-[#5D6F66] mb-2">Extend from {baseForExtend} min</p>
          <div className="grid grid-cols-3 gap-2">
            {[10, 20, 30].map((add) => {
              const target = baseForExtend + add;
              return (
                <button
                  key={add}
                  type="button"
                  onClick={() => {
                    onSave(target);
                    onClose();
                  }}
                  className="min-h-[44px] rounded-lg border border-[#DCE8DF] bg-[#E8F1FC] text-[#2F7FD8] hover:border-[#2F7FD8] text-xs font-semibold tabular-nums cursor-pointer"
                >
                  +{add}m → {target}m
                </button>
              );
            })}
          </div>
        </div>

        <label className="block">
          <span className="text-xs font-semibold text-[#5D6F66]">Custom total minutes (0 = turn off)</span>
          <input
            type="number"
            min="0"
            step="1"
            value={customMin}
            onChange={(e) => setCustomMin(e.target.value)}
            className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
          />
        </label>

        <p className="text-xs text-[#5D6F66] bg-[#F6FBF7] rounded-lg px-3 py-2 border border-[#DCE8DF]">
          {parsedMin === 0
            ? 'Alarm will be cleared and turned off.'
            : ringInMins === 0
              ? 'This alert time has already been reached — alarm will trigger immediately when running.'
              : `Alarm will ring in ~${ringInMins} min (at ${parsedMin} min total elapsed).`}
        </p>

        <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
          <button
            type="button"
            onClick={() => {
              onSave(0);
              onClose();
            }}
            className="min-h-[44px] px-4 rounded-lg border border-[#D9433B]/40 text-[#D9433B] text-sm font-semibold hover:bg-[#FDECEB] cursor-pointer"
          >
            Off / Clear Alert
          </button>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              className="min-h-[44px] px-4 rounded-lg border border-[#DCE8DF] text-sm font-semibold text-[#5D6F66] hover:bg-[#F6FBF7] cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={() => {
                onSave(parsedMin);
                onClose();
              }}
              className="min-h-[44px] px-5 rounded-lg bg-[#2E9E5B] text-white text-sm font-semibold hover:bg-[#27894E] cursor-pointer"
            >
              Save Alert
            </button>
          </div>
        </div>
      </div>
    </ModalFrame>
  );
}

export function CustomTimeAdjustModal({
  stationName,
  onApply,
  onClose,
}: {
  stationName: string;
  onApply: (deltaMinutes: number) => void;
  onClose: () => void;
}) {
  const [signedMinutes, setSignedMinutes] = useState('5');
  const parsed = Math.round(Number(signedMinutes) || 0);

  return (
    <ModalFrame title={`Adjust Time · ${stationName}`} subtitle="Add or subtract elapsed minutes" onClose={onClose}>
      <div className="space-y-4">
        <div className="grid grid-cols-3 sm:grid-cols-6 gap-2">
          {[-10, -5, 5, 10, 20, 30].map((val) => (
            <button
              key={val}
              type="button"
              onClick={() => {
                onApply(val);
                onClose();
              }}
              className={`min-h-[44px] rounded-lg border text-xs font-mono font-semibold tabular-nums cursor-pointer ${
                val < 0
                  ? 'border-[#D9433B]/30 text-[#D9433B] hover:bg-[#FDECEB]'
                  : 'border-[#DCE8DF] text-[#22302A] hover:bg-[#E6F6EC] hover:border-[#2E9E5B]'
              }`}
            >
              {val > 0 ? `+${val}m` : `${val}m`}
            </button>
          ))}
        </div>
        <label className="block">
          <span className="text-xs font-semibold text-[#5D6F66]">Custom signed minutes (e.g. -7 or 15)</span>
          <input
            type="number"
            step="1"
            value={signedMinutes}
            onChange={(e) => setSignedMinutes(e.target.value)}
            className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
          />
        </label>
        <div className="flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="min-h-[44px] px-4 rounded-lg border border-[#DCE8DF] text-sm font-semibold text-[#5D6F66] cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="button"
            disabled={parsed === 0}
            onClick={() => {
              onApply(parsed);
              onClose();
            }}
            className="min-h-[44px] px-5 rounded-lg bg-[#2E9E5B] text-white text-sm font-semibold disabled:opacity-40 cursor-pointer"
          >
            Apply {parsed > 0 ? `+${parsed}m` : `${parsed}m`}
          </button>
        </div>
      </div>
    </ModalFrame>
  );
}

export function AddExtraModal({
  stationName,
  currency,
  onAdd,
  onClose,
}: {
  stationName: string;
  currency: string;
  onAdd: (name: string, category: ExtraCategory, qty: number, unitPriceEtb: number) => void;
  onClose: () => void;
}) {
  const [category, setCategory] = useState<ExtraCategory>('DRINK');
  const [name, setName] = useState('');
  const [qty, setQty] = useState('1');
  const [unitPrice, setUnitPrice] = useState('');

  const parsedQty = Math.max(0, Math.round(Number(qty) || 0));
  const parsedPrice = Math.max(0, Number(unitPrice) || 0);
  const total = useMemo(() => roundCurrency(parsedQty * parsedPrice), [parsedQty, parsedPrice]);

  return (
    <ModalFrame title={`Add Extra · ${stationName}`} subtitle="Snacks, drinks, or extra fees" onClose={onClose}>
      <div className="space-y-4">
        <div>
          <p className="text-xs font-semibold text-[#5D6F66] mb-2">Category</p>
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
            {(Object.keys(EXTRA_CATEGORY_LABELS) as ExtraCategory[]).map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setCategory(cat)}
                className={`min-h-[40px] rounded-lg border text-xs font-semibold cursor-pointer transition-colors ${
                  category === cat
                    ? 'bg-[#2E9E5B] border-[#2E9E5B] text-white'
                    : 'bg-white border-[#DCE8DF] text-[#22302A] hover:border-[#2E9E5B]'
                }`}
              >
                {EXTRA_CATEGORY_LABELS[cat]}
              </button>
            ))}
          </div>
        </div>
        <label className="block">
          <span className="text-xs font-semibold text-[#5D6F66]">Item name</span>
          <input
            type="text"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="e.g. Water, Chips, Controller"
            className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
          />
        </label>
        <div className="grid grid-cols-2 gap-3">
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Quantity</span>
            <input
              type="number"
              min="1"
              step="1"
              value={qty}
              onChange={(e) => setQty(e.target.value)}
              className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
            />
          </label>
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Unit price ({currency})</span>
            <input
              type="number"
              min="0"
              step="1"
              value={unitPrice}
              onChange={(e) => setUnitPrice(e.target.value)}
              placeholder="0"
              className="mt-1 w-full h-11 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono text-[#22302A] focus:outline-none focus:border-[#2E9E5B]"
            />
          </label>
        </div>
        <div className="flex items-center justify-between bg-[#F6FBF7] rounded-lg px-3 py-2 border border-[#DCE8DF] text-sm">
          <span className="text-[#5D6F66]">Total</span>
          <span className="font-mono font-bold text-[#22302A] tabular-nums">{formatEtb(total, currency)}</span>
        </div>
        <div className="flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="min-h-[44px] px-4 rounded-lg border border-[#DCE8DF] text-sm font-semibold text-[#5D6F66] cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="button"
            disabled={!name.trim() || parsedQty <= 0}
            onClick={() => {
              onAdd(name.trim(), category, parsedQty, parsedPrice);
              onClose();
            }}
            className="min-h-[44px] px-5 rounded-lg bg-[#2E9E5B] text-white text-sm font-semibold disabled:opacity-40 cursor-pointer"
          >
            Add Item
          </button>
        </div>
      </div>
    </ModalFrame>
  );
}

export function MoveSessionModal({
  session,
  idleStations,
  onMove,
  onClose,
}: {
  session: SessionEntity;
  idleStations: StationEntity[];
  onMove: (targetStationId: string) => void;
  onClose: () => void;
}) {
  return (
    <ModalFrame
      title={`Move ${session.stationNameSnapshot}`}
      subtitle={`Moving ${session.activityNameSnapshot} (${session.sessionCode})`}
      onClose={onClose}
    >
      {idleStations.length === 0 ? (
        <p className="text-sm text-[#5D6F66] py-4 text-center">No idle stations available to move to.</p>
      ) : (
        <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
          {idleStations.map((st) => (
            <button
              key={st.id}
              type="button"
              onClick={() => {
                onMove(st.id);
                onClose();
              }}
              className="min-h-[48px] px-3 rounded-xl border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] hover:bg-[#E6F6EC] text-sm font-semibold text-[#22302A] cursor-pointer transition-colors"
            >
              {st.name}
            </button>
          ))}
        </div>
      )}
    </ModalFrame>
  );
}
