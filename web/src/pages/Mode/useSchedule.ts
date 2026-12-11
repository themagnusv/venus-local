import { useCallback, useEffect, useState } from "react";
import { api, HttpError } from "../../api/http";
import type { Schedule } from "../../api/types";
import { live, onChange } from "../../store/live";
import { useStore } from "../../store/store";

/** Asked again this often while the rules couldn't be had (the server hasn't got them yet, or no answer). */
const RETRY_MS = 15_000;

/**
 * One battery's Manual rules, while [active] (Manual is its mode and it answers). Fetched when that
 * starts, after every reconnect and whenever a rule change of this battery ends, here or elsewhere
 * (the app, another browser). Null until the first answer; [failed] while asking doesn't work (the
 * page offers reload), asked again every 15 s when it may work later; a failed fetch keeps what was there.
 */
export function useSchedule(deviceId: string, active: boolean) {
  const { revision } = useStore(live);
  const [schedule, setSchedule] = useState<Schedule | null>(null);
  const [failed, setFailed] = useState(false);
  const [retry, setRetry] = useState(false);
  const [asked, setAsked] = useState(0);
  const reload = useCallback(() => setAsked((n) => n + 1), []);

  useEffect(() => {
    if (!active) return;
    let current = true;
    api
      .schedule(deviceId)
      .then((s) => current && (setSchedule(s), setFailed(false), setRetry(false)))
      .catch((e: unknown) => {
        if (!current) return;
        setFailed(true);
        // Asked again by itself only when it may work later: rules not there yet (503) or no answer.
        setRetry(!(e instanceof HttpError) || e.status >= 502);
      });
    return () => {
      current = false;
    };
  }, [deviceId, active, revision, asked]);

  useEffect(() => {
    if (!active || !retry) return;
    const again = setTimeout(reload, RETRY_MS);
    return () => clearTimeout(again);
  }, [active, retry, asked, reload]);

  useEffect(() => onChange((e) => e.deviceId === deviceId && e.subject?.startsWith("rule:") && reload()), [deviceId, reload]);

  return { schedule, failed, reload };
}
