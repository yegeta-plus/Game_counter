import { useMemo, useState } from 'react';
import {
  BarChart3,
  Clock,
  Gamepad2,
  Settings,
  ShieldCheck,
  Users,
  X,
} from 'lucide-react';
import { MainTab } from './types';
import { useGameCounterStore } from './hooks/useGameCounterStore';
import { PlusZoneLogo } from './components/PlusZoneLogo';
import { HomeView } from './components/HomeView';
import { CheckoutModal } from './components/CheckoutModal';
import { CustomersView } from './components/CustomersView';
import { ReportsView } from './components/ReportsView';
import { HistoryView } from './components/HistoryView';
import { SettingsView } from './components/SettingsView';
import { FloatingBubble } from './components/FloatingBubble';
import { FullScreenAlarmModal } from './components/FullScreenAlarmModal';
import { SmsVerifyModal } from './components/SmsVerifyModal';
import { VerifyPaymentsView } from './components/VerifyPaymentsView';

function parseCsvAmounts(csv: string, fallback: number[]): number[] {
  const nums = csv
    .split(',')
    .map((s) => Number(s.trim()))
    .filter((n) => Number.isFinite(n) && n > 0);
  return nums.length > 0 ? nums : fallback;
}

const NAV_ITEMS: { id: MainTab; label: string; icon: typeof Gamepad2 }[] = [
  { id: 'home', label: 'Home', icon: Gamepad2 },
  { id: 'verify', label: 'Verify', icon: ShieldCheck },
  { id: 'reports', label: 'Reports', icon: BarChart3 },
  { id: 'history', label: 'History', icon: Clock },
  { id: 'customers', label: 'Clients', icon: Users },
  { id: 'settings', label: 'Settings', icon: Settings },
];

