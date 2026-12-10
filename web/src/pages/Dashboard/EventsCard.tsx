import { Link, useParams } from "react-router";
import { pagePath } from "../../shell/BatteryPage";
import type { EventRow } from "../../api/types";
import { clock, day } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { eventColor, eventIcon, eventText } from "./events";
import styles from "./Cards.module.css";

/** The newest events of the chart's range (null while loading); each lights its marker on the curve and the other way round. */
export function EventsCard({ events, zone, hot, onHot }: { events: EventRow[] | null; zone: string; hot: number | null; onHot: (id: number | null) => void }) {
  const today = day(Date.now(), zone);
  return (
    <Card
      title={t("stats.page_events")}
      className={styles.events}
      action={
        <Link to={`${pagePath("/stats", useParams().id)}?tab=events`} className={styles.open} aria-label={t("events.all")}>
          <Icon name="arrow" />
        </Link>
      }
    >
      {events?.length === 0 && <p className={styles.quiet}>{t("stats.events_none_short")}</p>}
      <ul className={styles.list}>
        {events?.slice(0, 4).map((e) => (
          <li key={e.id} className={hot === e.id ? styles.hot : undefined} tabIndex={0} onPointerEnter={() => onHot(e.id)} onPointerLeave={() => onHot(null)} onFocus={() => onHot(e.id)} onBlur={() => onHot(null)}>
            <span className={styles.tile} style={{ color: eventColor(e.kind) }}>
              <Icon name={eventIcon(e.kind)} size={16} />
            </span>
            <span className={styles.eventText}>{eventText(e)}</span>
            <time dateTime={e.ts}>{day(e.ts, zone) === today ? clock(e.ts, zone) : `${day(e.ts, zone)} ${clock(e.ts, zone)}`}</time>
          </li>
        ))}
      </ul>
    </Card>
  );
}
