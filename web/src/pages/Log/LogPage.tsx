import { useCallback, useLayoutEffect, useMemo, useRef, useState } from "react";
import { secondsClock } from "../../format";
import { t, type Key } from "../../i18n";
import { ConnectionBanner } from "../../shell/ConnectionBanner";
import { ServerTabs } from "../../shell/ServerTabs";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";
import { Button } from "../../ui/Button";
import { Icon } from "../../ui/Icon";
import seg from "../../ui/Segmented.module.css";
import { filter, SOURCES, type Shown, type Source } from "./log";
import { LogRow } from "./LogRow";
import { useLog } from "./useLog";
import styles from "./Log.module.css";

const SOURCE_LABEL: Record<Source, Key> = { mqtt: "log.mqtt", cloud: "log.cloud", server: "log.server" };

/** Within this many pixels of the end the list counts as at the newest line. */
const NEAR_END = 24;

/**
 * `/server/log`: the server's live log, newest at the bottom and followed while the list sits there.
 * Sources and a search filter what's loaded; Pause holds the list while new lines keep coming in.
 */
export function LogPage() {
  const phase = useStoreValue(live, (l) => l.phase);
  const connection = useStoreValue(live, (l) => l.connection);
  const zone = useStoreValue(live, (l) => l.zone);
  const { lines, failed, loaded } = useLog();
  const [sources, setSources] = useState<Set<Source>>(() => new Set(SOURCES));
  const [search, setSearch] = useState("");
  const [held, setHeld] = useState<Shown[] | null>(null);
  const [following, setFollowing] = useState(true);
  const [open, setOpen] = useState<Set<string>>(() => new Set());
  const list = useRef<HTMLDivElement>(null);

  const shown = useMemo(() => filter(held ?? lines, sources, search), [held, lines, sources, search]);
  const time = useMemo(() => secondsClock(zone), [zone]);
  const toggleOpen = useCallback(
    (key: string) =>
      setOpen((now) => {
        const next = new Set(now);
        if (next.has(key)) next.delete(key);
        else next.add(key);
        return next;
      }),
    [],
  );

  // Following: the newest line stays in view as lines come in; a list too short to scroll is always at its end.
  useLayoutEffect(() => {
    const el = list.current;
    if (!el) return;
    if (following) el.scrollTop = el.scrollHeight;
    else if (el.scrollHeight <= el.clientHeight) setFollowing(true);
  }, [shown, following, phase]);

  if (phase === "unreachable") return <ConnectionBanner />;
  const away = connection === "down";

  const toggleSource = (s: Source) =>
    setSources((now) => {
      const next = new Set(now);
      if (next.has(s)) next.delete(s);
      else next.add(s);
      return next;
    });
  const onScroll = () => {
    const el = list.current;
    if (el) setFollowing(el.scrollHeight - el.scrollTop - el.clientHeight < NEAR_END);
  };
  const toNewest = () => {
    const el = list.current;
    if (el) {
      el.scrollTo({ top: el.scrollHeight });
      el.focus({ preventScroll: true });
    }
    setFollowing(true);
  };

  return (
    <div className={styles.page}>
      {away && <ConnectionBanner />}
      <ServerTabs />
      <div className={styles.bar}>
        <div className={`${seg.seg} ${styles.sources}`} role="group" aria-label={t("log.sources")}>
          {SOURCES.map((s) => (
            <button key={s} type="button" aria-pressed={sources.has(s)} onClick={() => toggleSource(s)}>
              {t(SOURCE_LABEL[s])}
            </button>
          ))}
        </div>
        <input className={styles.search} type="search" value={search} placeholder={t("log.search")} aria-label={t("log.search")} onChange={(e) => setSearch(e.target.value)} />
        <Button variant="quiet" className={styles.pause} onClick={() => setHeld(held ? null : lines)}>
          {t(held ? "log.resume" : "log.pause")}
        </Button>
      </div>
      {failed && !away && (
        <p className={styles.failed} role="alert">
          <Icon name="alert" size={16} />
          {t("log.failed")}
        </p>
      )}
      <div className={away ? `${styles.frame} ${styles.stale}` : styles.frame}>
        <div ref={list} className={styles.list} onScroll={onScroll} role="log" aria-live="off" aria-label={t("log.title")} tabIndex={0}>
          {shown.length === 0 ? (
            loaded && !failed && <p className={styles.none}>{t("log.none")}</p>
          ) : (
            <ol className={styles.lines}>
              {shown.map((l) => (
                <LogRow key={l.key} line={l} time={time} open={open.has(l.key)} onToggle={toggleOpen} sourceLabel={t(SOURCE_LABEL[l.source])} />
              ))}
            </ol>
          )}
        </div>
        {!following && shown.length > 0 && (
          <Button variant="primary" className={styles.newest} onClick={toNewest}>
            <Icon name="arrow" size={16} className={styles.down} />
            {t("log.newest")}
          </Button>
        )}
      </div>
    </div>
  );
}
