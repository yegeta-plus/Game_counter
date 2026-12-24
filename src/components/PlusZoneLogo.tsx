import { useState } from 'react';

const LOGO_SRC = '/src/assets/images/pluszone_app_logo_1798132631782.jpg';

export function PlusZoneLogo({ className = 'w-9 h-9' }: { className?: string }) {
  const [failed, setFailed] = useState(false);

  if (failed) {
    return (
      <svg
        viewBox="0 0 64 64"
        fill="none"
        xmlns="http://www.w3.org/2000/svg"
        className={`${className} rounded-xl shrink-0`}
        aria-label="PlusZone logo"
      >
        <defs>
          <linearGradient id="pzBg" x1="0" y1="0" x2="64" y2="64" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stopColor="#12211B" />
            <stop offset="55%" stopColor="#1E3A2F" />
            <stop offset="100%" stopColor="#0E1915" />
          </linearGradient>
          <linearGradient id="pzPlus" x1="16" y1="16" x2="48" y2="48" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stopColor="#5BE290" />
            <stop offset="100%" stopColor="#2E9E5B" />
          </linearGradient>
        </defs>
        <rect width="64" height="64" rx="16" fill="url(#pzBg)" />
        <rect x="4" y="4" width="56" height="56" rx="13" stroke="#5BE290" strokeOpacity="0.28" strokeWidth="1.5" />
        <path
          d="M32 11a21 21 0 0 1 19.5 13.2M53 32a21 21 0 0 1-14.2 19.9M24 51.4A21 21 0 0 1 11.4 36"
          stroke="#5BE290"
          strokeWidth="2.4"
          strokeLinecap="round"
          strokeOpacity="0.65"
        />
        <rect x="27" y="16" width="10" height="32" rx="4.5" fill="url(#pzPlus)" />
        <rect x="16" y="27" width="32" height="10" rx="4.5" fill="url(#pzPlus)" />
        <circle cx="32" cy="32" r="3" fill="#F6FBF7" />
      </svg>
    );
  }

  return (
    <img
      src={LOGO_SRC}
      alt="PlusZone logo"
      referrerPolicy="no-referrer"
      onError={() => setFailed(true)}
      className={`${className} rounded-xl object-cover border border-[#DCE8DF] shrink-0`}
    />
  );
}
