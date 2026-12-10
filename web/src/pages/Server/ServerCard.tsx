import type { ServerInfo } from "../../api/types";
import { bytes, moment, version } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import styles from "./Server.module.css";

/** The server itself: its version, since when it runs, its zone and how much its data takes. */
export function ServerCard({ info, zone }: { info: ServerInfo; zone: string }) {
  return (
    <Card title={t("server.server")}>
      <dl className={styles.rows}>
        <div>
          <dt>{t("server.version")}</dt>
          <dd>{version(info.version)}</dd>
        </div>
        <div>
          <dt>{t("server.started")}</dt>
          <dd>{moment(info.startedAt, zone)}</dd>
        </div>
        <div>
          <dt>{t("server.zone")}</dt>
          <dd>{info.zone}</dd>
        </div>
        <div>
          <dt>{t("server.history")}</dt>
          <dd>{info.historyBytes != null ? `${info.historyStore} · ${bytes(info.historyBytes)}` : info.historyStore}</dd>
        </div>
        {info.dataBytes != null && (
          <div>
            <dt>{t("server.data")}</dt>
            <dd>{bytes(info.dataBytes)}</dd>
          </div>
        )}
      </dl>
    </Card>
  );
}
