import { HttpError, type Applied } from "../api/http";
import type { LiveEvent } from "../api/types";
import { onChange } from "./live";

/** How long a change the server is still applying is waited for before it counts as failed. */
const WAIT_MS = 3 * 60_000;

/** Taken; refused by the battery or the server (409: the app's "didn't accept"); or failed otherwise. */
export type Outcome = "ok" | "refused" | "failed";
/** A change that didn't go through. */
export type Failure = Exclude<Outcome, "ok">;

type Waiter = { deviceId: string; subject: string; event: (ok: boolean) => void };
const waiting = new Set<Waiter>();

/**
 * A finished change on the stream ends the wait for the same battery and subject. The server gives
 * changes no id, so another client's change to the same subject, queued just before ours, ends it too.
 */
export function changeFinished(e: LiveEvent): void {
  for (const w of waiting) {
    if (w.deviceId === e.deviceId && w.subject === e.subject) w.event(e.ok === true);
  }
}
onChange(changeFinished);

/**
 * Sends a change and resolves with how it ended. The server's reply decides when it has one (200
 * taken; 409 refused; another error failed); a 202 means still being applied, and then the `change`
 * event for [subject] (`mode`, `setting:<id>`, `rule:<slot>`) decides. The event can come before the
 * reply, so it is kept until the reply says it's needed.
 */
export async function applyChange(deviceId: string, subject: string, send: () => Promise<Applied>, waitMs = WAIT_MS): Promise<Outcome> {
  let replied: Applied | null = null;
  let heard: boolean | null = null;
  let finish: (o: Outcome) => void = () => undefined;
  const waiter: Waiter = {
    deviceId,
    subject,
    event: (ok) => {
      heard = ok;
      if (replied === "running") finish(ok ? "ok" : "failed");
    },
  };
  // Listening before sending: the event may come before the reply.
  waiting.add(waiter);
  const outcome = new Promise<Outcome>((resolve) => {
    const timer = setTimeout(() => finish("failed"), waitMs);
    finish = (o) => {
      clearTimeout(timer);
      waiting.delete(waiter);
      resolve(o);
    };
  });
  try {
    replied = await send();
    if (replied === "done") finish("ok");
    else if (heard !== null) finish(heard ? "ok" : "failed");
  } catch (e) {
    finish(e instanceof HttpError && e.status === 409 ? "refused" : "failed");
  }
  return outcome;
}
