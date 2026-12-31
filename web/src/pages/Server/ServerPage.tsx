import { t } from "../../i18n";
import { ConnectionBanner } from "../../shell/ConnectionBanner";
import { ServerTabs } from "../../shell/ServerTabs";
import { live } from "../../store/live";
import { useStore } from "../../store/store";
import { Card } from "../../ui/Card";
import { SetupList } from "../../ui/SetupList";
import { CallersCard } from "./CallersCard";
import { OutagesCard } from "./OutagesCard";
import { PeerCard } from "./PeerCard";
import { ServerCard } from "./ServerCard";
import { useServer } from "./useServer";
import styles from "./Server.module.css";

/** `/server`: the setup check, the batteries' calls, the server and its outages; nothing while the server is away. */
export function ServerPage() {
  const { phase, connection, zone: liveZone } = useStore(live);
  const { findings, info, callers, at } = useServer();
  const zone = info?.zone ?? liveZone;

  // While the server can't be reached everything here would be outdated: only the banner.
  if (phase === "unreachable" || connection === "down")
    return (
      <>
        <ConnectionBanner />
        <ServerTabs />
      </>
    );

  return (
    <>
      <ServerTabs />
      <div className={styles.page}>
        <div className={styles.column}>
          {findings ? (
            <Card title={t("server.setup")}>
              <SetupList findings={findings} />
            </Card>
          ) : (
            <div className={styles.placeholder} style={{ height: 280 }} aria-busy="true" />
          )}
          {callers && callers.length > 0 && <CallersCard callers={callers} zone={zone} now={at} />}
        </div>
        <div className={styles.column}>
          {info ? (
            <>
              <ServerCard info={info} zone={zone} />
              {info.peer && <PeerCard peer={info.peer} shared={info.sharedAddress} zone={zone} now={at} />}
              <OutagesCard availability={info.availability} zone={zone} />
            </>
          ) : (
            <div className={styles.placeholder} style={{ height: 280 }} aria-busy="true" />
          )}
        </div>
      </div>
    </>
  );
}
