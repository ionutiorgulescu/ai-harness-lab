import { useEffect, useState } from 'react';
import { eventStreamUrl } from '../api/client';
import type { RunEvent } from '../api/types';
import { EVENT_TYPES, FINAL_EVENTS, merge } from './events';

export type Connection = 'connecting' | 'live' | 'reconnecting' | 'done';

/**
 * A run's events, live: the Server-Sent Events stream through the browser's EventSource. If the
 * connection drops, EventSource reconnects with `Last-Event-ID` and the server sends only what was
 * missed; `merge` drops any duplicate. The stream is closed after the run's last event (left open,
 * EventSource would reconnect forever). Mount it once per run: give the component `key={runId}`.
 */
export function useRunEvents(runId: string): { events: RunEvent[]; connection: Connection } {
  const [events, setEvents] = useState<RunEvent[]>([]);
  const [connection, setConnection] = useState<Connection>('connecting');

  useEffect(() => {
    const source = new EventSource(eventStreamUrl(runId));
    source.onopen = () => {
      setConnection('live');
    };
    source.onerror = () => {
      setConnection((now) => (now === 'done' ? now : 'reconnecting'));
    };
    const receive = (message: MessageEvent<string>) => {
      const event = JSON.parse(message.data) as RunEvent;
      setEvents((known) => merge(known, [event]));
      if (FINAL_EVENTS.has(event.type)) {
        source.close();
        setConnection('done');
      }
    };
    for (const type of EVENT_TYPES) source.addEventListener(type, receive);
    return () => {
      source.close();
    };
  }, [runId]);

  return { events, connection };
}
