import { useEffect, useState } from 'react';

/** The current time, ticking every `ms` while `active`: drives clocks and the timeline cursor. */
export function useNow(active: boolean, ms = 250): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return;
    const timer = setInterval(() => {
      setNow(Date.now());
    }, ms);
    return () => {
      clearInterval(timer);
    };
  }, [active, ms]);
  return now;
}
