import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from "react";
import { t } from "../../i18n";
import { Icon } from "../Icon";
import { Segmented } from "../Segmented";
import { clamp, follows, HISTORY, isPreset, loadSpan as loadSpanOf, MIN_SPAN, pan, preset, zoom, type Span } from "./zoom";
import styles from "./Charts.module.css";

interface ZoomState {
  /** What the charts show now. */
  view: Span;
  /** How far they can go: the last year up to now. */
  full: Span;
  /** Zooms around [anchor] (the pointer), or without one around the middle, keeping a stretch that ends now ending now. */
  zoomAt: (anchor: number | null, factor: number) => void;
  panBy: (ms: number) => void;
  /** The last [hours] up to now (a range button). */
  show: (hours: number) => void;
}

const Context = createContext<ZoomState | null>(null);

/** Now, moved on every minute: the charts' right edge. */
function useNow(): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const every = setInterval(() => setNow(Date.now()), 60_000);
    return () => clearInterval(every);
  }, []);
  return now;
}

/**
 * One stretch of time for every chart inside: they show it together and move together. It starts as
 * the last [hours]; zooming and scrolling reach a year back, and a stretch that ends now keeps ending
 * now. With [bounds] (a past day) it starts as that and stays inside it.
 */
export function ZoomProvider({ hours = 24, bounds, children }: { hours?: number; bounds?: Span; children: ReactNode }) {
  const now = useNow();
  const full = useMemo(() => bounds ?? { from: now - HISTORY, to: now }, [bounds?.from, bounds?.to, now]); // eslint-disable-line react-hooks/exhaustive-deps
  const [view, setView] = useState(() => bounds ?? preset(hours, Date.now()));

  // Following now: the stretch moves on with it.
  const lastNow = useRef(now);
  useEffect(() => {
    const step = now - lastNow.current;
    lastNow.current = now;
    if (step > 0 && !bounds) setView((v) => (follows(v, now - step) ? { from: v.from + step, to: v.to + step } : v));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [now]);

  const value = useMemo<ZoomState>(
    () => ({
      view,
      full,
      zoomAt: (anchor, factor) =>
        setView((v) => zoom(v, full, anchor ?? (follows(v, full.to) ? full.to : (v.from + v.to) / 2), factor)),
      panBy: (ms) => setView((v) => pan(v, full, ms)),
      show: (h) => setView(clamp(preset(h, Date.now()), full)),
    }),
    [view, full],
  );
  return <Context.Provider value={value}>{children}</Context.Provider>;
}

/** The zoom of the charts around, or null for a chart that isn't zoomable. */
export function useZoom(): ZoomState | null {
  return useContext(Context);
}

/** − and + for the charts around. */
export function ZoomControls() {
  const z = useZoom();
  if (!z) return null;
  const span = z.view.to - z.view.from;
  return (
    <div className={styles.zoom} role="group" aria-label={t("zoom.label")}>
      <button type="button" aria-label={t("zoom.out")} disabled={span >= z.full.to - z.full.from} onClick={() => z.zoomAt(null, 2)}>
        <Icon name="dash" size={16} />
      </button>
      <button type="button" aria-label={t("zoom.in")} disabled={span <= MIN_SPAN} onClick={() => z.zoomAt(null, 0.5)}>
        <Icon name="plus" size={16} />
      </button>
    </div>
  );
}

/** The range buttons: each shows its last hours up to now; none is lit once the charts are zoomed or scrolled away. */
export function RangePresets<T extends string>({ options, onPick }: { options: { value: T; hours: number; label: string }[]; onPick?: (value: T) => void }) {
  const z = useZoom();
  if (!z) return null;
  const lit = options.find((o) => isPreset(z.view, o.hours, z.full.to));
  return (
    <Segmented
      value={(lit?.value ?? "") as T}
      onChange={(v) => {
        const o = options.find((x) => x.value === v)!;
        z.show(o.hours);
        onPick?.(v);
      }}
      options={options.map((o) => ({ value: o.value, label: o.label }))}
    />
  );
}

/**
 * Zooming and scrolling a chart by hand, on the element that holds its plot ([plotWidth] wide, time
 * running left to right over the current view):
 * - zoom: the wheel or a trackpad pinch, two fingers on a touch screen, + and − keys
 * - scroll: drag, Shift + wheel or a sideways swipe, one finger sideways on a touch screen
 * On a touch screen, up and down still scroll the page. Returns whether a drag is going on (the readout waits).
 */
export function useZoomGestures(ref: RefObject<HTMLElement | null>, plotWidth: number): RefObject<boolean> {
  const z = useZoom();
  const dragging = useRef(false);
  const latest = useRef(z);
  latest.current = z;
  const widthRef = useRef(plotWidth);
  widthRef.current = plotWidth;

  const timeAt = useCallback((clientX: number) => {
    const el = ref.current;
    const zz = latest.current;
    if (!el || !zz) return 0;
    const px = clientX - el.getBoundingClientRect().left;
    return zz.view.from + (Math.max(0, Math.min(widthRef.current, px)) / Math.max(1, widthRef.current)) * (zz.view.to - zz.view.from);
  }, [ref]);

  useEffect(() => {
    const el = ref.current;
    if (!el || !z) return;
    const msPerPx = () => {
      const zz = latest.current!;
      return (zz.view.to - zz.view.from) / Math.max(1, widthRef.current);
    };

    const onWheel = (e: WheelEvent) => {
      const zz = latest.current;
      if (!zz) return;
      e.preventDefault();
      if (e.shiftKey || Math.abs(e.deltaX) > Math.abs(e.deltaY)) {
        zz.panBy((e.deltaX === 0 ? e.deltaY : e.deltaX) * msPerPx());
      } else {
        // About a fifth per wheel notch; a trackpad or a pinch sends many small steps.
        zz.zoomAt(timeAt(e.clientX), Math.exp(Math.max(-0.5, Math.min(0.5, e.deltaY * 0.002))));
      }
    };

    // Pointers down on the plot: one drags (scrolls), two pinch (zoom).
    const down = new Map<number, { x: number; y: number }>();
    let last: { x: number; dist: number } | null = null;
    let moved = 0;
    const spread = () => {
      const [a, b] = [...down.values()];
      return a && b ? Math.abs(a.x - b.x) : 0;
    };
    const centre = () => [...down.values()].reduce((s, p) => s + p.x, 0) / down.size;

    const onDown = (e: PointerEvent) => {
      if (e.pointerType === "mouse" && e.button !== 0) return;
      down.set(e.pointerId, { x: e.clientX, y: e.clientY });
      last = { x: centre(), dist: spread() };
      moved = 0;
    };
    const onMove = (e: PointerEvent) => {
      if (!down.has(e.pointerId) || !last) return;
      down.set(e.pointerId, { x: e.clientX, y: e.clientY });
      const zz = latest.current!;
      const x = centre();
      if (down.size >= 2) {
        const dist = spread();
        if (last.dist > 0 && dist > 0) zz.zoomAt(timeAt(x), last.dist / dist);
        last = { x, dist };
        dragging.current = true;
        return;
      }
      moved += Math.abs(x - last.x);
      if (moved > 4) {
        if (!dragging.current) el.setPointerCapture(e.pointerId);
        dragging.current = true;
        zz.panBy(-(x - last.x) * msPerPx());
      }
      last = { x, dist: 0 };
    };
    const onUp = (e: PointerEvent) => {
      down.delete(e.pointerId);
      last = down.size ? { x: centre(), dist: spread() } : null;
      if (down.size === 0) setTimeout(() => (dragging.current = false), 0);
    };
    const onKey = (e: KeyboardEvent) => {
      const zz = latest.current;
      if (!zz) return;
      if (e.key === "+" || e.key === "=") zz.zoomAt(null, 0.5);
      else if (e.key === "-" || e.key === "_") zz.zoomAt(null, 2);
      else return;
      e.preventDefault();
    };

    el.addEventListener("wheel", onWheel, { passive: false });
    el.addEventListener("pointerdown", onDown);
    el.addEventListener("pointermove", onMove);
    el.addEventListener("pointerup", onUp);
    el.addEventListener("pointercancel", onUp);
    el.addEventListener("keydown", onKey);
    return () => {
      el.removeEventListener("wheel", onWheel);
      el.removeEventListener("pointerdown", onDown);
      el.removeEventListener("pointermove", onMove);
      el.removeEventListener("pointerup", onUp);
      el.removeEventListener("pointercancel", onUp);
      el.removeEventListener("keydown", onKey);
    };
    // The handlers read the zoom through refs; they need setting up once per element.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ref, z !== null, timeAt]);

  return dragging;
}

/**
 * The stretch to load for the charts around: the view with a margin on each side, kept while the view
 * stays inside it at a fitting resolution, so scrolling shows data at once. A new one once the view
 * rests (a wheel or a pinch moves it many times a second). It is up to three times the view: ask for
 * three times the points the view needs.
 */
export function useLoadSpan(): Span | null {
  const z = useZoom();
  const [loaded, setLoaded] = useState<Span | null>(() => (z ? loadSpanOf(z.view, z.full, null) : null));
  const from = z?.view.from ?? 0;
  const to = z?.view.to ?? 0;
  useEffect(() => {
    if (!z) return;
    const wait = setTimeout(() => setLoaded((l) => loadSpanOf(z.view, z.full, l)), 200);
    return () => clearTimeout(wait);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [from, to]);
  return z ? loaded : null;
}
