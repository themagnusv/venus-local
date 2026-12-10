import { describe, expect, it } from "vitest";
import type { Alert, EventRow } from "../../api/types";
import { eventText, merge } from "./events";

const row = (kind: string, ts: string, params?: Record<string, string>): EventRow => ({ id: 1, deviceId: "a", ts, kind, severity: "info", title: `${kind} title`, message: "", params });

describe("events on the dashboard", () => {
  it("are written from their values, or by their kind alone (never the server's English)", () => {
    expect(eventText(row("LowBattery", "2026-11-30T02:35:00Z", { name: "Garage", soc: "20" }))).toBe("Garage is low · 20%");
    expect(eventText(row("GridLost", "2026-11-30T02:10:00Z", { name: "Garage" }))).toBe("Grid power lost");
    // Stored before the server sent values: it sends an empty map.
    expect(eventText(row("LowBattery", "2026-11-30T02:35:00Z", {}))).toBe("Low battery");
    expect(eventText(row("battery-incident", "2026-11-30T02:10:00Z"))).toBe("Battery failure");
    expect(eventText({ ...row("battery-incident", "2026-11-30T02:10:00Z"), title: "Battery restarted" })).toBe("Battery restarted");
    expect(eventText(row("SomethingNew", "2026-11-30T02:10:00Z", { name: "Garage" }))).toBe("Event");
    expect(eventText(row("LowBattery", "2026-11-30T02:35:00Z"))).toBe("Low battery");
  });

  it("merge live alerts in once, newest first, for this battery only", () => {
    const fetched = [row("GridLost", "2026-11-30T11:30:00Z", {})];
    const alerts: Alert[] = [
      { deviceId: "a", kind: "GridBack", severity: "info", title: "", message: "", at: "2026-11-30T13:20:00Z", params: {} },
      { deviceId: "a", kind: "GridLost", severity: "info", title: "", message: "", at: "2026-11-30T11:30:00Z" },
      { deviceId: "b", kind: "Offline", severity: "warning", title: "", message: "", at: "2026-11-30T14:02:00Z" },
    ];
    const merged = merge(fetched, alerts, "a", Date.parse("2026-11-30T00:00:00Z"));
    expect(merged.map((e) => e.kind)).toEqual(["GridBack", "GridLost"]);
  });
});
