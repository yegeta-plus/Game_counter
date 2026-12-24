import { useRef, useState } from 'react';
import { BellRing, Download, Plus, RotateCcw, Trash2, Upload } from 'lucide-react';
import {
  ACTIVITY_TYPE_LABELS,
  ActivityEntity,
  ActivityType,
  AppDatabaseState,
  BILLING_MODE_LABELS,
  BackupPreview,
  BillingMode,
  ROUNDING_LABELS,
  RoundingPolicy,
  SettingsEntity,
} from '../types';
import { playTestAlarm2s } from '../lib/alarmAudio';
import { buildBackupJson, previewBackupJson, triggerFileDownload } from '../lib/storage';
import { FIREBASE_PROJECT_ID, FIRESTORE_DATABASE_ID } from '../lib/firebase';
import { User } from 'firebase/auth';

interface SettingsViewProps {
  db: AppDatabaseState;
  onUpdateSettings: (next: Partial<SettingsEntity>) => void;
  onAddStation: (name: string) => void;
  onToggleStationEnabled: (stationId: string) => void;
  onUpsertActivity: (activity: ActivityEntity) => void;
  onDeleteActivity: (activityId: string) => void;
  onAddWallet: (name: string, isDigital: boolean, isErpConnected: boolean) => void;
  onRestoreBackup: (preview: BackupPreview, replaceAll: boolean) => void;
  onResetAllData: () => void;
  onNotify: (message: string, tone: 'info' | 'error' | 'success') => void;
  onPreviewBubble?: () => void;
  staffUser?: User | null;
  onSignInStaff?: () => void;
  onSignOutStaff?: () => void;
  onSyncSessionsNow?: () => void;
  onCheckConnection?: () => void;
}

