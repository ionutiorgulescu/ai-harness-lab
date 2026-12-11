import { useEffect, useRef, type ReactNode } from 'react';
import type { RunEvent } from '../api/types';
import ui from '../shared/ui.module.css';
import { hops, mapState, type EdgeId, type NodeId } from './flows';
import { PacketPlayer } from './packets';
import styles from './SystemMap.module.css';

interface Box {
  x: number;
  y: number;
  w: number;
  h: number;
  title: string;
}

const NODES: Record<NodeId, Box> = {
  browser: { x: 30, y: 150, w: 150, h: 72, title: 'Browser' },
  api: { x: 270, y: 150, w: 190, h: 72, title: 'Java API' },
  gateway: { x: 540, y: 50, w: 150, h: 72, title: 'Gateway' },
  ollama: { x: 740, y: 50, w: 140, h: 72, title: 'Ollama' },
  postgres: { x: 270, y: 300, w: 190, h: 72, title: 'Postgres' },
  sandbox: { x: 540, y: 250, w: 150, h: 72, title: 'Sandbox' },
};

type Side = 'left' | 'right' | 'top' | 'bottom';

function anchor(id: NodeId, side: Side, dy = 0): [number, number] {
  const { x, y, w, h } = NODES[id];
  const sides: Record<Side, [number, number]> = {
    left: [x, y + h / 2 + dy],
    right: [x + w, y + h / 2 + dy],
    top: [x + w / 2, y],
    bottom: [x + w / 2, y + h],
  };
  return sides[side];
}

/** A smooth S-curve between two points, bending along the longer axis. */
function curve([x1, y1]: [number, number], [x2, y2]: [number, number]): string {
  if (Math.abs(x2 - x1) >= Math.abs(y2 - y1)) {
    const mx = (x1 + x2) / 2;
    return `M${x1},${y1} C${mx},${y1} ${mx},${y2} ${x2},${y2}`;
  }
  const my = (y1 + y2) / 2;
  return `M${x1},${y1} C${x1},${my} ${x2},${my} ${x2},${y2}`;
}

/** Each wire as an SVG path, its first node at the start; and what travels on it. */
const EDGES: Record<EdgeId, { d: string; label: string; at: [number, number] }> = {
  'browser-api': {
    d: curve(anchor('browser', 'right'), anchor('api', 'left')),
    label: 'HTTP · SSE',
    at: [190, 178],
  },
  'api-gateway': {
    d: curve(anchor('api', 'right', -14), anchor('gateway', 'left')),
    label: 'HTTP',
    at: [478, 112],
  },
  'gateway-ollama': {
    d: curve(anchor('gateway', 'right'), anchor('ollama', 'left')),
    label: 'HTTP',
    at: [700, 78],
  },
  'api-postgres': {
    d: curve(anchor('api', 'bottom'), anchor('postgres', 'top')),
    label: 'JDBC',
    at: [372, 266],
  },
  'api-sandbox': {
    d: curve(anchor('api', 'right', 18), anchor('sandbox', 'left')),
    label: 'DOCKER',
    at: [478, 246],
  },
};

/** Animate an event that has only just happened (not the history a stream replays on connect). */
const FRESH_MS = 5000;

/**
 * The services a run passes through, live: each event sends its packets along the wires it really
 * used (a model call through the gateway to Ollama, a save to Postgres, the SSE message to the
 * browser), the node doing work pulses, and when another process takes the run over the Java node
 * says so. `replay` animates every event it is given, for replaying a finished run.
 */
export function SystemMap({
  events,
  replay = false,
  action,
}: {
  events: readonly RunEvent[];
  replay?: boolean;
  action?: ReactNode;
}) {
  const state = mapState(events);
  const layer = useRef<SVGGElement>(null);
  const wires = useRef(new Map<EdgeId, SVGPathElement>());
  const player = useRef<PacketPlayer | null>(null);
  const seen = useRef(new Set<number>());

  useEffect(() => {
    if (!layer.current || !PacketPlayer.canAnimate()) return;
    const created = new PacketPlayer(layer.current, (edge) => wires.current.get(edge) ?? null);
    player.current = created;
    return () => {
      created.dispose();
      player.current = null;
    };
  }, []);

  useEffect(() => {
    for (const event of events) {
      if (seen.current.has(event.seq)) continue;
      seen.current.add(event.seq);
      if (replay || Date.now() - Date.parse(event.createdAt) < FRESH_MS) {
        player.current?.send(hops(event));
      }
    }
  }, [events, replay]);

  const subtitle: Record<NodeId, string> = {
    browser: 'you · EventSource',
    api: state.process === undefined ? 'waiting for a worker' : `worker pid ${state.process}`,
    gateway: 'python · fastapi',
    ollama: state.model ?? 'local model',
    postgres: 'runs · jobs · events',
    sandbox: 'docker · run_python',
  };

  return (
    <section className={`${ui.panel} ${styles.map}`} aria-label="System map">
      <div className={styles.head}>
        <h2 className={ui.label}>System map · {replay ? 'replay' : 'live'}</h2>
        {action}
      </div>
      <svg viewBox="0 0 900 390" className={styles.svg} role="img" aria-label={describe(state)}>
        <g>
          {(Object.keys(EDGES) as EdgeId[]).map((edge) => (
            <g key={edge}>
              <path
                d={EDGES[edge].d}
                className={styles.wire}
                ref={(path) => {
                  if (path) wires.current.set(edge, path);
                }}
              />
              <path d={EDGES[edge].d} className={styles.flow} />
              <text x={EDGES[edge].at[0]} y={EDGES[edge].at[1]} className={styles.wireLabel}>
                {EDGES[edge].label}
              </text>
            </g>
          ))}
        </g>
        <g ref={layer} className={styles.packets} />
        {(Object.keys(NODES) as NodeId[]).map((id) => {
          const { x, y, w, h, title } = NODES[id];
          return (
            <g
              key={id}
              className={styles.node}
              data-node={id}
              data-busy={state.busy.has(id)}
              data-thinking={id === 'ollama' && state.thinking}
            >
              <rect
                className={styles.ring}
                x={x}
                y={y}
                width={w}
                height={h}
                rx={12}
                style={{ transformOrigin: `${x + w / 2}px ${y + h / 2}px` }}
              />
              <rect className={styles.card} x={x} y={y} width={w} height={h} rx={12} />
              <text className={styles.title} x={x + 16} y={y + 28}>
                {title}
              </text>
              <text className={styles.subtitle} x={x + 16} y={y + 47}>
                {subtitle[id]}
              </text>
              {id === 'api' && state.takeover && (
                <text className={styles.takeover} x={x + 16} y={y + 63}>
                  took over from {state.takeover.from}
                  {state.attempt > 1 ? ` · attempt ${state.attempt}` : ''}
                </text>
              )}
              {id === 'ollama' && state.thinking && (
                <rect
                  className={styles.meter}
                  x={x + 16}
                  y={y + h - 12}
                  width={w - 32}
                  height={3}
                  rx={1.5}
                />
              )}
            </g>
          );
        })}
      </svg>
    </section>
  );
}

function describe(state: ReturnType<typeof mapState>): string {
  if (state.finished) return 'The run has finished; no service is busy.';
  const busy = [...state.busy].join(', ');
  return `Busy: ${busy}.${state.takeover ? ` Process ${state.takeover.to} took the run over from ${state.takeover.from}.` : ''}`;
}
