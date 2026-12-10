import { useEffect, useMemo, useState } from "react";
import { api } from "../../api/http";
import type { BmsReading, Energy, Period, SamplePoint } from "../../api/types";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";
import { useLoadSpan, useZoom } from "../../ui/charts/Zoom";
import type { Day } from "./energy";

/** History that includes now is asked again this often. */
const REFRESH_MS = 5 * 60_000;

/** A number that grows every 5 minutes, so data ending now is fetched again. */
function useTick(active: boolean) {
  const [tick, setTick] = useState(0);
  useEffect(() => {
    if (!active) return;
    const every = setInterval(() => setTick((n) => n + 1), REFRESH_MS);
    return () => clearInterval(every);
  }, [active]);
  return tick;
}

export interface EnergyView {
  period: Period;
  date: Day;
  energy: Energy;
  /** The day's charge and power (Day only). */
  samples: SamplePoint[] | null;
}

/**
 * The energy of the period holding [date], and for a day its charge and power too. The previous
 * period stays on screen until the new one is there; [failed] when asking didn't work and there is
 * nothing to show (a failed refresh keeps the last answer, as the app). [holdsToday]: the period holds
 * today, so it is asked again every 5 minutes.
 */
export function useEnergy(deviceId: string, period: Period, date: Day, holdsToday: boolean) {
  // Only a reconnect asks again; live status updates don't touch history.
  const revision = useStoreValue(live, (s) => s.revision);
  const tick = useTick(holdsToday);
  const [view, setView] = useState<EnergyView | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let current = true;
    api
      .energy(deviceId, period, date)
      .then(async (energy) => {
        // The day's charts are extra: without them the energy still shows.
        const samples = period === "day" ? await api.samples(deviceId, new Date(energy.from), new Date(energy.to), 288).catch(() => null) : null;
        if (!current) return;
        setView({ period, date, energy, samples });
        setFailed(false);
      })
      .catch(() => current && setFailed(true));
    return () => {
      current = false;
    };
  }, [deviceId, period, date, revision, tick]);

  return { view, failed };
}

export interface HistoryView {
  /** The stretch shown. */
  from: number;
  to: number;
  /** Everything loaded (the view and its margins): what the charts draw. */
  samples: SamplePoint[];
  /** The samples inside the view: what the figures describe. */
  visible: SamplePoint[];
  bms: BmsReading[] | null;
  latest: BmsReading | null;
}

/**
 * The history of the stretch the charts around show (their zoom), with a margin to scroll into: the
 * samples (and the BMS history and newest reading when [withBms]), [points] per shown stretch. Loaded
 * anew when the view leaves the margin or is zoomed far, after a reconnect and every 5 minutes; the
 * previous data stays on screen meanwhile. [visible]: the samples inside the view, for the figures.
 */
export function useHistory(deviceId: string, withBms: boolean, points = 300) {
  const revision = useStoreValue(live, (s) => s.revision);
  const tick = useTick(true);
  const zoom = useZoom();
  const span = useLoadSpan();
  const [loaded, setLoaded] = useState<{ samples: SamplePoint[]; bms: BmsReading[] | null; latest: BmsReading | null } | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (!span) return;
    let current = true;
    const from = new Date(span.from);
    const to = new Date(span.to);
    Promise.all([
      api.samples(deviceId, from, to, points * 3),
      // The BMS is optional: a battery without readings yet still has its other history.
      withBms ? api.bms(deviceId, from, to, Math.min(points * 3, 900)).catch(() => null) : Promise.resolve(null),
      withBms ? api.bmsLatest(deviceId).catch(() => null) : Promise.resolve(null),
    ])
      .then(([samples, bms, latest]) => current && (setLoaded({ samples, bms, latest }), setFailed(false)))
      .catch(() => current && setFailed(true));
    return () => {
      current = false;
    };
  }, [deviceId, withBms, points, span?.from, span?.to, revision, tick]); // eslint-disable-line react-hooks/exhaustive-deps

  const from = zoom?.view.from ?? 0;
  const to = zoom?.view.to ?? 0;
  const view = useMemo<HistoryView | null>(() => {
    if (!loaded) return null;
    const visible = loaded.samples.filter((s) => {
      const t = Date.parse(s.ts);
      return t >= from && t <= to;
    });
    return { from, to, samples: loaded.samples, visible, bms: loaded.bms, latest: loaded.latest };
  }, [loaded, from, to]);

  return { view, failed };
}
