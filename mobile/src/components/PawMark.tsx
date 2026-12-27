interface PawMarkProps {
  size?: number;
  className?: string;
}

export function PawMark({ size = 14, className }: PawMarkProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="currentColor"
      aria-hidden="true"
      className={className}
    >
      <circle cx="7.2" cy="8.2" r="2.1" />
      <circle cx="12" cy="6.2" r="2.2" />
      <circle cx="16.8" cy="8.2" r="2.1" />
      <circle cx="19.2" cy="12.2" r="1.8" />
      <path d="M12 10.6c-3.1 0-5.4 2.3-5.4 4.8 0 1.8 1.2 3 3 3 1 0 1.6-.4 2.4-.4s1.4.4 2.4.4c1.8 0 3-1.2 3-3 0-2.5-2.3-4.8-5.4-4.8Z" />
    </svg>
  );
}
