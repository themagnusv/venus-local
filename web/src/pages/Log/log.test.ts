import { describe as group, expect, it } from "vitest";
import { describe, filter, merge, type Source } from "./log";

const line = (seq: number, source: string, text: string, ts = `2026-12-09T12:00:${String(seq % 60).padStart(2, "0")}Z`) => ({ seq, ts, source, text });

group("live log lines", () => {
  it("MQTT lines read as the payload with a direction", () => {
    expect(describe(line(1, "mqtt", "mqtt   marstek_energy/VNSE3-0/App/abc/ctrl cd=01"))).toMatchObject({ source: "mqtt", direction: "to", text: "cd=01" });
    expect(describe(line(2, "mqtt", "mqtt   marstek_energy/VNSE3-0/device/abc/ctrl cd=1,soc=76"))).toMatchObject({ direction: "from", text: "cd=1,soc=76" });
    const other = describe(line(3, "mqtt", "mqtt   recording all topics on tcp://x:1883"));
    expect([other.direction, other.text]).toEqual([undefined, "recording all topics on tcp://x:1883"]);
  });

  it("sources: http is the cloud, the rest the server's (without its hub: prefix)", () => {
    expect(describe(line(1, "http", "http TIME /x")).source).toBe("cloud");
    expect(describe(line(2, "hub", "hub: found Garage"))).toMatchObject({ source: "server", text: "found Garage" });
    expect(describe(line(3, "other", "listening")).source).toBe("server");
  });

  it("merges without repeats, keeps the newest, and takes a restarted server's lines", () => {
    let lines = merge([], [line(1, "hub", "a"), line(2, "hub", "b")]);
    lines = merge(lines, [line(2, "hub", "b"), line(3, "hub", "c")]);
    expect(lines.map((l) => l.text)).toEqual(["a", "b", "c"]);
    lines = merge(lines, [line(1, "hub", "after restart", "2026-12-09T13:00:00Z")], 3);
    expect(lines.map((l) => l.text)).toEqual(["b", "c", "after restart"]);
  });

  it("filters by source and text, any case", () => {
    const lines = merge([], [line(1, "mqtt", "mqtt   a/b/App/c/ctrl cd=01"), line(2, "http", "http TIME /x"), line(3, "hub", "hub: found Garage")]);
    expect(filter(lines, new Set<Source>(["mqtt", "server"]), "").length).toBe(2);
    expect(filter(lines, new Set<Source>(["mqtt", "cloud", "server"]), "garage").map((l) => l.text)).toEqual(["found Garage"]);
    expect(filter(lines, new Set<Source>(["mqtt", "cloud", "server"]), "CD=01").length).toBe(1);
  });
});
