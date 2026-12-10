import { describe, expect, it } from "vitest";
import { ago, bytes, keepTime, clock, duration, energy, energyTick, percent, power, powerTick, seconds, share, signal, text, timeLeft } from ".";

describe("formats, as the app writes them", () => {
  it("power: W, then kW from 10 kW", () => {
    expect(text(power(2500))).toBe("2,500 W");
    expect(text(power(-160.4))).toBe("−160 W");
    expect(text(power(12_340))).toBe("12.3 kW");
    expect(text(power(-0))).toBe("0 W");
  });

  it("energy: Wh, kWh with two decimals, whole kWh from 100 kWh", () => {
    expect(text(energy(405))).toBe("405 Wh");
    expect(text(energy(4100))).toBe("4.10 kWh");
    expect(text(energy(123_456))).toBe("123 kWh");
  });

  it("time left in the app's words", () => {
    expect(timeLeft({ kind: "untilFull", minutes: 25 })).toBe("≈ 25 min until full");
    expect(timeLeft({ kind: "untilReserve", minutes: 220, reservePercent: 12 })).toBe("≈ 3 h 40 min until empty");
    expect(timeLeft({ kind: "untilReserve", minutes: 120, reservePercent: 12 })).toBe("≈ 2 h until empty");
    expect(timeLeft({ kind: "atReserve", reservePercent: 12 })).toBe("Empty");
    expect(timeLeft(null)).toBeNull();
    expect(duration(5)).toBe("5 min");
  });

  it("signal words at −60 / −70 / −80 dBm", () => {
    expect([signal(-55), signal(-65), signal(-75), signal(-85)]).toEqual(["Excellent", "Good", "Fair", "Poor"]);
  });

  it("percent and clock times in the server's zone", () => {
    expect(percent(79.6)).toBe("80%");
    expect(clock("2026-11-30T12:20:00Z", "Europe/Kyiv")).toBe("14:20");
  });

  it("labels axes plainly", () => {
    expect([powerTick(0), powerTick(2000), powerTick(-2000), powerTick(500), powerTick(-1500)]).toEqual(["0", "2 kW", "−2 kW", "500 W", "−1,500 W"]);
    expect([energyTick(3000), energyTick(500), energyTick(1250)]).toEqual(["3 kWh", "500 Wh", "1.25 kWh"]);
  });

  it("times since: just now, minutes, hours, then the date", () => {
    const now = Date.parse("2026-12-09T12:00:00Z");
    expect(ago("2026-12-09T11:59:30Z", "UTC", now)).toBe("just now");
    expect(ago("2026-12-09T11:56:00Z", "UTC", now)).toBe("4 min ago");
    expect(ago("2026-12-09T09:10:00Z", "UTC", now)).toBe("2 h ago");
    expect(ago("2026-11-30T02:14:00Z", "UTC", now)).toBe("30 Nov 02:14");
  });

  it("lengths, shares and sizes", () => {
    expect([seconds(40), seconds(300), seconds(4320)]).toEqual(["40 s", "5 min", "1 h 12 min"]);
    expect([share(0.9984), share(0.99993), share(1)]).toEqual(["99.8%", "99.9%", "100%"]);
    expect([bytes(820_000), bytes(4_200_000), bytes(42_000_000), bytes(1_234_000_000), bytes(9_960_000), bytes(999_600)]).toEqual(["820 kB", "4.2 MB", "42 MB", "1.2 GB", "10 MB", "1.0 MB"]);
  });

  it("how long raw logs are kept", () => {
    expect([keepTime(24), keepTime(72), keepTime(36)]).toEqual(["1 day", "3 days", "36 h"]);
  });
});
