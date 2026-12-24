let audioCtx: AudioContext | null = null;
let alarmIntervalId: number | null = null;

function ensureContext(): AudioContext | null {
  if (typeof window === 'undefined') return null;
  if (!audioCtx) {
    const AudioContextCtor =
      window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    if (!AudioContextCtor) return null;
    audioCtx = new AudioContextCtor();
  }
  if (audioCtx.state === 'suspended') {
    audioCtx.resume().catch(() => {});
  }
  return audioCtx;
}

function playSingleChime() {
  const ctx = ensureContext();
  if (!ctx) return;

  const now = ctx.currentTime;
  const tones = [880, 1174.66];
  tones.forEach((freq, idx) => {
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = 'triangle';
    osc.frequency.setValueAtTime(freq, now + idx * 0.16);
    gain.gain.setValueAtTime(0.001, now + idx * 0.16);
    gain.gain.exponentialRampToValueAtTime(0.18, now + idx * 0.16 + 0.02);
    gain.gain.exponentialRampToValueAtTime(0.001, now + idx * 0.16 + 0.24);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(now + idx * 0.16);
    osc.stop(now + idx * 0.16 + 0.26);
  });
}

export function startAlarmLoop() {
  if (alarmIntervalId !== null) return;
  playSingleChime();
  alarmIntervalId = window.setInterval(playSingleChime, 1100);
}

export function stopAlarmLoop() {
  if (alarmIntervalId !== null) {
    window.clearInterval(alarmIntervalId);
    alarmIntervalId = null;
  }
}

export function playTestAlarm2s() {
  playSingleChime();
  window.setTimeout(playSingleChime, 750);
  window.setTimeout(playSingleChime, 1500);
}
