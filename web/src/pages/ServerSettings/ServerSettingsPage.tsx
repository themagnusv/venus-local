import { version } from "../../format";
import { t } from "../../i18n";
import { ConnectionBanner } from "../../shell/ConnectionBanner";
import { ServerTabs } from "../../shell/ServerTabs";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";
import { Card } from "../../ui/Card";
import { PasswordCard } from "./PasswordCard";
import { RawLogsCard } from "./RawLogsCard";
import { useServerSettings } from "./useServerSettings";
import styles from "./ServerSettings.module.css";

/** AGPL: whoever runs a changed copy points this at their own source. */
const SOURCE = "https://github.com/themagnusv/venus-local";

/** `/server/settings`: the password, how long raw logs are kept, and about (version, support file, licences); only the banner while the server is away. */
export function ServerSettingsPage() {
  const phase = useStoreValue(live, (l) => l.phase);
  const connection = useStoreValue(live, (l) => l.connection);
  const { session, settings, info, setSettings } = useServerSettings();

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
          {session?.passwordSet && <PasswordCard locked={session.passwordLocked === true} />}
          {settings === undefined && <div className={styles.placeholder} aria-busy="true" />}
          {settings && <RawLogsCard settings={settings} logBytes={info?.logBytes} onChanged={setSettings} />}
        </div>
        <div className={styles.column}>
          <Card title={t("server_settings.about")}>
            <dl className={styles.rows}>
              {info && (
                <div>
                  <dt>{t("server.version")}</dt>
                  <dd>{version(info.version)}</dd>
                </div>
              )}
              <div>
                <dt>{t("server_settings.support")}</dt>
                <dd>
                  <a className={styles.link} href="/api/v2/support?days=7" download>
                    {t("server_settings.download")}
                  </a>
                </dd>
              </div>
              <div>
                <dt>{t("server_settings.licence")}</dt>
                <dd>
                  <a className={styles.link} href="/licenses/LICENSE.txt" target="_blank" rel="noreferrer">
                    AGPL-3.0
                  </a>
                </dd>
              </div>
              <div>
                <dt>{t("server_settings.source")}</dt>
                <dd>
                  <a className={styles.link} href={SOURCE} target="_blank" rel="noreferrer">
                    GitHub
                  </a>
                </dd>
              </div>
              <div>
                <dt>{t("server_settings.licences")}</dt>
                <dd>
                  <a className={styles.link} href="/licenses/THIRD_PARTY_NOTICES.md" target="_blank" rel="noreferrer">
                    {t("server_settings.view")}
                  </a>
                </dd>
              </div>
            </dl>
            <p className={styles.note}>{t("server_settings.not_affiliated")}</p>
          </Card>
        </div>
      </div>
    </>
  );
}
