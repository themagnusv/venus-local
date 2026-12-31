import type { ServerInfo } from "../../api/types";
import { ago, version } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import styles from "./Server.module.css";

/** The second server: whether it answers, and which of the two the batteries are on. */
export function PeerCard({ peer, shared, zone, now }: { peer: NonNullable<ServerInfo["peer"]>; shared?: string; zone: string; now: number }) {
  return (
    <Card title={t("server.second")}>
      <dl className={styles.rows}>
        <div>
          <dt>{t("server.address")}</dt>
          <dd>{peer.url.replace(/^https?:\/\//, "")}</dd>
        </div>
        <div>
          <dt>{t("server.contact")}</dt>
          <dd>
            <span className={peer.reachable ? undefined : styles.problem}>{t(!peer.reachable ? "server.no_contact" : peer.catchingUp ? "server.catching_up" : "server.in_step")}</span>
            {!peer.reachable && peer.lastContact && ` · ${ago(peer.lastContact, zone, now)}`}
          </dd>
        </div>
        <div>
          <dt>{t("server.batteries_on")}</dt>
          <dd>{t(peer.batteriesHere ? "server.this_one" : "server.second")}</dd>
        </div>
        {shared && (
          <div>
            <dt>{t("server.shared_address")}</dt>
            <dd>{shared}</dd>
          </div>
        )}
        {peer.version && (
          <div>
            <dt>{t("server.version")}</dt>
            <dd>{version(peer.version)}</dd>
          </div>
        )}
      </dl>
    </Card>
  );
}
