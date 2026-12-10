import { describe, expect, it } from "vitest";
import type { Setting } from "../../api/types";
import { shown } from "../../ui/setting";
import { layout, titleOf } from "./layout";

const s = (id: string, over: Partial<Setting> = {}): Setting => ({ id, kind: "toggle", value: true, readable: true, ...over });

describe("the settings as the app lays them out", () => {
  it("puts each setting in its card, in the app's order", () => {
    const l = layout([s("LedLight"), s("PowerClass", { kind: "choice" }), s("BackupPower"), s("UpsChargePower", { kind: "number" }), s("Mystery", { title: "Mystery switch" }), s("MaxChargePower", { kind: "number" })]);
    expect(l.main.map((x) => x.id)).toEqual(["BackupPower", "LedLight"]);
    expect(l.gridLimit.map((x) => x.id)).toEqual(["MaxChargePower", "PowerClass"]);
    expect(l.advanced).toEqual([]);
    expect(l.other.map((x) => x.id)).toEqual(["Mystery"]);
  });

  it("shows the grid draw limit only while peak shaving is on", () => {
    expect(layout([s("PeakShaving", { value: false }), s("PeakShavingLimit", { kind: "number" })]).advanced.map((x) => x.id)).toEqual(["PeakShaving"]);
    expect(layout([s("PeakShaving"), s("PeakShavingLimit", { kind: "number" })]).advanced.map((x) => x.id)).toEqual(["PeakShaving", "PeakShavingLimit"]);
  });

  it("names and writes values as the app does", () => {
    expect(titleOf(s("DepthOfDischarge"))).toBe("Usable capacity");
    expect(titleOf(s("Mystery", { title: "Mystery switch" }))).toBe("Mystery switch");
    expect(shown(s("MaxChargePower", { unit: "W" }), 2500)).toBe("2,500 W");
    expect(shown(s("DepthOfDischarge", { unit: "%" }), 88)).toBe("88%");
    expect(shown(s("LedLight"), false)).toBe("Off");
    expect(shown(s("LocalApiPort"), 30000)).toBe("30000");
  });
});
