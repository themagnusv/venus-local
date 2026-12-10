// Zooming and scrolling a time chart, pure so it can be tested: a visible span inside the full one.
import { locale } from "../../i18n";
import { everyHours } from "./scale";

export interface Span {
  from: number;
  to: number;
}

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

/** The narrowest span a chart zooms to: half an hour shows each reading. */
export const MIN_SPAN = 30 * MINUTE;

/** [view] moved and sized to fit inside [full], never narrower than [MIN_SPAN]. */
export function clamp(view: Span, full: Span): Span {
  const fullSpan = full.to - full.from;
  const span = Math.min(fullSpan, Math.max(Math.min(MIN_SPAN, fullSpan), view.to - view.from));
  const from = Math.max(full.from, Math.min(full.to - span, view.from));
  return { from, to: from + span };
}

/** Zoomed by [factor] (below 1 closer, above 1 further) around [anchor], which stays where it is. */
export function zoom(view: Span, full: Span, anchor: number, factor: number): Span {
  const at = Math.max(view.from, Math.min(view.to, anchor));
  return clamp({ from: at - (at - view.from) * factor, to: at + (view.to - at) * factor }, full);
}

/** Scrolled by [ms] (positive: later). */
export function pan(view: Span, full: Span, ms: number): Span {
  return clamp({ from: view.from + ms, to: view.to + ms }, full);
}

/** Whether [view] shows less than [full] (a little slack: rolling windows move on). */
export function isZoomed(view: Span, full: Span): boolean {
  return view.to - view.from < (full.to - full.from) * 0.98;
}

/** The time labels for a span of any length: a round step that gives 3 to 7 labels, none hard against an edge. */
export function autoTicks(span: Span, zone: string): { at: number; label: string }[] {
  const length = span.to - span.from;
  const steps = [5 / 60, 10 / 60, 15 / 60, 0.5, 1, 2, 3, 6, 12, 24, 48, 24 * 7, 24 * 14, 24 * 28, 24 * 56];
  const step = steps.find((h) => length / (h * HOUR) <= 7) ?? 24 * 7;
  // Under an hour: every few minutes from the round moment; else the zone's whole hours.
  const moments = step < 1
    ? Array.from({ length: Math.floor(length / (step * HOUR)) + 2 }, (_, i) => Math.ceil(span.from / (step * HOUR)) * step * HOUR + i * step * HOUR)
    : everyHours({ from: span.from, to: span.to, width: 1 }, step, zone);
  const fmt = new Intl.DateTimeFormat(locale(), step < 24
    ? { hour: "2-digit", minute: "2-digit", hourCycle: "h23", timeZone: zone }
    : { day: "numeric", month: "short", timeZone: zone });
  return moments.filter((t) => (t - span.from) / length >= 0.04 && (t - span.from) / length <= 0.96).map((t) => ({ at: t, label: fmt.format(t) }));
}

/** A moment in the readout of a zoomed chart: the time, with the day when the span is longer than a day. */
export function moment(span: Span, t: number, zone: string): string {
  const time = new Intl.DateTimeFormat(locale(), { hour: "2-digit", minute: "2-digit", hourCycle: "h23", timeZone: zone }).format(t);
  if (span.to - span.from <= 24 * HOUR) return time;
  return `${new Intl.DateTimeFormat(locale(), { weekday: "short", day: "numeric", month: "short", timeZone: zone }).format(t)}, ${time}`;
}

/** How far back the charts reach: zooming out and scrolling stop here. */
export const HISTORY = 365 * 24 * HOUR;

/** The last [hours] up to [now]: a range button's stretch. */
export function preset(hours: number, now: number): Span {
  return { from: now - hours * HOUR, to: now };
}

/** Whether [view] is the range button's stretch: as long (within 2 %) and ending now. */
export function isPreset(view: Span, hours: number, now: number): boolean {
  return Math.abs(view.to - view.from - hours * HOUR) <= hours * HOUR * 0.02 && follows(view, now);
}

/** Whether [view] ends now (and so moves on with it as new readings come). */
export function follows(view: Span, now: number): boolean {
  return now - view.to < 2 * MINUTE;
}

/**
 * What to load for [view]: the view and as much again on each side (inside [full]), so scrolling shows
 * data at once; [loaded] is kept while it still covers the view at a fitting resolution.
 */
export function loadSpan(view: Span, full: Span, loaded: Span | null): Span {
  const length = view.to - view.from;
  if (loaded && loaded.from <= view.from && loaded.to >= view.to && loaded.to - loaded.from <= 4 * length) return loaded;
  return { from: Math.max(full.from, view.from - length), to: Math.min(full.to, view.to + length) };
}
