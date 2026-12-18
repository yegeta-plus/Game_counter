import { CheckCircle2, FileCode2, FolderGit2, ShieldAlert, Smartphone, Terminal } from 'lucide-react';

const MODULES = [
  { path: 'android/app/src/main/java/.../core/billing/', desc: 'BillingEngine, 4 rounding policies, prepaid & refund math' },
  { path: 'android/app/src/main/java/.../core/session/', desc: 'SessionStateMachine & SYYYYMMDD-NNN code generator' },
  { path: 'android/app/src/main/java/.../data/database/', desc: 'Room DB v2, MIGRATION_1_2, 11 entities, DAOs & 7-station defaults' },
  { path: 'android/app/src/main/java/.../services/overlay/', desc: 'WindowManager TYPE_APPLICATION_OVERLAY draggable bubble & quick panel' },
  { path: 'android/app/src/main/java/.../services/alarm/', desc: 'AlarmManager, WakeLock ForegroundService, audio/vibration, BootReceiver' },
  { path: 'android/app/src/main/java/.../ui/', desc: 'Jetpack Compose M3 screens: Home, Checkout, Reports, History, Customers, Settings' },
  { path: 'android/app/src/main/java/.../backup/', desc: 'Full JSON export/import with SHA-256 checksum & restore preview' },
  { path: 'android/app/src/main/java/.../integrations/erp/', desc: 'Disconnected-by-default Plus Game Zone ERP offline queue & sync' },
  { path: '.github/workflows/android-build.yml', desc: 'GitHub Actions JDK 17 + Gradle 8.9 automated test & APK build' },
];

export default function App() {
  return (
    <div className="min-h-screen bg-[#F6FBF7] text-[#22302A] p-4 sm:p-8">
      <div className="max-w-4xl mx-auto space-y-6">
        <header className="bg-white border border-[#DCE8DF] rounded-2xl p-6 shadow-sm">
          <div className="flex items-center gap-3 mb-2">
            <div className="w-11 h-11 rounded-xl bg-[#2E9E5B] text-white flex items-center justify-center">
              <Smartphone className="w-6 h-6" />
            </div>
            <div>
              <h1 className="text-2xl font-extrabold tracking-tight">PlusZone Game Counter</h1>
              <p className="text-sm text-[#5D6F66]">Native Android Kotlin &amp; Jetpack Compose Project Repository</p>
            </div>
          </div>
          <p className="text-sm text-[#22302A]/85 mt-3 leading-relaxed">
            The complete Native Android source code lives inside <code className="px-1.5 py-0.5 rounded bg-[#E6F6EC] text-[#22302A] font-semibold">/android</code> with automated APK compilation configured in <code className="px-1.5 py-0.5 rounded bg-[#E6F6EC] text-[#22302A] font-semibold">.github/workflows/android-build.yml</code>.
          </p>
        </header>

        <section className="bg-[#FEF4E8] border border-[#D9822B]/40 rounded-2xl p-5 flex items-start gap-3">
          <ShieldAlert className="w-5 h-5 text-[#D9822B] shrink-0 mt-0.5" />
          <div className="text-sm space-y-1">
            <p className="font-bold">Cloud APK Compilation Required (GitHub Actions)</p>
            <p className="text-[#22302A]/85">
              This web preview container does not include a JDK or Android SDK. Push this repository to GitHub to automatically run <code className="font-semibold">gradle testDebugUnitTest</code> and compile <code className="font-semibold">app-debug.apk</code> (plus signed release APK when signing secrets are set).
            </p>
          </div>
        </section>

        <section className="bg-white border border-[#DCE8DF] rounded-2xl p-6 space-y-4">
          <div className="flex items-center gap-2 font-bold text-lg">
            <FolderGit2 className="w-5 h-5 text-[#2E9E5B]" />
            <h2>Build APK From Your Phone (No Android Studio Needed)</h2>
          </div>
          <ol className="list-decimal list-inside space-y-2 text-sm text-[#22302A]/90">
            <li>Sync or push this workspace to a GitHub repository on <strong>main</strong> or <strong>master</strong>.</li>
            <li>Open GitHub in your phone browser and tap the <strong>Actions</strong> tab.</li>
            <li>Select <strong>Build PlusZone Game Counter Android APK</strong> (or trigger manually via <strong>Run workflow</strong>).</li>
            <li>Download <strong>pluszone-game-counter-debug-apk</strong> from the workflow Artifacts and install on Android.</li>
          </ol>
        </section>

        <section className="bg-white border border-[#DCE8DF] rounded-2xl p-6 space-y-3">
          <div className="flex items-center gap-2 font-bold text-lg">
            <FileCode2 className="w-5 h-5 text-[#2F7FD8]" />
            <h2>Native Android Modules Included</h2>
          </div>
          <div className="grid gap-2.5 sm:grid-cols-2">
            {MODULES.map((m) => (
              <div key={m.path} className="p-3 rounded-xl bg-[#F6FBF7] border border-[#DCE8DF]">
                <div className="flex items-center gap-1.5 text-xs font-mono font-bold text-[#2E9E5B] break-all">
                  <CheckCircle2 className="w-3.5 h-3.5 shrink-0" />
                  <span>{m.path}</span>
                </div>
                <p className="text-xs text-[#5D6F66] mt-1">{m.desc}</p>
              </div>
            ))}
          </div>
        </section>

        <footer className="flex items-center gap-2 text-xs text-[#5D6F66] px-1">
          <Terminal className="w-4 h-4" />
          <span>Docs: /android/docs/INSTALLATION_AND_GITHUB_BUILD.md • /android/docs/VERIFICATION_REPORT.md</span>
        </footer>
      </div>
    </div>
  );
}
