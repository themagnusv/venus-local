import { useEffect, useMemo, useState, useSyncExternalStore } from "react";
import { api } from "../../api/http";
import type { EventRow, Incident } from "../../api/types";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";
import { merge } from "../Dashboard/events";
import { failureOf, type Failure } from "./incident";

/** Battery failures are their own list; as alerts they'd be told twice. */
const FAILURE_KINDS = new Set(["battery-incident", "BatteryFailure"]);

export interface EventsView {
  /** Null while loading. */
  failures: Failure[] | null;
  alerts: EventRow[] | null;
  failed: boolean;
}

/**
 * The battery's alerts (the newest 200, with live ones merged in) and the server's battery failures,
 * newest first; asked again after a reconnect, and the failures when a new one comes in live.
 */
export function useEvents(deviceId: string): EventsView {
  // Only what this list needs, so a battery's status every few seconds doesn't draw it again.
  const revision = useStoreValue(live, (l) => l.revision);
  const liveAlerts = useSyncExternalStore(live.subscribe, () => live.get().alerts);
  const [fetched, setFetched] = useState<EventRow[] | null>(null);
  const [incidents, setIncidents] = useState<Incident[] | null>(null);
  const [failed, setFailed] = useState(false);
  // The newest live failure (the store keeps 50 alerts, so a count could stand still).
  const lastFailure = liveAlerts.find((a) => a.kind === "BatteryFailure")?.at ?? null;

  useEffect(() => {
    let alive = true;
    api.events(deviceId, new Date(0), 200).then(
      (rows) => alive && setFetched(rows),
      () => alive && setFailed(true),
    );
    return () => {
      alive = false;
    };
  }, [deviceId, revision]);

  useEffect(() => {
    let alive = true;
    // Failures are a bonus: without them the alerts still show.
    api.incidents().then(
      (list) => alive && setIncidents(list),
      () => alive && setIncidents([]),
    );
    return () => {
      alive = false;
    };
  }, [revision, lastFailure]);

  const alerts = useMemo(
    () => (fetched ? merge(fetched, liveAlerts, deviceId, 0).filter((e) => !FAILURE_KINDS.has(e.kind)) : null),
    [fetched, liveAlerts, deviceId],
  );
  const failures = useMemo(() => incidents?.map(failureOf) ?? null, [incidents]);
  return { failures, alerts, failed: failed && !fetched };
}
