import { describe, expect, it } from "vitest";
import { cell, limits, pack, summary } from "./cells";
import { atLatest, shift, slots, title, today } from "./energy";
import { autoTicks, moment } from "../../ui/charts/zoom";

describe("energy periods", () => {
  it("steps like the app, never past the month's end", () => {
    expect(shift("day", "2026-03-01", -1)).toBe("2026-02-28");
    expect(shift("month", "2026-03-31", -1)).toBe("2026-02-28");
    expect(shift("year", "2024-02-29", 1)).toBe("2025-02-28");
    expect(shift("total", "2026-03-31", 1)).toBe("2026-03-31");
  });

  it("stops at today", () => {
    expect(atLatest("day", "2026-12-08", "2026-12-08")).toBe(true);
    expect(atLatest("day", "2026-12-07", "2026-12-08")).toBe(false);
    expect(atLatest("month", "2026-11-30", "2026-12-08")).toBe(false);
    expect(atLatest("year", "2026-01-01", "2026-12-08")).toBe(true);
  });

  it("names the period", () => {
    expect(title("day", "2026-12-08")).toBe("8 December 2026");
    expect(title("month", "2026-12-08")).toBe("December 2026");
    expect(title("year", "2026-12-08")).toBe("2026");
    expect(today("Europe/Kyiv", Date.UTC(2026, 11, 7, 23, 30))).toBe("2026-12-08");
  });

  it("lays buckets on the full calendar in the server's zone", () => {
    // 21:00 UTC is midnight in Kyiv: the first hour of the 8th there.
    const buckets = [{ start: "2026-12-07T22:00:00Z", gridInWh: 500, gridOutWh: 0, backupWh: 40 }, { start: "2026-12-08T09:00:00Z", gridInWh: 0, gridOutWh: 300, backupWh: 100 }];
    const day = slots("day", "2026-12-08", buckets, "Europe/Kyiv");
    expect(day).toHaveLength(24);
    expect(day[0]).toMatchObject({ label: "00:00", title: "00:00–01:00", up: 500, down: 40 });
    expect(day[11]).toMatchObject({ up: 0, down: 400 });
    expect(slots("month", "2026-02-10", [], "Europe/Kyiv")).toHaveLength(28);
    expect(slots("year", "2026-02-10", buckets, "Europe/Kyiv")[11]).toMatchObject({ label: "Dec", up: 500, down: 440 });
    expect(slots("total", "2026-02-10", buckets, "Europe/Kyiv")).toEqual([{ label: "2026", title: "2026", up: 500, down: 440 }]);
  });
});

describe("cell balance as the app", () => {
  it("widens the limits near full, empty or under heavy current", () => {
    expect(limits(50, 2)).toEqual({ watch: 100, off: 200, edge: false });
    expect(limits(97, 2).edge).toBe(true);
    expect(limits(50, -12).edge).toBe(true);
    expect(limits(undefined, 0).edge).toBe(true);
  });

  it("judges the pack and each cell", () => {
    const mid = limits(50, 0);
    expect([pack(40, mid), pack(120, mid), pack(250, mid)]).toEqual(["good", "watch", "off"]);
    expect([cell(-30, mid), cell(60, mid), cell(-110, mid)]).toEqual(["good", "watch", "off"]);
    expect(summary([3300, 3310, 3290, 3305])).toMatchObject({ max: 3310, maxAt: 2, min: 3290, minAt: 3, spread: 20, average: 3301.25 });
  });
});

describe("history time labels", () => {
  it("label round moments in the server's zone, none at the edges", () => {
    const to = Date.UTC(2026, 11, 8, 10, 20);
    const day = autoTicks({ from: to - 24 * 3_600_000, to }, "Europe/Kyiv").map((t) => t.label);
    // 12:00 is 20 minutes from the right edge: dropped.
    expect(day).toEqual(["18:00", "00:00", "06:00"]);
    expect(moment({ from: to - 3_600_000, to }, to, "Europe/Kyiv")).toBe("12:20");
    expect(moment({ from: to - 7 * 24 * 3_600_000, to }, to, "Europe/Kyiv")).toBe("Tue 8 Dec, 12:20");
  });
});