export function SettingsView({
  db,
  onUpdateSettings,
  onAddStation,
  onToggleStationEnabled,
  onUpsertActivity,
  onDeleteActivity,
  onAddWallet,
  onRestoreBackup,
  onResetAllData,
  onNotify,
  onPreviewBubble,
  staffUser,
  onSignInStaff,
  onSignOutStaff,
  onSyncSessionsNow,
  onCheckConnection,
}: SettingsViewProps) {
  const { settings, stations, activities, wallets } = db;
  const fileRef = useRef<HTMLInputElement>(null);

  const [newStationName, setNewStationName] = useState('');
  const [newWalletName, setNewWalletName] = useState('');
  const [newWalletDigital, setNewWalletDigital] = useState(true);
  const [newWalletErp, setNewWalletErp] = useState(false);

  // Add Game inline form
  const [gameStationId, setGameStationId] = useState(stations[0]?.id ?? '');
  const [gameName, setGameName] = useState('');
  const [gameType, setGameType] = useState<ActivityType>('OTHER');
  const [gameMode, setGameMode] = useState<BillingMode>('GAME');
  const [gamePrice, setGamePrice] = useState('20');
  const [gameTimedPrice, setGameTimedPrice] = useState('0');

  // Backup restore preview & reset confirm
  const [backupPreview, setBackupPreview] = useState<BackupPreview | null>(null);
  const [confirmReset, setConfirmReset] = useState(false);

  const handleExport = async () => {
    const json = await buildBackupJson(db);
    const stamp = new Date().toISOString().slice(0, 10);
    triggerFileDownload(`pluszone-backup-${stamp}.json`, json, 'application/json');
    onNotify('SHA-256 verified JSON backup downloaded.', 'success');
  };

  const handleImportFile = async (file: File) => {
    try {
      const text = await file.text();
      const codes = new Set(db.sessions.map((s) => s.sessionCode));
      const preview = await previewBackupJson(text, codes);
      setBackupPreview(preview);
    } catch {
      onNotify('Invalid JSON backup file.', 'error');
    }
  };

  const handleAddGame = () => {
    const clean = gameName.trim();
    if (!clean || !gameStationId) return;
    const id = `act_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
    onUpsertActivity({
      id,
      stationId: gameStationId,
      name: clean,
      type: gameType,
      billingMode: gameMode,
      pricePerGameEtb: gameMode === 'TIME' ? 0 : Math.max(0, Number(gamePrice) || 0),
      timedPricePerIntervalEtb: gameMode === 'GAME' ? 0 : Math.max(0, Number(gameTimedPrice) || 0),
      sortOrder: activities.filter((a) => a.stationId === gameStationId).length + 1,
      isEnabled: true,
    });
    setGameName('');
  };

  return (
    <div className="space-y-6 max-w-4xl">
      <div>
        <h1 className="text-xl font-bold text-[#22302A] tracking-tight">Settings</h1>
        <p className="text-xs text-[#5D6F66] mt-0.5">
          All data is stored offline in this browser. Export regular JSON backups to protect your records.
        </p>
      </div>

      {/* General & Billing */}
      <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-sm font-bold text-[#22302A]">General & Billing Rules</h2>
          <button
            type="button"
            onClick={() => {
              playTestAlarm2s();
              onNotify('Playing 2-second test alarm.', 'info');
            }}
            className="h-9 px-3 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1.5 cursor-pointer"
          >
            <BellRing className="w-3.5 h-3.5 text-[#D9433B]" />
            Test Alarm Sound (2s)
          </button>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
          <label className="block sm:col-span-2">
            <span className="text-xs font-semibold text-[#5D6F66]">Business name</span>
            <input
              type="text"
              value={settings.businessName}
              onChange={(e) => onUpdateSettings({ businessName: e.target.value })}
              className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm"
            />
          </label>
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Currency</span>
            <input
              type="text"
              value={settings.currency}
              onChange={(e) => onUpdateSettings({ currency: e.target.value.toUpperCase() || 'ETB' })}
              className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono"
            />
          </label>
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Interval (1–180 min)</span>
            <input
              type="number"
              min="1"
              max="180"
              value={settings.timedIntervalMinutes}
              onChange={(e) => {
                const v = Math.max(1, Math.min(180, Math.round(Number(e.target.value) || 10)));
                onUpdateSettings({ timedIntervalMinutes: v });
              }}
              className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono"
            />
          </label>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Rounding policy</span>
            <select
              value={settings.roundingPolicy}
              onChange={(e) => onUpdateSettings({ roundingPolicy: e.target.value as RoundingPolicy })}
              className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] bg-white text-sm"
            >
              {(Object.keys(ROUNDING_LABELS) as RoundingPolicy[]).map((k) => (
                <option key={k} value={k}>
                  {ROUNDING_LABELS[k]}
                </option>
              ))}
            </select>
          </label>
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Quick extras CSV</span>
            <input
              type="text"
              value={settings.quickExtraAmountsCsv}
              onChange={(e) => onUpdateSettings({ quickExtraAmountsCsv: e.target.value })}
              placeholder="5,10,15,20,30"
              className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono"
            />
          </label>
          <label className="block">
            <span className="text-xs font-semibold text-[#5D6F66]">Quick deposits CSV</span>
            <input
              type="text"
              value={settings.quickDepositAmountsCsv}
              onChange={(e) => onUpdateSettings({ quickDepositAmountsCsv: e.target.value })}
              placeholder="20,30,50,100"
              className="mt-1 w-full h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm font-mono"
            />
          </label>
        </div>

        <div className="flex flex-wrap items-center gap-x-6 gap-y-3 pt-1">
          <label className="inline-flex items-center gap-2 text-sm text-[#22302A] cursor-pointer">
            <input
              type="checkbox"
              checked={settings.autoStartTimerOnFirstAdd}
              onChange={(e) => onUpdateSettings({ autoStartTimerOnFirstAdd: e.target.checked })}
              className="w-4 h-4 accent-[#2E9E5B]"
            />
            Auto-start timer on first add
          </label>
          <label className="inline-flex items-center gap-2 text-sm text-[#22302A] cursor-pointer">
            <input
              type="checkbox"
              checked={settings.floatingBubbleEnabled}
              onChange={(e) => onUpdateSettings({ floatingBubbleEnabled: e.target.checked })}
              className="w-4 h-4 accent-[#2E9E5B]"
            />
            Floating Bubble Overlay (Outside App — Native Android)
          </label>
          {onPreviewBubble && (
            <button
              type="button"
              onClick={onPreviewBubble}
              className="h-9 px-3 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] hover:border-[#2E9E5B] text-xs font-semibold text-[#22302A] cursor-pointer"
            >
              Preview Floating Bubble
            </button>
          )}
        </div>
        <p className="text-[11px] text-[#5D6F66]">
          On Android, the floating bubble stays hidden inside PlusZone and only appears over other apps. Tap it for Quick Add, or drag it to the bottom X to close.
        </p>
      </section>

      {/* Stations & Games CRUD */}
      <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
        <h2 className="text-sm font-bold text-[#22302A]">Stations & Games Catalog</h2>

        <div className="flex gap-2">
          <input
            type="text"
            value={newStationName}
            onChange={(e) => setNewStationName(e.target.value)}
            placeholder="New station name (e.g. PS5 3)"
            className="flex-1 h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm"
          />
          <button
            type="button"
            disabled={!newStationName.trim()}
            onClick={() => {
              onAddStation(newStationName);
              setNewStationName('');
            }}
            className="h-10 px-4 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold inline-flex items-center gap-1.5 disabled:opacity-40 cursor-pointer"
          >
            <Plus className="w-4 h-4" />
            Add Station
          </button>
        </div>

        <div className="divide-y divide-[#DCE8DF] border border-[#DCE8DF] rounded-xl overflow-hidden">
          {stations.map((st) => {
            const stGames = activities.filter((a) => a.stationId === st.id);
            return (
              <div key={st.id} className="p-3.5 space-y-2">
                <div className="flex items-center justify-between">
                  <p className={`text-sm font-bold ${st.isEnabled ? 'text-[#22302A]' : 'text-[#5D6F66] line-through'}`}>
                    {st.name}
                  </p>
                  <button
                    type="button"
                    onClick={() => onToggleStationEnabled(st.id)}
                    className={`h-8 px-3 rounded-lg border text-xs font-semibold cursor-pointer ${
                      st.isEnabled
                        ? 'border-[#DCE8DF] text-[#2E9E5B] bg-[#E6F6EC]'
                        : 'border-[#DCE8DF] text-[#5D6F66] bg-[#F6FBF7]'
                    }`}
                  >
                    {st.isEnabled ? 'Enabled' : 'Disabled'}
                  </button>
                </div>
                <ul className="space-y-1.5">
                  {stGames.map((g) => (
                    <li
                      key={g.id}
                      className="flex flex-wrap items-center justify-between gap-2 text-xs bg-[#F6FBF7] rounded-lg px-3 py-2"
                    >
                      <div>
                        <span className="font-semibold text-[#22302A]">{g.name}</span>
                        <span className="text-[#5D6F66] ml-2">
                          {BILLING_MODE_LABELS[g.billingMode]} ·{' '}
                          {g.billingMode !== 'TIME' ? `${g.pricePerGameEtb}/g` : ''}
                          {g.billingMode === 'BOTH' ? ' · ' : ''}
                          {g.billingMode !== 'GAME' ? `${g.timedPricePerIntervalEtb}/${settings.timedIntervalMinutes}m` : ''}
                        </span>
                      </div>
                      <button
                        type="button"
                        aria-label={`Delete ${g.name}`}
                        onClick={() => onDeleteActivity(g.id)}
                        className="p-1 text-[#5D6F66] hover:text-[#D9433B] cursor-pointer"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </li>
                  ))}
                </ul>
              </div>
            );
          })}
        </div>

        {/* Add Game form */}
        <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-3.5 space-y-3">
          <p className="text-xs font-bold text-[#22302A]">Add game to station</p>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
            <select
              value={gameStationId}
              onChange={(e) => setGameStationId(e.target.value)}
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs"
            >
              {stations.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </select>
            <input
              type="text"
              value={gameName}
              onChange={(e) => setGameName(e.target.value)}
              placeholder="Game name"
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs"
            />
            <select
              value={gameType}
              onChange={(e) => setGameType(e.target.value as ActivityType)}
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs"
            >
              {(Object.keys(ACTIVITY_TYPE_LABELS) as ActivityType[]).map((t) => (
                <option key={t} value={t}>
                  {ACTIVITY_TYPE_LABELS[t]}
                </option>
              ))}
            </select>
          </div>
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
            <select
              value={gameMode}
              onChange={(e) => setGameMode(e.target.value as BillingMode)}
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs"
            >
              <option value="GAME">Per game</option>
              <option value="TIME">Timer only</option>
              <option value="BOTH">Both</option>
            </select>
            <input
              type="number"
              min="0"
              disabled={gameMode === 'TIME'}
              value={gamePrice}
              onChange={(e) => setGamePrice(e.target.value)}
              placeholder="Price / game"
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs font-mono disabled:opacity-40"
            />
            <input
              type="number"
              min="0"
              disabled={gameMode === 'GAME'}
              value={gameTimedPrice}
              onChange={(e) => setGameTimedPrice(e.target.value)}
              placeholder={`Price / ${settings.timedIntervalMinutes}m`}
              className="h-9 px-2.5 rounded-lg border border-[#DCE8DF] bg-white text-xs font-mono disabled:opacity-40"
            />
            <button
              type="button"
              disabled={!gameName.trim()}
              onClick={handleAddGame}
              className="h-9 px-3 rounded-lg bg-[#22302A] text-white text-xs font-semibold disabled:opacity-40 cursor-pointer"
            >
              Add Game
            </button>
          </div>
        </div>
      </section>

      {/* Wallets */}
      <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-3">
        <h2 className="text-sm font-bold text-[#22302A]">Wallets</h2>
        <div className="flex flex-wrap gap-2">
          {wallets.map((w) => (
            <div key={w.id} className="px-3 py-2 rounded-lg border border-[#DCE8DF] bg-[#F6FBF7] text-xs font-semibold text-[#22302A]">
              {w.name}
              <span className="ml-1.5 font-normal text-[#5D6F66]">
                {w.isDigital ? 'Digital' : 'Cash'}
                {w.isErpConnected ? ' · ERP' : ''}
              </span>
            </div>
          ))}
        </div>
        <div className="flex flex-wrap items-center gap-2 pt-1">
          <input
            type="text"
            value={newWalletName}
            onChange={(e) => setNewWalletName(e.target.value)}
            placeholder="New wallet name"
            className="h-10 px-3 rounded-lg border border-[#DCE8DF] text-sm"
          />
          <label className="inline-flex items-center gap-1.5 text-xs text-[#22302A] cursor-pointer">
            <input
              type="checkbox"
              checked={newWalletDigital}
              onChange={(e) => setNewWalletDigital(e.target.checked)}
              className="accent-[#2E9E5B]"
            />
            Digital
          </label>
          <label className="inline-flex items-center gap-1.5 text-xs text-[#22302A] cursor-pointer">
            <input
              type="checkbox"
              checked={newWalletErp}
              onChange={(e) => setNewWalletErp(e.target.checked)}
              className="accent-[#2E9E5B]"
            />
            ERP flag
          </label>
          <button
            type="button"
            disabled={!newWalletName.trim()}
            onClick={() => {
              onAddWallet(newWalletName, newWalletDigital, newWalletErp);
              setNewWalletName('');
            }}
            className="h-10 px-4 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold disabled:opacity-40 cursor-pointer"
          >
            Add Wallet
          </button>
        </div>
      </section>

      {/* Backup & Restore */}
      <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
        <h2 className="text-sm font-bold text-[#22302A]">Backup & Restore (SHA-256 Verified JSON)</h2>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            onClick={handleExport}
            className="min-h-[42px] px-4 rounded-xl bg-[#2E9E5B] text-white text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer"
          >
            <Download className="w-4 h-4" />
            Export JSON Backup
          </button>
          <button
            type="button"
            onClick={() => fileRef.current?.click()}
            className="min-h-[42px] px-4 rounded-xl border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-xs font-semibold text-[#22302A] inline-flex items-center gap-1.5 cursor-pointer"
          >
            <Upload className="w-4 h-4" />
            Import Backup File
          </button>
          <input
            ref={fileRef}
            type="file"
            accept=".json,application/json"
            className="hidden"
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) handleImportFile(f);
              e.target.value = '';
            }}
          />
        </div>

        {backupPreview && (
          <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-4 space-y-3 text-xs">
            <p className="font-bold text-[#22302A]">Backup Preview</p>
            <p className="font-mono text-[#5D6F66]">
              Exported: {backupPreview.envelope.exportDateIso} · Schema v{backupPreview.envelope.schemaVersion} ·{' '}
              {backupPreview.envelope.payload.sessions.length} sessions ·{' '}
              {backupPreview.duplicateSessionCodesCount} duplicates
            </p>
            <p className={backupPreview.isChecksumValid ? 'text-[#2E9E5B] font-semibold' : 'text-[#D9433B] font-semibold'}>
              {backupPreview.isChecksumValid ? 'SHA-256 checksum verified' : 'Warning: Checksum mismatch'}
            </p>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                onClick={() => {
                  onRestoreBackup(backupPreview, false);
                  setBackupPreview(null);
                }}
                className="h-9 px-3.5 rounded-lg bg-[#2E9E5B] text-white font-semibold cursor-pointer"
              >
                Safe Merge
              </button>
              <button
                type="button"
                onClick={() => {
                  onRestoreBackup(backupPreview, true);
                  setBackupPreview(null);
                }}
                className="h-9 px-3.5 rounded-lg bg-[#D9433B] text-white font-semibold cursor-pointer"
              >
                Replace All
              </button>
              <button
                type="button"
                onClick={() => setBackupPreview(null)}
                className="h-9 px-3.5 rounded-lg border border-[#DCE8DF] bg-white text-[#5D6F66] font-semibold cursor-pointer"
              >
                Cancel
              </button>
            </div>
          </div>
        )}
      </section>

      {/* Firebase Firestore ERP Sync */}
      <section className="bg-white border border-[#DCE8DF] rounded-2xl p-5 space-y-4">
        <div>
          <h2 className="text-sm font-bold text-[#22302A]">Firestore Database & ERP Sync</h2>
          <p className="text-xs text-[#5D6F66] mt-0.5">
            Synced to <span className="font-mono">{FIREBASE_PROJECT_ID}</span> using forced long polling and offline local storage. Station sessions write to <span className="font-mono">station_sessions</span> so <span className="font-mono">erp_state/main</span> is never overwritten.
          </p>
        </div>

        <div className="bg-[#F6FBF7] border border-[#DCE8DF] rounded-xl p-3 text-[11px] font-mono text-[#5D6F66] break-all">
          Database ID: {FIRESTORE_DATABASE_ID}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {staffUser ? (
            <>
              <span className="text-xs font-semibold text-[#22302A] mr-2">
                Signed in: {staffUser.displayName || staffUser.email}
              </span>
              {onSignOutStaff && (
                <button
                  type="button"
                  onClick={onSignOutStaff}
                  className="h-9 px-3.5 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-xs font-semibold text-[#22302A] cursor-pointer"
                >
                  Sign Out
                </button>
              )}
            </>
          ) : (
            onSignInStaff && (
              <button
                type="button"
                onClick={onSignInStaff}
                className="h-9 px-3.5 rounded-lg bg-[#22302A] text-white text-xs font-semibold cursor-pointer"
              >
                Sign In with Google
              </button>
            )
          )}
          {onSyncSessionsNow && (
            <button
              type="button"
              onClick={onSyncSessionsNow}
              className="h-9 px-3.5 rounded-lg bg-[#2E9E5B] text-white text-xs font-semibold cursor-pointer"
            >
              Sync Sessions Now
            </button>
          )}
          {onCheckConnection && (
            <button
              type="button"
              onClick={onCheckConnection}
              className="h-9 px-3.5 rounded-lg border border-[#DCE8DF] bg-white hover:bg-[#F6FBF7] text-xs font-semibold text-[#22302A] cursor-pointer"
            >
              Test Connection
            </button>
          )}
        </div>
      </section>

      {/* Reset defaults */}
      <section className="bg-white border border-[#D9433B]/30 rounded-2xl p-5 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h2 className="text-sm font-bold text-[#D9433B]">Reset to Default Catalog</h2>
          <p className="text-xs text-[#5D6F66]">
            Clears local sessions and restores the 7 default stations (PS5 1/2, PS4 1–4, VR).
          </p>
        </div>
        {confirmReset ? (
          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={() => setConfirmReset(false)}
              className="h-10 px-3 rounded-lg border border-[#DCE8DF] text-xs font-semibold text-[#5D6F66] cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={() => {
                onResetAllData();
                setConfirmReset(false);
              }}
              className="h-10 px-4 rounded-lg bg-[#D9433B] text-white text-xs font-semibold cursor-pointer"
            >
              Confirm Reset
            </button>
          </div>
        ) : (
          <button
            type="button"
            onClick={() => setConfirmReset(true)}
            className="h-10 px-4 rounded-lg border border-[#D9433B]/40 text-[#D9433B] hover:bg-[#FDECEB] text-xs font-semibold inline-flex items-center gap-1.5 shrink-0 cursor-pointer"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Reset Defaults
          </button>
        )}
      </section>
    </div>
  );
}
