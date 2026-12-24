export function PlusZoneLogo({ className = 'w-9 h-9' }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 64 64"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      className={className}
      aria-label="PlusZone logo"
    >
      <rect x="2" y="2" width="60" height="60" rx="16" fill="#2E9E5B" />
      <circle cx="32" cy="32" r="20" fill="#F6FBF7" />
      <rect x="29" y="19" width="6" height="26" rx="3" fill="#22302A" />
      <rect x="19" y="29" width="26" height="6" rx="3" fill="#22302A" />
    </svg>
  );
}
