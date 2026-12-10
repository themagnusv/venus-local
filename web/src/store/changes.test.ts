import { afterEach, describe, expect, it, vi } from "vitest";
import { HttpError } from "../api/http";
import { applyChange, changeFinished } from "./changes";

const event = (subject: string, ok: boolean, deviceId = "a") => ({ type: "change" as const, deviceId, ts: "", subject, ok });

describe("applying a change", () => {
  afterEach(() => vi.useRealTimers());

  it("is done when the server says so at once", async () => {
    expect(await applyChange("a", "mode", () => Promise.resolve("done"))).toBe("ok");
  });

  it("tells a refusal (409) from a failure", async () => {
    expect(await applyChange("a", "mode", () => Promise.reject(new HttpError(409, "rejected")))).toBe("refused");
    expect(await applyChange("a", "mode", () => Promise.reject(new HttpError(502, "no answer")))).toBe("failed");
  });

  it("waits for its own change event when the server is still applying", async () => {
    const result = applyChange("a", "rule:2", () => Promise.resolve("running"));
    changeFinished(event("rule:3", true));
    changeFinished(event("rule:2", true, "b"));
    changeFinished(event("rule:2", false));
    expect(await result).toBe("failed");
  });

  it("gives up after the wait", async () => {
    vi.useFakeTimers();
    const result = applyChange("a", "mode", () => Promise.resolve("running"), 1000);
    await vi.advanceTimersByTimeAsync(1001);
    expect(await result).toBe("failed");
  });

  it("lets the reply decide when the event comes first", async () => {
    let refuse: (e: unknown) => void = () => undefined;
    const result = applyChange("a", "rule:1", () => new Promise((_, reject) => (refuse = reject)));
    changeFinished(event("rule:1", false));
    refuse(new HttpError(409, "rejected"));
    expect(await result).toBe("refused");
  });

  it("takes an event heard before a still-applying reply", async () => {
    let reply: (a: "running") => void = () => undefined;
    const result = applyChange("a", "mode", () => new Promise((resolve) => (reply = resolve)));
    changeFinished(event("mode", true));
    reply("running");
    expect(await result).toBe("ok");
  });
});
