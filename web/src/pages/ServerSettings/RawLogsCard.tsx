import { useState } from "react";
import { api } from "../../api/http";
import type { ServerSettings } from "../../api/types";
import { bytes, keepTime } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { Segmented } from "../../ui/Segmented";
import { Spinner } from "../../ui/Spinner";
import styles from "./ServerSettings.module.css";

/** 1, 3, 7, 30 and 90 days; a value set otherwise (in .env, say 48 h) joins them as its own choice. */
const PRESETS = [24, 72, 168, 720, 2160];

/** How long the raw logs are kept and the room they take; locked while LOG_KEEP_HOURS is in .env. */
export function RawLogsCard({ settings, logBytes, onChanged }: { settings: ServerSettings; logBytes?: number | null; onChanged: (s: ServerSettings) => void }) {
  const keep = settings.logKeepHours;
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const choices = (PRESETS.includes(keep.value) ? PRESETS : [...PRESETS, keep.value].sort((a, b) => a - b)).filter((h) => h >= keep.min && h <= keep.max);

  const choose = async (value: number) => {
    if (value === keep.value || busy) return;
    setBusy(true);
    setFailed(false);
    try {
      onChanged(await api.setLogKeepHours(value));
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card title={t("server_settings.raw_logs")}>
      <dl className={styles.rows}>
        {keep.locked && (
          <div>
            <dt>{t("server_settings.keep")}</dt>
            <dd>{`${keepTime(keep.value)} · ${t("server_settings.env")}`}</dd>
          </div>
        )}
        {logBytes != null && (
          <div>
            <dt>{t("server_settings.size")}</dt>
            <dd>{bytes(logBytes)}</dd>
          </div>
        )}
      </dl>
      {!keep.locked && (
        <div className={logBytes != null ? `${styles.choice} ${styles.below}` : styles.choice}>
          <div className={styles.choices}>
            <Segmented
              label={t("server_settings.keep")}
              value={String(keep.value)}
              onChange={(v) => void choose(Number(v))}
              options={choices.map((h) => ({ value: String(h), label: keepTime(h) }))}
            />
          </div>
          <span className={styles.spinSlot}>{busy && <Spinner size={16} label={t("server_settings.keep")} />}</span>
        </div>
      )}
      {failed && (
        <p className={styles.error} role="alert">
          <Icon name="alert" size={16} />
          {t("common.change_failed")}
        </p>
      )}
    </Card>
  );
}
