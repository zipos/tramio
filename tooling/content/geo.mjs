// Route geometry helpers shared by the content tooling. Coordinates are [lat, lon].

const R = 6_371_000;
const rad = (d) => (d * Math.PI) / 180;

export function haversine(a, b) {
  const dPhi = rad(b[0] - a[0]);
  const dLam = rad(b[1] - a[1]);
  const h =
    Math.sin(dPhi / 2) ** 2 + Math.cos(rad(a[0])) * Math.cos(rad(b[0])) * Math.sin(dLam / 2) ** 2;
  return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** Local east/north metres of `p` relative to `o`. */
export function toLocal(o, p) {
  const mLat = (Math.PI * R) / 180;
  return [(p[1] - o[1]) * mLat * Math.cos(rad(o[0])), (p[0] - o[0]) * mLat];
}

/** Cumulative distance (m) at every vertex. */
export function cumulative(line) {
  const out = [0];
  for (let i = 1; i < line.length; i++) out.push(out[i - 1] + haversine(line[i - 1], line[i]));
  return out;
}

/** Point `along` metres down the line, plus the travel bearing there. */
export function pointAt(line, cum, along) {
  const total = cum[cum.length - 1];
  const d = Math.max(0, Math.min(total, along));
  let i = 1;
  while (i < cum.length - 1 && cum[i] < d) i++;
  const seg = cum[i] - cum[i - 1] || 1;
  const t = (d - cum[i - 1]) / seg;
  const a = line[i - 1];
  const b = line[i];
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
}

/**
 * Travel heading (degrees) at `along`, averaged over a window so a kink in the
 * polyline at a stop bay does not flip left and right.
 */
export function headingAt(line, cum, along, window = 40) {
  const a = pointAt(line, cum, along - window);
  const b = pointAt(line, cum, along + window);
  const [e, n] = toLocal(a, b);
  return ((Math.atan2(e, n) * 180) / Math.PI + 360) % 360;
}

/**
 * Nearest point on the line. `minAlong`/`maxAlong` restrict the search, which
 * matters where a route doubles back on itself.
 */
export function project(line, cum, p, { minAlong = 0, maxAlong = Infinity } = {}) {
  let best = { distM: Infinity, alongM: 0 };
  for (let i = 1; i < line.length; i++) {
    if (cum[i] < minAlong || cum[i - 1] > maxAlong) continue;
    const [bx, by] = toLocal(line[i - 1], line[i]);
    const [px, py] = toLocal(line[i - 1], p);
    const len2 = bx * bx + by * by;
    const t = len2 === 0 ? 0 : Math.max(0, Math.min(1, (px * bx + py * by) / len2));
    const distM = Math.hypot(px - t * bx, py - t * by);
    if (distM < best.distM) best = { distM, alongM: cum[i - 1] + t * (cum[i] - cum[i - 1]) };
  }
  return best;
}

/** Which side of the direction of travel `p` is on, seen from `along`. */
export function sideOf(line, cum, p, along) {
  const heading = headingAt(line, cum, along);
  const [e, n] = toLocal(pointAt(line, cum, along), p);
  const right = e * Math.cos(rad(heading)) - n * Math.sin(rad(heading));
  return { side: right >= 0 ? 'right' : 'left', offsetM: Math.abs(right), heading };
}

/** Douglas–Peucker in local metres. */
export function simplify(line, toleranceM) {
  if (line.length < 3) return line.slice();
  const keep = new Uint8Array(line.length);
  keep[0] = keep[line.length - 1] = 1;
  const stack = [[0, line.length - 1]];
  while (stack.length > 0) {
    const [lo, hi] = stack.pop();
    const [bx, by] = toLocal(line[lo], line[hi]);
    const len2 = bx * bx + by * by;
    let worst = 0;
    let at = -1;
    for (let i = lo + 1; i < hi; i++) {
      const [px, py] = toLocal(line[lo], line[i]);
      const t = len2 === 0 ? 0 : Math.max(0, Math.min(1, (px * bx + py * by) / len2));
      const d = Math.hypot(px - t * bx, py - t * by);
      if (d > worst) {
        worst = d;
        at = i;
      }
    }
    if (worst > toleranceM) {
      keep[at] = 1;
      stack.push([lo, at], [at, hi]);
    }
  }
  return line.filter((_, i) => keep[i] === 1);
}
