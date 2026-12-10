import type { ServerInfo } from "../../api/types";
import { date, moment, seconds, share } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import styles from "./Server.module.css";

/** How much of the last 7 and 30 days the server ran, and each time it didn't: when, how long, why. */
export function OutagesCard({ availability, zone }: { availability: ServerInfo["availability"]; zone: string }) {
  const outages = availability.outages ?? [];
  return (
    <Card title={t("server.outages")}>
      <dl className={styles.rows}>
        {availability.last7Days != null && (
          <div>
            <dt>{t("server.last7")}</dt>
            <dd>{share(availability.last7Days)}</dd>
          </div>
        )}
        {availability.last30Days != null && (
          <div>
            <dt>{t("server.last30")}</dt>
            <dd>{share(availability.last30Days)}</dd>
          </div>
        )}
        {availability.recordedSince && (
          <div>
            <dt>{t("server.recorded_since")}</dt>
            <dd>{date(availability.recordedSince, zone)}</dd>
          </div>
        )}
      </dl>
      {outages.length === 0 ? (
        <p className={styles.none}>{t("server.no_outages")}</p>
      ) : (
        <ul className={styles.outages}>
          {outages.map((o) => (
            <li key={`${o.from}/${o.to}`}>
              <time dateTime={o.from}>{moment(o.from, zone)}</time>
              <span>{seconds(o.seconds)}</span>
              <span>{t(o.clean ? "server.restart" : "server.crash")}</span>
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}
