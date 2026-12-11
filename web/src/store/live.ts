import { api, onDeviceGone } from "../api/http";
import { openStream, type Connection } from "../api/stream";
import type { Alert, Device, LiveEvent, Setting } from "../api/types";
import { checkSession, session } from "./session";
import { createStore } from "./store";

/**
 * The batteries as they are now: the device list with live status, how the connection to the server
 * stands, the server's time zone, each battery's settings once asked for, and alerts that came in live.
 * [revision] grows with every (re)connect: whatever a page fetched before may have missed something.
 */
export interface Live {
  phase: "loading" | "ready" | "unreachable";
  devices: Device[];
  connection: Connection;
  zone: string;
  settings: Record<string, Setting[]>;
  alerts: Alert[];
  revision: number;
}

const initial: Live = {
  phase: "loading",
  devices: [],
  connection: "connecting",
  zone: Intl.DateTimeFormat().resolvedOptions().timeZone,
  settings: {},
  alerts: [],
  revision: 0,
};

export const live = createStore<Live>(initial);

const changed = new Set<(e: LiveEvent) => void>();

/** Every finished change of any battery, made here or elsewhere (the app, another browser). */
export function onChange(listener: (e: LiveEvent) => void): () => void {
  changed.add(listener);
  return () => changed.delete(listener);
}

function update(id: string | null, change: (d: Device) => Device) {
  live.set((s) => ({ ...s, devices: s.devices.map((d) => (d.id === id ? change(d) : d)) }));
}

function apply(e: LiveEvent) {
  switch (e.type) {
    case "status":
      if (e.status) update(e.deviceId, (d) => ({ ...d, status: e.status }));
      break;
    case "online":
      if (e.online !== undefined) update(e.deviceId, (d) => ({ ...d, online: e.online! }));
      break;
    case "mode":
      if (e.mode) update(e.deviceId, (d) => (d.status ? { ...d, status: { ...d.status, mode: e.mode } } : d));
      break;
    case "setting": {
      const setting = e.setting;
      if (!setting || !e.deviceId) break;
      const id = e.deviceId;
      live.set((s) => {
        const list = s.settings[id];
        if (!list) return s;
        return { ...s, settings: { ...s.settings, [id]: list.map((x) => (x.id === setting.id ? setting : x)) } };
      });
      break;
    }
    case "alert":
      if (e.alert) live.set((s) => ({ ...s, alerts: [e.alert!, ...s.alerts].slice(0, 50) }));
      break;
    case "change":
      changed.forEach((l) => l(e));
      break;
  }
}

async function load() {
  try {
    const [health, devices] = await Promise.all([api.health(), api.devices()]);
    live.set((s) => ({ ...s, phase: "ready", zone: health.zone, devices }));
  } catch {
    live.set((s) => ({ ...s, phase: s.devices.length ? "ready" : "unreachable" }));
  }
}

/** A battery removed here: gone from the page at once, whatever the next listing takes. */
export function forgetDevice(id: string): void {
  live.set((s) => ({
    ...s,
    devices: s.devices.filter((d) => d.id !== id),
    settings: Object.fromEntries(Object.entries(s.settings).filter(([key]) => key !== id)),
  }));
}

/** Asks for the device list again (a battery may have appeared). */
export function reloadDevices(): Promise<void> {
  return load();
}

export async function loadSettings(id: string): Promise<void> {
  const settings = await api.settings(id).catch(() => null);
  if (settings) live.set((s) => ({ ...s, settings: { ...s.settings, [id]: settings } }));
}

/** Starts loading and listening; returns the stop. Called once the browser is signed in. */
export function startLive(): () => void {
  void load();
  let opens = 0;
  return openStream({
    event: apply,
    connection: (connection) => live.set((s) => ({ ...s, connection })),
    opened: () => {
      // The first open needs no refetch; every later one does (and the device list may have changed).
      if (opens++ === 0) return;
      void load();
      live.set((s) => ({ ...s, revision: s.revision + 1, alerts: [] }));
    },
    signedIn: async () => {
      await checkSession();
      return session.get().phase === "in";
    },
  });
}

// A battery removed elsewhere (another tab, the app): the next call about it answers 404; list again.
onDeviceGone(() => void load());
