# Privacy

Venus Local has no account, no analytics, no ads and no tracking. Nobody behind the project receives
any data from the app, the server or the web UI.

## The Android app

What it keeps, on the phone only: the batteries you added and their addresses, your server's
address and API token, a few recent values per battery for a fast start, and your settings. Uninstalling the app deletes all of it; it is excluded from Android
backups.

Whom it talks to:

- your batteries, over your home network or Bluetooth
- your own Venus Local server, if you add one
- GitHub (`raw.githubusercontent.com`), only when you check for firmware updates, to list and download
  firmware from a public archive. GitHub sees your IP address, as with any download; see
  [GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).

Permissions:

- Location: Android requires it to list nearby Wi-Fi networks during battery Wi-Fi setup, and for
  Bluetooth scans on Android 11 and older. The app never reads your location.
- Bluetooth: to find and control batteries nearby.
- Network: to reach batteries, your server and the firmware archive.

## The server and web UI

They run on your own hardware and store battery data there. They send data only to the
integrations you turn on (for example Home Assistant, ntfy, Telegram or Pushover), with the
settings you give them.

## Contact

Questions: open an issue at https://github.com/themagnusv/venus-local/issues.
