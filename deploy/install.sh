#!/bin/sh
# Venus Local installer: asks a few questions, writes .env, starts the server, checks the setup.
# Run from the repository: ./deploy/install.sh   (again any time to change the answers)
set -eu

cd "$(dirname "$0")/.."
[ -f docker-compose.yml ] || { echo "Run this from the Venus Local repository." >&2; exit 1; }

say() { printf '%s\n' "$*"; }
ask() { # ask VAR "question" "default"
    printf '%s [%s]: ' "$2" "$3"
    read -r answer || answer=""
    eval "$1=\${answer:-\$3}"
}
yes_no() { # yes_no "question" default(y|n) -> exit status
    printf '%s [%s]: ' "$1" "$2"
    read -r answer || answer=""
    case "${answer:-$2}" in [Yy]*) return 0 ;; *) return 1 ;; esac
}
set_var() { # set_var KEY VALUE: in .env, replacing the line (commented out or not)
    escaped=$(printf '%s' "$2" | sed 's/[&|\\]/\\&/g')
    if grep -Eq "^#?$1=" .env; then
        sed -i "s|^#\{0,1\}$1=.*|$1=$escaped|" .env
    else
        printf '%s=%s\n' "$1" "$2" >> .env
    fi
}
secret() { # secret VAR "question": read without echo
    printf '%s: ' "$2"
    if [ -t 0 ]; then stty -echo; read -r answer || answer=""; stty echo; printf '\n'
    else read -r answer || answer=""; fi
    eval "$1=\$answer"
}
current() { sed -n "s/^$1=//p" .env 2>/dev/null | tail -n 1; }

command -v docker >/dev/null || { echo "Docker is needed: https://docs.docker.com/engine/install/" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "Docker Compose v2 is needed (docker compose ...)." >&2; exit 1; }

say "Venus Local setup"
say ""

if [ -f .env ]; then
    yes_no "A .env exists. Keep its settings and only change what you answer now?" y || cp .env.example .env
else
    cp .env.example .env
fi

# What the machine already knows.
lan_ip=$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')
router=$(ip -4 route show default 2>/dev/null | awk '{print $3; exit}')
zone=$(timedatectl show -p Timezone --value 2>/dev/null || cat /etc/timezone 2>/dev/null || echo UTC)

ask server_ip "This server's LAN address" "$(current SERVER_IP | grep . || echo "$lan_ip")"
ask tz "Time zone (schedules and statistics follow it)" "$(current TZ | grep . || echo "$zone")"
set_var SERVER_IP "$server_ip"
set_var TZ "$tz"

# The hub finds a new battery by searching this network over the battery's local API.
subnet_default=$(printf '%s' "$server_ip" | sed -n 's/^\([0-9]*\.[0-9]*\.[0-9]*\)\.[0-9]*$/\1.0\/24/p')
ask lan_subnet "Your home network, where the battery is" "$(current LAN_SUBNET | grep . || echo "$subnet_default")"
set_var LAN_SUBNET "$lan_subnet"

profiles=""
say ""
say "The battery has to find this server under the vendor's names (marstekcloud.com, hamedata.com and"
say "its AWS IoT broker). Either this server runs a small DNS for that, or you add those names to the"
say "DNS you already run (AdGuard Home, Pi-hole, OpenWrt; see server/README.md)."
if yes_no "Run the DNS here?" y; then
    profiles="dns"
    ask upstream "Your normal DNS (usually the router)" "$(current UPSTREAM_DNS | grep . || echo "$router")"
    set_var UPSTREAM_DNS "$upstream"
fi

say ""
if yes_no "Web UI (the dashboard in a browser)?" y; then
    profiles="${profiles:+$profiles,}web"
    ask web_port "  Its port" "$(current WEB_PORT | grep . || echo 8081)"
    set_var WEB_PORT "$web_port"
    web_password=""
    if [ ! -s data/web-password ] && [ -z "$(current WEB_PASSWORD)" ]; then
        while :; do
            secret web_password "  Its password (at least 8 characters; empty: choose it on the first visit)"
            [ -n "$web_password" ] || break
            if [ ${#web_password} -lt 8 ]; then say "  Too short."; continue; fi
            secret repeat "  Again"
            [ "$repeat" = "$web_password" ] && break
            say "  The two differ."
        done
    fi
fi

say ""
if yes_no "Keep history in PostgreSQL instead of a file (for years of data or several batteries)?" n; then
    profiles="${profiles:+$profiles,}postgres"
    password=$(current DATABASE_PASSWORD | grep -v '^change-me$' || true)
    [ -n "$password" ] || password=$(head -c 18 /dev/urandom | base64 | tr -d '/+=')
    set_var DATABASE_URL "jdbc:postgresql://db:5432/venus"
    set_var DATABASE_PASSWORD "$password"
else
    sed -i 's|^DATABASE_URL=|#DATABASE_URL=|' .env
fi
set_var COMPOSE_PROFILES "$profiles"

say ""
ask ha_url "Home Assistant's MQTT broker, e.g. tcp://homeassistant.local:1883 (empty: no Home Assistant)" "$(current HA_MQTT_URL)"
set_var HA_MQTT_URL "$ha_url"
if [ -n "$ha_url" ]; then
    ask ha_user "  Broker user (empty: none)" "$(current HA_MQTT_USER)"
    ask ha_password "  Broker password" "$(current HA_MQTT_PASSWORD)"
    set_var HA_MQTT_USER "$ha_user"
    set_var HA_MQTT_PASSWORD "$ha_password"
fi
ask ntfy "ntfy topic URL for alerts, e.g. https://ntfy.sh/your-topic (empty: none)" "$(current NTFY_URL)"
set_var NTFY_URL "$ntfy"

token=$(current API_TOKEN)
[ -n "$token" ] || token=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
set_var API_TOKEN "$token"

mkdir -p data certs plugins
say ""
say "Starting..."
docker compose up -d

say ""
say "Waiting for the server..."
i=0
until curl -fsS -o /dev/null "http://localhost:8080/api/v1/health" 2>/dev/null; do
    i=$((i + 1)); [ $i -lt 90 ] || { say "The server didn't come up; see: docker compose logs venus-local"; exit 1; }
    sleep 2
done

if [ -n "${web_password:-}" ]; then
    body=$(printf '%s' "$web_password" | sed 's/[\\"]/\\&/g')
    curl -fsS -o /dev/null -X POST -H "Content-Type: application/json" -H "X-Requested-With: install" \
        -d "{\"password\":\"$body\"}" "http://localhost:8080/api/v2/session/password" \
        || say "The web password couldn't be set; choose it on the first visit instead."
fi

say ""
say "Now point the battery at this server:"
if [ -n "$profiles" ] && printf '%s' "$profiles" | grep -q dns; then
    say "  In your router, set the DNS server handed out by DHCP to $server_ip, for the battery or for the"
    say "  whole network, then restart the battery's Wi-Fi (or the battery). Every other name keeps working."
else
    say "  In your DNS server, answer these names (and their subdomains) with $server_ip:"
    say "    marstekcloud.com, hamedata.com, $(sed -n 's/^#\{0,1\}BATTERY_MQTT_HOST=//p' .env | tail -n 1)"
fi
say "  Keep the battery on Wi-Fi: over Ethernet it refuses this server's broker."
say ""
if printf '%s' "$profiles" | grep -q web; then
    say "Web UI: http://$server_ip:$web_port"
fi
say "API token (for the app and other systems): $token"
say ""
say "Setup check (run again any time: ./deploy/check.sh):"
./deploy/check.sh
