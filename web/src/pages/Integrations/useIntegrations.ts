import { useEffect, useRef, useState } from "react";
import { api } from "../../api/http";
import type { Integration } from "../../api/types";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";

export interface IntegrationsState {
  /** Undefined while loading; null when they couldn't be read. */
  list?: Integration[] | null;
  kinds?: Record<string, boolean> | null;
  /** Replaces one after the server took a change. */
  update: (next: Integration) => void;
  setKinds: (kinds: Record<string, boolean>) => void;
}

/**
 * The server's integrations and the alert kinds it sends; asked again every 15 s (their state lines
 * change with no event) and at once after a reconnect.
 */
export function useIntegrations(): IntegrationsState {
  const revision = useStoreValue(live, (l) => l.revision);
  const [list, setList] = useState<Integration[] | null>();
  const [kinds, setKinds] = useState<Record<string, boolean> | null>();
  // Bumped by every change the server took: a list asked for before it is older, and dropped.
  const version = useRef(0);
  useEffect(() => {
    let alive = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const ask = () => {
      const asked = version.current;
      void api.integrations().then(
        (l) => alive && (asked === version.current && setList(l), (timer = setTimeout(ask, 15_000))),
        () => alive && (setList((now) => now ?? null), (timer = setTimeout(ask, 15_000))),
      );
    };
    ask();
    void api.alertKinds().then((k) => alive && setKinds(k), () => alive && setKinds(null));
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [revision]);
  const update = (next: Integration) => {
    version.current++;
    setList((now) => now?.map((i) => (i.id === next.id ? next : i)));
  };
  return { list, kinds, update, setKinds };
}
