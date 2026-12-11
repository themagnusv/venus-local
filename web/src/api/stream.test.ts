import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { openStream, type Connection } from "./stream";
import type { LiveEvent } from "./types";

class FakeSource {
  static all: FakeSource[] = [];
  onopen: (() => void) | null = null;
  onerror: (() => void) | null = null;
  closed = false;
  private listeners = new Map<string, ((m: { data: string }) => void)[]>();
  constructor(readonly url: string) {
    FakeSource.all.push(this);
  }
  addEventListener(type: string, l: (m: { data: string }) => void) {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), l]);
  }
  emit(type: string, data: unknown) {
    this.listeners.get(type)?.forEach((l) => l({ data: JSON.stringify(data) }));
  }
  close() {
    this.closed = true;
  }
}

describe("the live stream", () => {
  let connections: Connection[];
  let events: LiveEvent[];
  let opened: number;
  let signedIn: boolean;
  const handlers = () => ({
    event: (e: LiveEvent) => events.push(e),
    connection: (c: Connection) => connections.push(c),
    opened: () => opened++,
    signedIn: async () => signedIn,
  });
  const start = () =>
    openStream(handlers(), { create: (u) => new FakeSource(u) as unknown as EventSource, now: () => Date.now() });

  beforeEach(() => {
    vi.useFakeTimers();
    FakeSource.all = [];
    connections = [];
    events = [];
    opened = 0;
    signedIn = true;
  });
  afterEach(() => vi.useRealTimers());

  it("delivers events and tells when it is live", () => {
    start();
    const s = FakeSource.all[0]!;
    s.onopen!();
    s.emit("status", { type: "status", deviceId: "a", ts: "t", status: { ts: "t", soc: 80 } });
    s.emit("ping", {});
    expect(connections).toEqual(["connecting", "live"]);
    expect(events.map((e) => e.type)).toEqual(["status"]);
    expect(opened).toBe(1);
  });

  it("a blip shows nothing; repeated failures count as down; it comes back and refetches", async () => {
    start();
    FakeSource.all[0]!.onopen!();
    FakeSource.all[0]!.onerror!();
    expect(connections.at(-1)).toBe("live");
    await vi.advanceTimersByTimeAsync(1_000);
    FakeSource.all[1]!.onerror!();
    expect(connections.at(-1)).toBe("down");
    await vi.advanceTimersByTimeAsync(2_000);
    FakeSource.all[2]!.onopen!();
    expect(connections.at(-1)).toBe("live");
    expect(opened).toBe(2);
  });

  it("silence longer than the heartbeat means a dead connection", async () => {
    start();
    FakeSource.all[0]!.onopen!();
    await vi.advanceTimersByTimeAsync(52_000);
    expect(FakeSource.all[0]!.closed).toBe(true);
    expect(FakeSource.all.length).toBeGreaterThan(1);
  });

  it("stops trying once the browser is signed out", async () => {
    start();
    signedIn = false;
    FakeSource.all[0]!.onerror!();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(FakeSource.all.length).toBe(1);
  });
});