export default function App() {
  const store = useGameCounterStore();
  const [tab, setTab] = useState<MainTab>('home');
  const [checkoutSessionId, setCheckoutSessionId] = useState<string | null>(null);
  const [dismissedAlarmIds, setDismissedAlarmIds] = useState<Record<string, number>>({});
  const [previewBubbleOpen, setPreviewBubbleOpen] = useState(false);
  const [verifyTarget, setVerifyTarget] = useState<{
    sessionId: string;
    walletId: string | null;
    expectedAmountEtb: number;
  } | null>(null);

  const quickDeposits = useMemo(
    () => parseCsvAmounts(store.db.settings.quickDepositAmountsCsv, [20, 30, 50, 100]),
    [store.db.settings.quickDepositAmountsCsv]
  );
  const quickExtras = useMemo(
    () => parseCsvAmounts(store.db.settings.quickExtraAmountsCsv, [5, 10, 15, 20, 30]),
    [store.db.settings.quickExtraAmountsCsv]
  );

  const checkoutSession = checkoutSessionId
    ? store.db.sessions.find((s) => s.id === checkoutSessionId) ?? null
    : null;

  const fullScreenAlarmSession = useMemo(() => {
    return (
      store.alarmSessions.find(
        (s) => dismissedAlarmIds[s.id] !== s.alarmTriggeredForLimitSeconds
      ) ?? null
    );
  }, [store.alarmSessions, dismissedAlarmIds]);

  const handleOpenCheckout = (sessionId: string) => {
    setCheckoutSessionId(sessionId);
  };

  const handleDismissAlarmOverlay = (sessionId: string, limitSecs: number) => {
    setDismissedAlarmIds((prev) => ({ ...prev, [sessionId]: limitSecs }));
  };

  return (
    <div className="min-h-screen bg-[#F6FBF7] text-[#22302A] flex flex-col lg:flex-row">
      {/* Desktop Left Sidebar */}
      <aside className="hidden lg:flex lg:flex-col lg:w-60 lg:shrink-0 bg-white border-r border-[#DCE8DF] sticky top-0 h-screen no-print">
        <div className="px-5 py-5 flex items-center gap-3 border-b border-[#DCE8DF]">
          <PlusZoneLogo className="w-9 h-9 shrink-0" />
          <div className="min-w-0">
            <p className="text-sm font-extrabold text-[#22302A] leading-tight truncate">
              {store.db.settings.businessName || 'PlusZone'}
            </p>
            <p className="text-[11px] text-[#5D6F66] truncate">Game Counter · Offline POS</p>
          </div>
        </div>

        <nav className="flex-1 p-3 space-y-1">
          {NAV_ITEMS.map(({ id, label, icon: Icon }) => {
            const active = tab === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => setTab(id)}
                className={`w-full min-h-[42px] px-3.5 rounded-xl text-sm font-semibold flex items-center gap-3 transition-colors cursor-pointer ${
                  active
                    ? 'bg-[#E6F6EC] text-[#2E9E5B]'
                    : 'text-[#5D6F66] hover:bg-[#F6FBF7] hover:text-[#22302A]'
                }`}
              >
                <Icon className="w-4 h-4 shrink-0" />
                <span>{label}</span>
                {id === 'home' && store.activeSessions.length > 0 && (
                  <span className="ml-auto font-mono text-xs tabular-nums text-[#2E9E5B]">
                    {store.activeSessions.length}
                  </span>
                )}
              </button>
            );
          })}
        </nav>

        <div className="p-4 border-t border-[#DCE8DF] text-xs text-[#5D6F66]">
          <p className="font-mono tabular-nums">
            {store.enabledStations.length} stations · {store.enabledWallets.length} wallets
          </p>
        </div>
      </aside>

      {/* Mobile Top Header */}
      <header className="lg:hidden sticky top-0 z-20 bg-white border-b border-[#DCE8DF] px-4 py-3 flex items-center justify-between gap-2 no-print">
        <div className="flex items-center gap-2.5 min-w-0">
          <PlusZoneLogo className="w-8 h-8 shrink-0" />
          <div className="min-w-0">
            <p className="text-sm font-extrabold text-[#22302A] leading-tight truncate">
              {store.db.settings.businessName || 'PlusZone'}
            </p>
            <p className="text-[11px] text-[#5D6F66] font-mono tabular-nums">
              {store.activeSessions.length} active · {store.enabledStations.length} stations
            </p>
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="flex-1 min-w-0 p-4 sm:p-6 lg:p-8 pb-24 lg:pb-10">
        {tab === 'home' && (
          <HomeView
            stations={store.enabledStations}
            activities={store.db.activities}
            sessions={store.db.sessions}
            extras={store.db.extras}
            alarmSessions={store.alarmSessions}
            nowMs={store.nowMs}
            todayCollectedEtb={store.todayCollectedEtb}
            currency={store.db.settings.currency}
            intervalMinutes={store.db.settings.timedIntervalMinutes}
            quickDeposits={quickDeposits}
            quickExtras={quickExtras}
            onStartSession={store.startSession}
            onAdjustMatches={(id, delta) => store.adjustMatches(id, delta)}
            onToggleStartPause={store.toggleStartPause}
            onAdjustMinutes={store.adjustMinutes}
            onSwitchBillingMode={store.switchBillingMode}
            onChangeActivity={store.changeSessionActivity}
            onMoveStation={store.moveSessionToStation}
            onAddDeposit={store.addPrepaidDeposit}
            onSetAlertAt={store.setAlertAtMinutes}
            onStopAlarm={store.stopAlarmKeepSession}
            onAddExtra={store.addExtra}
            onRemoveExtra={store.removeExtra}
            onUpdatePlayerMode={store.updateVersusAndPlayerMode}
            onOpenCheckout={handleOpenCheckout}
          />
        )}

        {tab === 'verify' && (
          <VerifyPaymentsView
            sessions={store.db.sessions}
            currency={store.db.settings.currency}
            confirmedTransactions={store.confirmedTransactions}
            localSmsTransactions={store.localSmsTransactions}
            claimedPaymentMap={store.claimedPaymentMap}
            loadingConfirmed={store.loadingConfirmed}
            smsSettings={store.smsSettings}
            reviewQueue={store.reviewQueue}
            onUpdateSmsSettings={store.updateSmsSettings}
            onRefreshConfirmed={store.refreshConfirmedTransactions}
            onSaveLocalSms={store.saveLocalSmsTransaction}
            onVerifyWithSms={store.verifySessionWithSms}
            onEnqueueReview={store.enqueueReviewItem}
            onResolveReview={store.resolveReviewItem}
            onNotify={store.showToast}
          />
        )}

        {tab === 'reports' && (
          <ReportsView
            sessions={store.db.sessions}
            payments={store.db.payments}
            currency={store.db.settings.currency}
            confirmedTransactions={store.confirmedTransactions}
            localSmsTransactions={store.localSmsTransactions}
            usedSmsRefMap={store.usedSmsRefMap}
            loadingConfirmed={store.loadingConfirmed}
            onRefreshConfirmed={store.refreshConfirmedTransactions}
            onSaveLocalSms={store.saveLocalSmsTransaction}
            onVerifyWithSms={store.verifySessionWithSms}
          />
        )}

        {tab === 'history' && (
          <HistoryView
            finishedSessions={store.finishedSessions}
            auditLogs={store.db.auditLogs}
            wallets={store.db.wallets}
            currency={store.db.settings.currency}
            onApplyCorrection={store.applyPostFinishCorrection}
            onOpenVerifySms={(session) =>
              setVerifyTarget({
                sessionId: session.id,
                walletId: session.primaryWalletId,
                expectedAmountEtb:
                  session.paidAmountEtb > 0 ? session.paidAmountEtb : session.finalTotalEtb,
              })
            }
          />
        )}

        {tab === 'customers' && (
          <CustomersView
            summaries={store.customerSummaries}
            sessions={store.db.sessions}
            payments={store.db.payments}
            wallets={store.enabledWallets}
            currency={store.db.settings.currency}
            onUpdateCustomer={store.updateCustomer}
            onSettleReceivable={store.settleReceivable}
          />
        )}

        {tab === 'settings' && (
          <SettingsView
            db={store.db}
            onUpdateSettings={store.updateSettings}
            onAddStation={store.addStation}
            onToggleStationEnabled={store.toggleStationEnabled}
            onUpsertActivity={store.upsertActivity}
            onDeleteActivity={store.deleteActivity}
            onAddWallet={store.addWallet}
            onRestoreBackup={store.restoreFromBackup}
            onResetAllData={store.resetAllData}
            onNotify={store.showToast}
            onPreviewBubble={() => {
              store.updateBubble({ isExpanded: false });
              setPreviewBubbleOpen(true);
              store.showToast(
                'Outside-app bubble preview open. Tap it for Quick Add or drag to the bottom X to close.',
                'info'
              );
            }}
            staffUser={store.staffUser}
            onSignInStaff={store.handleSignInStaff}
            onSignOutStaff={store.handleSignOutStaff}
            onSyncSessionsNow={store.syncAllSessionsNow}
            onCheckConnection={store.checkFirestoreConnection}
          />
        )}
      </main>

      {/* Mobile Bottom Navigation */}
      <nav className="lg:hidden fixed inset-x-0 bottom-0 z-30 bg-white border-t border-[#DCE8DF] grid grid-cols-6 px-1 py-1.5 no-print">
        {NAV_ITEMS.map(({ id, label, icon: Icon }) => {
          const active = tab === id;
          return (
            <button
              key={id}
              type="button"
              onClick={() => setTab(id)}
              className={`min-h-[48px] rounded-xl flex flex-col items-center justify-center gap-0.5 text-[10px] font-semibold cursor-pointer ${
                active ? 'text-[#2E9E5B]' : 'text-[#5D6F66]'
              }`}
            >
              <Icon className="w-5 h-5" />
              <span>{label}</span>
            </button>
          );
        })}
      </nav>

      {/* Floating Quick-Control Bubble — only shown when testing outside-app preview from Settings */}
      {previewBubbleOpen && (
        <FloatingBubble
          bubble={store.db.bubble}
          stations={store.enabledStations}
          activities={store.db.activities}
          sessions={store.db.sessions}
          nowMs={store.nowMs}
          currency={store.db.settings.currency}
          intervalMinutes={store.db.settings.timedIntervalMinutes}
          onUpdateBubble={store.updateBubble}
          onDismissBubble={() => {
            store.updateBubble({ isExpanded: false });
            setPreviewBubbleOpen(false);
            store.showToast('Floating bubble closed.', 'info');
          }}
          onStartSession={store.startSession}
          onAdjustMatches={(id, delta) => store.adjustMatches(id, delta)}
          onToggleStartPause={store.toggleStartPause}
          onAdjustMinutes={store.adjustMinutes}
          onOpenCheckout={handleOpenCheckout}
        />
      )}

      {/* Checkout Modal */}
      {checkoutSession && (
        <CheckoutModal
          session={checkoutSession}
          extras={store.db.extras.filter((e) => e.sessionId === checkoutSession.id)}
          wallets={store.enabledWallets}
          customers={store.db.customers}
          nowMs={store.nowMs}
          currency={store.db.settings.currency}
          onConfirm={(params) => {
            const ok = store.checkoutSession(params);
            if (ok && params.status !== 'UNPAID') {
              const wallet = store.db.wallets.find((w) => w.id === params.walletId);
              if (wallet?.isDigital && params.paymentAmountEtb > 0) {
                setVerifyTarget({
                  sessionId: params.sessionId,
                  walletId: wallet.id,
                  expectedAmountEtb: params.paymentAmountEtb,
                });
              }
            }
            return ok;
          }}
          onClose={() => setCheckoutSessionId(null)}
        />
      )}

      {/* Post-Payment SMS Verification Modal */}
      {verifyTarget && (() => {
        const targetSession = store.db.sessions.find((s) => s.id === verifyTarget.sessionId);
        if (!targetSession) return null;
        const targetWallet =
          store.db.wallets.find((w) => w.id === verifyTarget.walletId) ?? null;
        return (
          <SmsVerifyModal
            session={targetSession}
            wallet={targetWallet}
            expectedAmountEtb={verifyTarget.expectedAmountEtb}
            currency={store.db.settings.currency}
            confirmedTransactions={store.confirmedTransactions}
            localSmsTransactions={store.localSmsTransactions}
            loadingConfirmed={store.loadingConfirmed}
            usedRefToSessionCode={store.usedSmsRefMap}
            companyCbeLast4={store.smsSettings.companyCbeLast4}
            onRefreshConfirmed={store.refreshConfirmedTransactions}
            onSaveLocalSms={store.saveLocalSmsTransaction}
            onVerifyWithSms={store.verifySessionWithSms}
            onFlagPendingErp={store.flagSessionPendingErp}
            onClose={() => setVerifyTarget(null)}
          />
        );
      })()}

      {/* Full-Screen Alarm Overlay */}
      {fullScreenAlarmSession && !checkoutSession && (
        <FullScreenAlarmModal
          session={fullScreenAlarmSession}
          currency={store.db.settings.currency}
          onStopAlarm={() => {
            handleDismissAlarmOverlay(
              fullScreenAlarmSession.id,
              fullScreenAlarmSession.alarmTriggeredForLimitSeconds
            );
            store.stopAlarmKeepSession(fullScreenAlarmSession.id);
          }}
          onExtend={() => {
            const supportsTimed =
              fullScreenAlarmSession.allowedBillingMode !== 'GAME' &&
              fullScreenAlarmSession.snapshotTimedPriceEtb > 0;
            if (supportsTimed) {
              store.addPrepaidDeposit(
                fullScreenAlarmSession.id,
                fullScreenAlarmSession.snapshotTimedPriceEtb,
                null
              );
            } else {
              const baseMin = Math.ceil(fullScreenAlarmSession.prepaidLimitSeconds / 60);
              store.setAlertAtMinutes(fullScreenAlarmSession.id, baseMin + 5);
            }
          }}
          onCheckout={() => {
            handleDismissAlarmOverlay(
              fullScreenAlarmSession.id,
              fullScreenAlarmSession.alarmTriggeredForLimitSeconds
            );
            handleOpenCheckout(fullScreenAlarmSession.id);
          }}
        />
      )}

      {/* Undo Toast */}
      {store.toast && (
        <div className="fixed bottom-20 lg:bottom-6 left-1/2 -translate-x-1/2 z-[65] max-w-[calc(100vw-2rem)] no-print">
          <div
            className={`px-4 py-2.5 rounded-xl border text-xs font-semibold flex items-center gap-3 text-white ${
              store.toast.tone === 'error'
                ? 'bg-[#D9433B] border-[#D9433B]'
                : store.toast.tone === 'success'
                  ? 'bg-[#2E9E5B] border-[#2E9E5B]'
                  : 'bg-[#22302A] border-[#22302A]'
            }`}
          >
            <span>{store.toast.message}</span>
            {store.toast.onUndo && (
              <button
                type="button"
                onClick={() => {
                  store.toast?.onUndo?.();
                  store.dismissToast();
                }}
                className="px-2 py-1 rounded-md bg-white/20 hover:bg-white/30 text-white font-bold cursor-pointer"
              >
                Undo
              </button>
            )}
            <button
              type="button"
              onClick={store.dismissToast}
              aria-label="Dismiss notification"
              className="text-white/75 hover:text-white cursor-pointer"
            >
              <X className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
