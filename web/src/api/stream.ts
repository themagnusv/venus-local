import type { LiveEvent } from "./types";

/** `live`: messages arrive; `connecting`: first attempt; `down`: the server can't be reached right now. */
export type Connection = "connecting" | "live" | "down";

export interface StreamHandlers {
  event(e: LiveEvent): void;
  connection(c: Connection): void;
  /** After every (re)connect: values sent while the stream was gone (alerts) must be fetched again. */
  opened(): void;
  /** Whether this browser is still signed in; asked before reconnecting after an error. */
  signedIn(): Promise<boolean>;
}

interface Options {
  url?: string;
  /** No message (the server pings every 20 s) for this long: the connection is dead. */
  silenceMs?: number;
  /** Waits between attempts; the last one repeats. */
  retryMs?: number[];
  /** Failed attempts in a row before the server counts as unreachable (a blip shows nothing). */
  downAfter?: number;
  create?: (url: string) => EventSource;
  now?: () => number;
}

const TYPES = ["status", "online", "mode", "setting", "change", "alert", "ping"] as const;

/** Keeps `/api/v2/events` open; returns a function that closes it for good. */
export function openStream(handlers: StreamHandlers, options: Options = {}): () => void {
  const {
    url = "/api/v2/events",
    silenceMs = 45_000,
    retryMs = [1_000, 2_000, 5_000, 10_000, 30_000],
    downAfter = 2,
    create = (u) => new EventSource(u),
    now = Date.now,
  } = options;

  let source: EventSource | null = null;
  let failures = 0;
  let lastMessage = now();
  let state: Connection | null = null;
  let retry: ReturnType<typeof setTimeout> | undefined;
  let closed = false;

  const set = (next: Connection) => {
    if (next !== state) handlers.connection((state = next));
  };

  const failed = () => {
    source?.close();
    source = null;
    failures++;
    if (failures >= downAfter) set("down");
    const wait = retryMs[Math.min(failures - 1, retryMs.length - 1)] ?? 30_000;
    retry = setTimeout(async () => {
      if (closed) return;
      // A stream refused for a signed-out browser looks like any error; ask before trying again.
      if (!(await handlers.signedIn().catch(() => true))) return;
      connect();
    }, wait);
  };

  const connect = () => {
    if (closed) return;
    if (state === null) set("connecting");
    const es = create(url);
    source = es;
    lastMessage = now();
    es.onopen = () => {
      failures = 0;
      lastMessage = now();
      set("live");
      handlers.opened();
    };
    es.onerror = () => {
      if (source === es) failed();
    };
    for (const type of TYPES) {
      es.addEventListener(type, (message) => {
        lastMessage = now();
        if (type === "ping") return;
        try {
          handlers.event(JSON.parse((message as MessageEvent<string>).data) as LiveEvent);
        } catch {
          // A message the page doesn't understand is skipped, not fatal.
        }
      });
    }
  };

  const watchdog = setInterval(() => {
    if (source && now() - lastMessage > silenceMs) failed();
  }, 5_000);

  connect();
  return () => {
    closed = true;
    clearInterval(watchdog);
    clearTimeout(retry);
    source?.close();
  };
}
