import { describe, expect, it } from "vitest";
import { failureOf } from "./incident";

describe("battery failures", () => {
  it("take their time from the id and whether the battery restarted from the summary", () => {
    const restarted = failureOf({ id: "2026-11-14T10-00-00", summary: "# Battery incident 2026-11-14T10:00:00Z\n\n**Restarted:** yes (asked for the time at 10:02)\n" });
    expect(restarted).toMatchObject({ at: "2026-11-14T10:00:00Z", restarted: true });
    const stopped = failureOf({ id: "2026-11-20T08-30-15", summary: "**Restarted:** no startup time request seen\n" });
    expect(stopped).toMatchObject({ at: "2026-11-20T08:30:15Z", restarted: false });
  });
});
