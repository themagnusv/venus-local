import { describe, expect, it } from "vitest";
import { bands, chargeAt, markers, powerScale, runs, trend, type Point } from "./chart";

const t0 = Date.parse("2026-11-30T00:00:00Z");
const m = 60_000;
const pts = (socs: number[], step = 15 * m): Point[] => socs.map((soc, i) => ({ t: t0 + i * step, soc }));

describe("the charge chart", () => {
  it("colours the curve by what the battery did", () => {
    expect([trend(50, 60), trend(60, 50), trend(50, 50.2)]).toEqual(["up", "down", "flat"]);
    const r = runs(pts([100, 100, 90, 80, 80, 90]), 15 * m);
    expect(r.map((x) => x.trend)).toEqual(["flat", "down", "flat", "up"]);
    expect(r[1]!.points.map((p) => p.soc)).toEqual([100, 90, 80]);
  });

  it("never draws across missing data", () => {
    const p = [...pts([50, 50]), { t: t0 + 3 * 60 * m, soc: 60 }, { t: t0 + 3 * 60 * m + 15 * m, soc: 70 }];
    const r = runs(p, 15 * m);
    expect(r.length).toBe(2);
    expect(r[1]!.points[0]!.soc).toBe(60);
  });

  it("draws outages, open when still running or when the end is unknown", () => {
    const f = { from: t0, to: t0 + 24 * 60 * m, width: 1000 };
    const now = f.to;
    const b = bands(
      [
        { from: "2026-11-30T02:10:00Z", to: "2026-11-30T05:40:00Z", toKnown: true },
        { from: "2026-11-30T11:30:00Z", toKnown: true },
        { from: "2026-11-29T22:00:00Z", to: "2026-11-29T23:00:00Z", toKnown: false },
        { from: "2026-11-30T20:00:00Z", to: "2026-11-30T21:00:00Z", toKnown: false },
      ],
      f,
      now,
    );
    expect(b[0]!.x1).toBeCloseTo((130 / 1440) * 1000);
    expect(b[0]!.running).toBe(false);
    expect(b[1]!.running).toBe(true);
    expect(b[1]!.x2).toBe(1000);
    expect(b.length).toBe(3); // the one before the frame has nothing to draw
    expect(b[2]!.openEnd).toBe(true);
  });

  it("puts event markers on the curve", () => {
    const p = pts([100, 80]);
    expect(chargeAt(p, t0 + 7.5 * m)).toBe(90);
    expect(chargeAt(p, t0 - m)).toBeNull();
    const f = { from: t0, to: t0 + 15 * m, width: 150 };
    const ev = { id: 1, ts: new Date(t0 + 5 * m).toISOString(), kind: "LowBattery", severity: "warning" as const, title: "", message: "" };
    expect(markers([ev], p, f)[0]).toMatchObject({ x: 50 });
  });

  it("keeps the power axis round", () => {
    expect(powerScale([160, 2500]).max).toBe(3000);
    expect(powerScale([160, 2500]).ticks).toEqual([0, 1000, 2000, 3000]);
    expect(powerScale([-800, 300])).toEqual({ min: -1000, max: 1000, ticks: [-1000, 0, 1000] });
  });

});
