import { describe, expect, it } from "vitest";
import type { Rule, Schedule } from "../../api/types";
import { clampPower, daysText, freeSlot, newRule, nowIn, ruleError, rulesOn, weekDates, whatText } from "./schedule";

const schedule: Schedule = { rules: [], maxRules: 3, chargePowerW: { min: 100, max: 2500 }, dischargePowerW: { min: 100, max: 800 }, powerStepW: 50 };
const rule = (over: Partial<Rule>): Rule => ({ slot: 0, start: "01:00", end: "06:00", days: ["MONDAY"], action: "Charge", powerW: 2500, enabled: true, ...over });

describe("the schedule in words", () => {
  it("names days as the app does", () => {
    expect(daysText(["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"])).toBe("Every day");
    expect(daysText(["FRIDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY"])).toBe("Weekdays");
    expect(daysText(["SUNDAY", "SATURDAY"])).toBe("Weekends");
    expect(daysText(["FRIDAY", "MONDAY"])).toBe("Mon, Fri");
  });

  it("says what a rule does, without power for Automatic", () => {
    expect(whatText(rule({}))).toBe("Charge · 2,500 W");
    expect(whatText(rule({ action: "SelfConsumption", powerW: 0 }))).toBe("Automatic");
  });
});

describe("editing rules", () => {
  it("keeps power within the action's range and step", () => {
    expect(clampPower(3000, schedule.dischargePowerW, 50)).toBe(800);
    expect(clampPower(20, schedule.chargePowerW, 50)).toBe(100);
    expect(clampPower(1234, schedule.chargePowerW, 50)).toBe(1250);
  });

  it("starts a new rule like the app, in the first free slot", () => {
    expect(freeSlot([rule({ slot: 0 }), rule({ slot: 2 })], 3)).toBe(1);
    expect(freeSlot([rule({ slot: 0 }), rule({ slot: 1 }), rule({ slot: 2 })], 3)).toBeNull();
    expect(newRule(1, schedule)).toMatchObject({ slot: 1, start: "00:00", end: "06:00", action: "Charge", powerW: 800, enabled: true });
  });

  it("refuses an end before the start and no days", () => {
    expect(ruleError(rule({ start: "22:00", end: "06:00" }))).toBe("time");
    expect(ruleError(rule({ days: [] }))).toBe("days");
    expect(ruleError(rule({}))).toBeNull();
  });

  it("lays a day's rules out by start", () => {
    const day = rulesOn([rule({ slot: 1, start: "17:00", end: "21:00" }), rule({ slot: 2, days: ["TUESDAY"] }), rule({ slot: 3 })], "MONDAY");
    expect(day.map((r) => [r.slot, r.from, r.to])).toEqual([[3, 60, 360], [1, 1020, 1260]]);
  });

  it("reads the time on the server's clock", () => {
    // 2026-12-07 was a Monday; 13:20 UTC is 15:20 in Kyiv.
    expect(nowIn("Europe/Kyiv", Date.UTC(2026, 11, 7, 13, 20))).toEqual({ day: "MONDAY", minute: 15 * 60 + 20 });
  });

  it("dates the week from Monday on the server's calendar", () => {
    // Sunday 2026-12-06 23:30 in Kyiv is 21:30 UTC.
    const dates = weekDates("Europe/Kyiv", Date.UTC(2026, 11, 6, 21, 30));
    expect([dates[0], dates[6]]).toEqual(["30 Nov", "6 Dec"]);
  });
});
