import { useEffect, useMemo, useState } from "react";
import { api } from "../../api/http";
import type { Energy, EventRow, Outage, SamplePoint } from "../../api/types";
import { day } from "../../format";
import { live, loadSettings } from "../../store/live";
import { useStore } from "../../store/store";
import { useLoadSpan } from "../../ui/charts/Zoom";
import { merge } from "./events";

/** What the chart has loaded: the stretch shown with a margin on each side (it scrolls into it at once). */
export interface History {
  from: number;
  to: number;
  samples: SamplePoint[];
  outages: Outage[];
  events: EventRow[];
}

const FIVE_MINUTES = 5 * 60_000;

/** Readings per stretch shown: a dot every few pixels on a wide screen. */
const POINTS = 150;
/** The events card lists the newest of these days, wherever the chart is scrolled. */
const CARD_DAYS = 7;

/**
 * One battery's dashboard data: the chart's stretch (its zoom, with a margin) with its samples, outages
 * and events, the newest events for the card, today's energy and the settings the mode card shows.
 * Fetched again after every reconnect (missed alerts aren't replayed), every 5 minutes, when the day
 * changes in the server's zone and when the chart's stretch needs more; the previous data stays on
 * screen meanwhile. The page keys this by battery, so a new one starts empty.
 */
export function useDashboard(deviceId: string) {
  const { revision, alerts, settings, zone } = useStore(live);
  const span = useLoadSpan();
  const [history, setHistory] = useState<History | null>(null);
  const [recent, setRecent] = useState<EventRow[] | null>(null);
  const [today, setToday] = useState<Energy | null>(null);
  const [tick, setTick] = useState(0);

  useEffect(() => {
    let lastDay = day(Date.now(), zone);
    const every = setInterval(() => {
      const now = day(Date.now(), zone);
      if (now !== lastDay) {
        lastDay = now;
        setTick((n) => n + 1);
      }
    }, 60_000);
    const refresh = setInterval(() => setTick((n) => n + 1), FIVE_MINUTES);
    return () => (clearInterval(every), clearInterval(refresh));
  }, [zone]);

  useEffect(() => {
    if (!span) return;
    let current = true;
    const { from, to } = span;
    Promise.all([
      api.samples(deviceId, new Date(from), new Date(to), POINTS * 3),
      api.outages(deviceId, new Date(from), new Date(to)),
      api.events(deviceId, new Date(from), 500),
    ])
      .then(([samples, outages, events]) => current && setHistory({ from, to, samples, outages, events }))
      // Whatever didn't come keeps the previous picture: an empty list would claim no outages or events.
      .catch(() => undefined);
    return () => {
      current = false;
    };
  }, [deviceId, span?.from, span?.to, revision, tick]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    let current = true;
    api.events(deviceId, new Date(Date.now() - CARD_DAYS * 24 * 3_600_000), 50).then((e) => current && setRecent(e)).catch(() => undefined);
    return () => {
      current = false;
    };
  }, [deviceId, revision, tick]);

  useEffect(() => {
    let current = true;
    api.energyToday(deviceId).then((e) => current && setToday(e)).catch(() => undefined);
    return () => {
      current = false;
    };
  }, [deviceId, revision, tick]);

  useEffect(() => void loadSettings(deviceId), [deviceId, revision]);

  // The chart's events (its stretch) and the card's newest, each with the live alerts that came since.
  const events = useMemo(() => (history ? merge(history.events, alerts, deviceId, history.from) : []), [history, alerts, deviceId]);
  const newest = useMemo(() => (recent ? merge(recent, alerts, deviceId, Date.now() - CARD_DAYS * 24 * 3_600_000) : null), [recent, alerts, deviceId]);

  return { history, events, newest, points: POINTS, today, settings: settings[deviceId] ?? null, zone };
}
