import { memo } from "react";
import { moment } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { eventColor, eventIcon, eventText } from "../Dashboard/events";
import { FailureRow } from "./FailureRow";
import { Empty, Placeholder } from "./parts";
import { useEvents } from "./useEvents";
import styles from "./Stats.module.css";

/** The battery's events, as the app's page: battery failures first (when there are any), then the alerts; newest first. */
export const EventsTab = memo(function EventsTab({ deviceId, zone }: { deviceId: string; zone: string }) {
  const { failures, alerts, failed } = useEvents(deviceId);
  if (failed) return <Empty text={t("stats.hub_failed_title")} />;
  if (!alerts || !failures) return <Placeholder />;
  if (alerts.length === 0 && failures.length === 0) return <Empty text={t("events.none")} />;
  const both = alerts.length > 0 && failures.length > 0;

  return (
    <div className={styles.eventsPage}>
      {failures.length > 0 && (
        <Card title={both ? t("events.failures") : undefined} label={t("events.failures")}>
          <ul className={styles.eventList}>
            {failures.map((f) => (
              <FailureRow key={f.id} failure={f} zone={zone} />
            ))}
          </ul>
        </Card>
      )}
      {alerts.length > 0 && (
        <Card title={both ? t("events.alerts") : undefined} label={t("events.alerts")}>
          <ul className={styles.eventList}>
            {alerts.map((e) => (
              <li key={e.id} className={styles.eventRow}>
                <span className={styles.eventTile} style={{ color: eventColor(e.kind) }}>
                  <Icon name={eventIcon(e.kind)} size={16} />
                </span>
                <span className={styles.eventText}>{eventText(e)}</span>
                <time dateTime={e.ts}>{moment(e.ts, zone)}</time>
              </li>
            ))}
          </ul>
        </Card>
      )}
    </div>
  );
});
