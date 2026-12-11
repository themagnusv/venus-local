# Security

Please report vulnerabilities privately through
[GitHub's security advisories](https://github.com/themagnusv/venus-local/security/advisories/new),
not as an issue. You'll get an answer within a week.

## Scope

Venus Local runs on a home network and controls a battery that powers things in the house, so
anything that lets someone change the battery's settings, mode or firmware without the API token or
the web UI's password is in scope, as are leaks of those credentials, Wi-Fi passwords or the
battery's account data.

By design, and not vulnerabilities:

- The stand-in cloud (ports 80, 443, 8883) answers the battery without authentication and uses a
  self-signed certificate with legacy TLS settings, because that is what the battery's firmware
  accepts.
- The API and web UI speak plain HTTP. Put them behind your own reverse proxy for HTTPS or for access
  from outside your network.
- The battery's own local API and Bluetooth interface have no authentication; that is the
  firmware's, not ours.
