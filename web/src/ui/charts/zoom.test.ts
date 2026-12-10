import { describe, expect, it } from "vitest";
import { autoTicks, clamp, isPreset, isZoomed, loadSpan, MIN_SPAN, pan, preset, zoom } from "./zoom";

const H = 3_600_000;
const full = { from: 0, to: 24 * H };

describe("zooming a time chart", () => {
  it("zooms around the point under the pointer, which stays put", () => {
    const view = zoom(full, full, 6 * H, 0.5);
    expect(view).toEqual({ from: 3 * H, to: 15 * H });
    expect(isZoomed(view, full)).toBe(true);
  });

  it("never leaves the full span, nor gets narrower than half an hour", () => {
    expect(pan({ from: 20 * H, to: 24 * H }, full, 5 * H)).toEqual({ from: 20 * H, to: 24 * H });
    expect(pan({ from: 0, to: 4 * H }, full, -H)).toEqual({ from: 0, to: 4 * H });
    expect(zoom(full, full, 12 * H, 0.0001).to - zoom(full, full, 12 * H, 0.0001).from).toBe(MIN_SPAN);
    expect(zoom(full, full, 12 * H, 10)).toEqual(full);
    expect(clamp({ from: -5 * H, to: 30 * H }, full)).toEqual(full);
  });

  it("labels any span with a round step", () => {
    const ticks = autoTicks({ from: Date.parse("2026-12-09T08:00:00Z"), to: Date.parse("2026-12-09T11:00:00Z") }, "UTC");
    expect(ticks.map((t) => t.label)).toEqual(["08:30", "09:00", "09:30", "10:00", "10:30"]);
    const days = autoTicks({ from: Date.parse("2026-12-01T00:00:00Z"), to: Date.parse("2026-12-06T00:00:00Z") }, "UTC");
    expect(days.length).toBeGreaterThanOrEqual(3);
    const half = autoTicks({ from: Date.parse("2026-12-09T08:00:00Z"), to: Date.parse("2026-12-09T08:30:00Z") }, "UTC");
    expect(half.map((t) => t.label)).toEqual(["08:05", "08:10", "08:15", "08:20", "08:25"]);
  });

  it("range buttons are stretches ending now, and data loads with a margin to scroll into", () => {
    const now = 100 * H;
    expect(preset(24, now)).toEqual({ from: 76 * H, to: now });
    expect(isPreset({ from: 76 * H, to: now }, 24, now)).toBe(true);
    expect(isPreset({ from: 70 * H, to: 94 * H }, 24, now)).toBe(false);
    const big = { from: 0, to: now };
    const loaded = loadSpan({ from: 80 * H, to: 90 * H }, big, null);
    expect(loaded).toEqual({ from: 70 * H, to: 100 * H });
    // Still inside: kept; scrolled out or zoomed far in: loaded anew.
    expect(loadSpan({ from: 75 * H, to: 85 * H }, big, loaded)).toBe(loaded);
    expect(loadSpan({ from: 60 * H, to: 70 * H }, big, loaded)).toEqual({ from: 50 * H, to: 80 * H });
    expect(loadSpan({ from: 80 * H, to: 81 * H }, big, loaded)).toEqual({ from: 79 * H, to: 82 * H });
  });
});
