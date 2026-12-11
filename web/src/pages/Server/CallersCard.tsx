import type { CallerActivity } from "../../api/types";
import { ago, seconds } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import styles from "./Server.module.css";

/** "2 min ago · every 5 min"; without a known interval only the time. */
const when = (at: string, every: number | undefined, zone: string, now: number) =>
  every ? `${ago(at, zone, now)} · ${t("server.every", seconds(every))}` : ago(at, zone, now);

/** Each battery's calls to the server and its broker status, then callers the server doesn't know. */
export function CallersCard({ callers, zone, now }: { callers: CallerActivity[]; zone: string; now: number }) {
  return (
    <Card title={t("nav.batteries")}>
      <div className={styles.callers}>
        {callers.map((c, i) => {
          const about = [c.address, c.modelCode, c.firmware != null ? t("server.firmware", c.firmware) : undefined].filter(Boolean).join(" · ");
          return (
            <div key={c.deviceId ?? c.address ?? i}>
              <div className={styles.caller}>
                <h3>{c.name ?? t("server.unknown")}</h3>
                {about && <span>{about}</span>}
              </div>
              <dl className={styles.rows}>
                {c.lastUpload && (
                  <div>
                    <dt>{t("server.uploads")}</dt>
                    <dd>{when(c.lastUpload, c.uploadEverySeconds, zone, now)}</dd>
                  </div>
                )}
                {c.lastTimeRequest && (
                  <div>
                    <dt>{t("server.time_requests")}</dt>
                    <dd>{when(c.lastTimeRequest, c.timeRequestEverySeconds, zone, now)}</dd>
                  </div>
                )}
                {c.brokerOnline != null && (
                  <div>
                    <dt>{t("server.broker")}</dt>
                    <dd>
                      <span className={c.brokerOnline ? undefined : styles.problem}>{t(c.brokerOnline ? "devices.devices_online" : "devices.devices_offline")}</span>
                      {c.lastBrokerStatus && ` · ${ago(c.lastBrokerStatus, zone, now)}`}
                    </dd>
                  </div>
                )}
              </dl>
            </div>
          );
        })}
      </div>
    </Card>
  );
}
