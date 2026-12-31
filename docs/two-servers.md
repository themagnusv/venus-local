# Two servers

One server is enough for most homes. With a second one on another machine, either can die at any
moment: the battery connects to the other one, and history, settings, alerts and phone control go on.

## Set it up

You need two machines that are always on, in the same home network, both with Linux (a Raspberry Pi, a
mini PC, an old laptop; on Windows or macOS only a Linux virtual machine with bridged networking works).
Give them different power sources if you can.

1. **On the first server** run the installer and choose *Add a second server*:

   ```sh
   ./deploy/install.sh
   ```

   It finds a free address for the two to share, or takes the one you type, and shows one line.
2. **On the second machine** paste that line into a terminal. It installs everything, takes over the
   settings, the web password and the history, and both machines finish by themselves.
3. **In your router** do what the first server shows at the end: reserve the addresses of the two
   machines, keep the shared one free, and set the shared one as the DNS server.

The app moves to the shared address by itself the next time it is opened.

**Try it** while the grid is on: switch off the machine the battery is on (*Server* in the web page says
which) and look at the battery in the app. It is back in about a minute.

## How it works

- **The battery decides which server is active.** It keeps one connection to one address; the server
  it answers reads it, raises its alerts, takes changes and runs Home Assistant. The other one stays
  quiet and keeps itself up to date. There is no election.
- **Both have everything.** Each asks the other every 10 seconds for what it doesn't have yet:
  readings, events, names, removals, settings, the web password and the battery's settings backup. After an
  outage the same question brings the missing hours. The backup is passed on within a second or two.
- **One address that moves** between the machines is what the battery and the app use; the `address`
  container (keepalived) holds it. A machine that loses power gives it up in seconds, one whose server or
  broker stopped after a minute. The battery's old connection breaks, and it connects again.
- It stays there when the first machine comes back, so the battery isn't moved twice.

With a second server the batteries are read through the broker only (`BATTERIES` and `HUB_LOCAL_API` do
nothing), and the network is searched only for a battery that neither server knows.

What is not shared: the raw log, incident logs, browser sessions and later changes to `.env`.

## Later

- **Update** one machine after the other: *Update* in the installer's menu. An update takes less than a
  minute, so the battery stays where it is.
- **A machine died for good:** *Add a second server* on the one that is left, then *Replace it*. The shared
  address stays, so nothing changes in the router or the app.
- **Back to one server:** the same entry, *Go back to one server*. It keeps the shared address too.
- **Move the battery by hand:** `docker compose stop` on the machine it is on, and `docker compose start`
  once it is on the other. Do it while the grid is on: the battery reconnects.

## When something is wrong

*Check my setup* in the installer's menu says what works and what doesn't.

| It says | Meaning |
|---|---|
| The other server isn't reached | It is off, or its address changed: reserve it in the router. After 3 minutes an alert is sent |
| Another `PEER_SECRET` | The second machine was set up with another first one: add it again |
| The shared address doesn't answer | See `docker compose logs address` on both machines |
| The servers' clocks differ | One of them doesn't get the time from the internet (NTP). When something was changed on both, the newer change wins |

If the two machines can't reach each other but both run, both may hold the shared address and report the
same alert until they can.

## By hand

What the installer writes into `.env`, for an own setup:

```
PEER_URL=http://192.168.0.11:8080   # the OTHER machine's own address, never the shared one
PEER_SECRET=                        # the same on both; make one with: openssl rand -hex 32
SHARED_ADDRESS=192.168.0.12         # the same on both, used by no other device
COMPOSE_PROFILES=dns,web,address
```

`TZ`, `API_TOKEN` and the alert settings are the same on both, and `certs/` is copied from the first
machine before the second one's first start, so the battery meets the same certificates. Start the second
one with these lines from the beginning: without them it reads the battery itself, next to the first one,
and Control 148 can hang on that.

An own keepalived works too: leave `address` out of the profiles and look at `deploy/address/` for the
check it needs.
