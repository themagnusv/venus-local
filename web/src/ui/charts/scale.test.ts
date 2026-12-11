import { describe, expect, it } from "vitest";
import { axis, everyHours, niceStep } from "./scale";

describe("chart axes", () => {
  it("rounds an axis out to whole steps around the values", () => {
    expect(axis([12.3, 31.8], 5)).toEqual({ min: 10, max: 35, ticks: [10, 15, 20, 25, 30, 35] });
    expect(axis([40, 60], 25, { min: 0, max: 100 }).ticks).toEqual([0, 25, 50, 75, 100]);
    expect(axis([], 10)).toEqual({ min: 0, max: 10, ticks: [0, 10] });
  });

  it("picks steps of 1, 2 or 5", () => {
    expect(niceStep(2400)).toBe(500);
    expect(niceStep(37)).toBe(10);
    expect(niceStep(0.18)).toBe(0.05);
  });

  it("puts time ticks on the zone's whole hours", () => {
    // 2026-12-08 10:00 UTC is 12:00 in Kyiv; ticks every 6 h fall on 18:00, 00:00, 06:00, 12:00 there.
    const from = Date.UTC(2026, 11, 8, 10, 0);
    const ticks = everyHours({ from, to: from + 24 * 3_600_000, width: 100 }, 6, "Europe/Kyiv");
    expect(ticks.map((t) => new Date(t).toISOString())).toEqual([
      "2026-12-08T10:00:00.000Z", "2026-12-08T16:00:00.000Z", "2026-12-08T22:00:00.000Z", "2026-12-09T04:00:00.000Z", "2026-12-09T10:00:00.000Z",
    ]);
  });

  it("keeps ticks on the hour across a clock change", () => {
    // Kyiv goes from UTC+3 to UTC+2 on 25 October 2026 at 04:00.
    const from = Date.UTC(2026, 9, 23, 12);
    const ticks = everyHours({ from, to: from + 4 * 24 * 3_600_000, width: 100 }, 24, "Europe/Kyiv");
    const local = ticks.map((t) => new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Kyiv", day: "numeric", hour: "2-digit", hourCycle: "h23" }).format(t));
    expect(local).toEqual(["24, 00", "25, 00", "26, 00", "27, 00"]);
  });
});
