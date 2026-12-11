import { ConnectionBanner } from "../../shell/ConnectionBanner";
import { ServerTabs } from "../../shell/ServerTabs";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";
import { AlertKindsCard } from "./AlertKindsCard";
import { IntegrationCard } from "./IntegrationCard";
import { useIntegrations } from "./useIntegrations";
import styles from "./Integrations.module.css";

/** `/server/integrations`: one card per integration the server has, and which alerts they get; only the banner while the server is away. */
export function IntegrationsPage() {
  const phase = useStoreValue(live, (l) => l.phase);
  const connection = useStoreValue(live, (l) => l.connection);
  const { list, kinds, update, setKinds } = useIntegrations();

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
        <div className={styles.cards}>
          {list === undefined && <div className={styles.placeholder} aria-busy="true" />}
          {list?.map((i) => <IntegrationCard key={i.id} integration={i} onChanged={update} />)}
        </div>
        <div className={styles.side}>{kinds && <AlertKindsCard kinds={kinds} onChanged={setKinds} />}</div>
      </div>
    </>
  );
}
