import type { EdgeId, Hop, Traffic } from './flows';

const SVG = 'http://www.w3.org/2000/svg';
const COLORS: Record<Traffic, string> = { model: '#9b8cff', tool: '#3dffb0', data: '#4de2ff' };
const HOP_MS = 520;
const TAIL = 46;

/**
 * Plays packets along the map's wires, one hop after another, outside React: each frame moves an
 * SVG circle and its glowing tail with `requestAnimationFrame`, so a busy run doesn't re-render
 * the page 60 times a second. When events arrive faster than they can be shown (a burst, or a
 * replay), each hop gets quicker so the map keeps up.
 */
export class PacketPlayer {
  private readonly queue: Hop[] = [];
  private playing = false;
  private disposed = false;

  constructor(
    private readonly layer: SVGGElement,
    private readonly wire: (edge: EdgeId) => SVGPathElement | null,
  ) {}

  /**
   * Packets can be drawn: the browser measures SVG paths (jsdom, in tests, doesn't) and the user
   * hasn't asked for less motion.
   */
  static canAnimate(): boolean {
    try {
      const probe = document.createElementNS(SVG, 'path');
      probe.setAttribute('d', 'M0,0 L10,0');
      return (
        probe.getTotalLength() === 10 && !matchMedia('(prefers-reduced-motion: reduce)').matches
      );
    } catch {
      return false;
    }
  }

  send(hops: readonly Hop[]): void {
    this.queue.push(...hops);
    if (!this.playing) void this.play();
  }

  dispose(): void {
    this.disposed = true;
    this.queue.length = 0;
    this.layer.replaceChildren();
  }

  private async play(): Promise<void> {
    this.playing = true;
    for (let hop = this.queue.shift(); hop && !this.disposed; hop = this.queue.shift()) {
      const ms = HOP_MS / Math.min(6, 1 + this.queue.length / 3);
      await this.fly(hop, ms);
    }
    this.playing = false;
  }

  private fly(hop: Hop, ms: number): Promise<void> {
    const path = this.wire(hop.edge);
    if (!path) return Promise.resolve();
    const length = path.getTotalLength();
    const color = COLORS[hop.traffic];

    const tail = document.createElementNS(SVG, 'path');
    tail.setAttribute('d', path.getAttribute('d') ?? '');
    tail.setAttribute('fill', 'none');
    tail.setAttribute('stroke', color);
    tail.setAttribute('stroke-width', '3');
    tail.setAttribute('stroke-linecap', 'round');
    tail.setAttribute('stroke-dasharray', `${TAIL} ${length + TAIL}`);
    const halo = document.createElementNS(SVG, 'circle');
    halo.setAttribute('r', '11');
    halo.setAttribute('fill', color);
    halo.setAttribute('opacity', '0.35');
    const head = document.createElementNS(SVG, 'circle');
    head.setAttribute('r', '4.5');
    head.setAttribute('fill', '#fff');
    this.layer.append(tail, halo, head);

    return new Promise((done) => {
      const start = performance.now();
      const frame = (now: number) => {
        const k = Math.min(1, (now - start) / ms);
        const eased = k < 0.5 ? 2 * k * k : 1 - (-2 * k + 2) ** 2 / 2;
        const at = (hop.back ? 1 - eased : eased) * length;
        const point = path.getPointAtLength(at);
        for (const dot of [halo, head]) {
          dot.setAttribute('cx', String(point.x));
          dot.setAttribute('cy', String(point.y));
        }
        // The tail trails the head: behind it going out, behind it coming back.
        tail.setAttribute('stroke-dashoffset', String(hop.back ? -at : TAIL - at));
        if (k < 1 && !this.disposed) {
          requestAnimationFrame(frame);
        } else {
          tail.remove();
          halo.remove();
          head.remove();
          done();
        }
      };
      requestAnimationFrame(frame);
    });
  }
}
