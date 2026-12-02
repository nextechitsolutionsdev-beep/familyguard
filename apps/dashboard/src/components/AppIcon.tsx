import { useState } from 'react';

/** The app's real icon (sent by the child's phone), or its first letter while the icon isn't available yet. */
export default function AppIcon({ hash, label, size = 48 }: { hash: string | null; label: string; size?: number }) {
  const [failed, setFailed] = useState(false);
  const style = { width: size, height: size, fontSize: size * 0.45 };
  if (hash && !failed) {
    return <img className="app-icon-img" src={`/v1/icons/${hash}`} alt="" style={style} loading="lazy" onError={() => setFailed(true)} />;
  }
  return (
    <span className="app-icon" style={style} aria-hidden>
      {label.slice(0, 1).toUpperCase()}
    </span>
  );
}
