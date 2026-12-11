import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useParams } from 'react-router';
import { cancelRun, getRun } from '../api/client';
import { SystemMap } from '../map/SystemMap';
import { REPLAY_SPEED, useReplay } from '../map/useReplay';
import type { Run } from '../api/types';
import ui from '../shared/ui.module.css';
import { Conversation } from './Conversation';
import { EventFeed } from './EventFeed';
import { totals } from '../events/events';
import { seconds } from '../shared/format';
import { Header } from '../shared/Header';
import layout from '../shared/page.module.css';
import { Timeline } from '../timeline/Timeline';
import { useNow } from '../shared/useNow';
import { useRunEvents } from '../events/useRunEvents';
import { useThread } from '../app/thread';

/** `/runs/:id`: one run, live. Keyed by id, so another run starts from a clean slate. */
export function RunPage() {
  const { id = '' } = useParams();
  return <RunConsole key={id} runId={id} />;
}

function RunConsole({ runId }: { runId: string }) {
  const queryClient = useQueryClient();
  const thread = useThread();
  const run = useQuery({ queryKey: ['run', runId], queryFn: () => getRun(runId) });
  const { events, connection } = useRunEvents(runId);
  const running = run.data?.status === 'queued' || run.data?.status === 'running';
  const paused = run.data?.status === 'awaiting_approval'; // the clock stops while a person decides
  const now = useNow(running);
  const replay = useReplay(events);

  useEffect(() => {
    thread.open(runId); // opened by its URL or from the list: on its own, unless already here
  }, [thread, runId]);

  // Each event changes the run (a step, a tool result, the answer): read it again. A finished
  // run can't change, so the events it replays on opening aren't news. Waiting for the first
  // read also covers the last event arriving before it: once the read lands, unfinished, the
  // effect runs again and reads it once more.
  const lastSeq = events.at(-1)?.seq;
  const changing = running || paused; // false until the first read lands
  useEffect(() => {
    if (changing && lastSeq !== undefined) {
      void queryClient.invalidateQueries({ queryKey: ['run', runId] });
    }
  }, [changing, lastSeq, runId, queryClient]);

  const cancel = useMutation({
    mutationFn: () => cancelRun(runId),
    onSuccess: (cancelled) => {
      queryClient.setQueryData(['run', runId], cancelled);
    },
  });

  if (run.error) {
    return (
      <main className={layout.page}>
        <section className={`${ui.panel} ${layout.message}`} role="alert">
          <h2 className={ui.label}>Run not found</h2>
          <p>{run.error.message}</p>
        </section>
      </main>
    );
  }
  if (!run.data) return <main className={layout.page} aria-busy="true" />;

  const { steps, tokens } = totals(events);
  const finished = events.find((event) => event.type === 'run.finished');
  const time =
    finished?.type === 'run.finished'
      ? { label: 'Active', value: seconds(finished.data.activeMs) }
      : {
          label: 'Elapsed',
          value: seconds(elapsedMs(run.data, events.at(-1)?.createdAt, now, running)),
        };

  return (
    <main className={layout.page}>
      <Header
        question={run.data.question}
        status={run.data.status}
        metrics={[
          { label: 'Steps', value: String(steps) },
          { label: 'Tokens', value: tokens.toLocaleString('en-US') },
          time,
        ]}
        action={
          (running || paused) && (
            <button
              type="button"
              className={ui.danger}
              disabled={cancel.isPending}
              onClick={() => {
                cancel.mutate();
              }}
            >
              CANCEL
            </button>
          )
        }
      />
      <div className={layout.main}>
        <SystemMap
          key={replay.round}
          events={replay.events}
          replay={replay.replaying}
          action={
            !running &&
            events.length > 0 && (
              <button
                type="button"
                className={ui.button}
                disabled={replay.replaying}
                onClick={replay.start}
              >
                ⟲ REPLAY ×{REPLAY_SPEED}
              </button>
            )
          }
        />
        <Conversation runIds={thread.runIds} activeId={runId} />
        <Timeline events={events} startedAt={run.data.createdAt} now={now} running={running} />
      </div>
      <EventFeed events={events} connection={connection} startedAt={run.data.createdAt} />
    </main>
  );
}

function elapsedMs(
  run: Run,
  lastEventAt: string | undefined,
  now: number,
  running: boolean,
): number {
  const end = running ? now : lastEventAt ? Date.parse(lastEventAt) : now;
  return Math.max(0, end - Date.parse(run.createdAt));
}
