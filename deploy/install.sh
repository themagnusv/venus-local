#!/bin/sh
# Venus Local installer: a menu to install, change or check a server, and to add a second one.
#
#   curl -fsSL https://raw.githubusercontent.com/themagnusv/venus-local/main/deploy/install.sh | sh
#   ./deploy/install.sh [quick|custom|second|join ADDRESS CODE|check|update]     without the menu
#
# Everything it decides ends up in .env, which can also be written by hand (.env.example).
set -eu

REPOSITORY=themagnusv/venus-local
SELF="https://raw.githubusercontent.com/$REPOSITORY/main/deploy/install.sh"
INVITE_MINUTES=15

say() { printf '%s\n' "$*"; }
title() { printf '\n%s%s%s\n' "$bold" "$*" "$plain"; }
fail() { printf '%s\n' "$*" >&2; exit 1; }
if [ -t 1 ]; then bold=$(printf '\033[1m'); plain=$(printf '\033[0m'); else bold=""; plain=""; fi

download() { # download FOLDER: the newest release's files; .env and the data aren't among them
    release=$(curl -fsSLI -o /dev/null -w '%{url_effective}' "https://github.com/$REPOSITORY/releases/latest")
    case "$release" in */tag/*) ;; *) fail "The newest release couldn't be found; is github.com reachable?" ;; esac
    archive=$(mktemp)
    curl -fsSL "https://github.com/$REPOSITORY/archive/refs/tags/${release##*/}.tar.gz" -o "$archive"
    mkdir -p "$1"
    tar -xzf "$archive" -C "$1" --strip-components=1
    rm -f "$archive"
}

fetch() { if [ -d "$1/.git" ]; then git -C "$1" pull --ff-only; else download "$1"; fi; } # fetch FOLDER: the newest version over it

# --- Getting here: started from a pasted command, without root -----------------------------------------

case "$0" in */install.sh|install.sh) here=$(cd "$(dirname "$0")/.." && pwd) ;; *) here="" ;; esac
if [ -z "$here" ] || [ ! -f "$here/docker-compose.yml" ]; then
    command -v curl >/dev/null || fail "curl is needed."
    folder=${VENUS_DIR:-$HOME/venus-local}
    if [ ! -f "$folder/docker-compose.yml" ]; then
        say "Downloading Venus Local to $folder"
        download "$folder"
    elif ! grep -q '^updated()' "$folder/deploy/install.sh" 2>/dev/null; then
        # Installed before this menu existed: its own installer doesn't know what this one offers.
        say "Getting the new version into $folder"
        fetch "$folder"
    fi
    # The pasted command's input is this script; the answers come from the keyboard.
    if ( : < /dev/tty ) 2>/dev/null; then exec sh "$folder/deploy/install.sh" "$@" < /dev/tty; fi
    exec sh "$folder/deploy/install.sh" "$@" < /dev/null
fi
cd "$here"

[ "$(uname -s)" = Linux ] || say "Note: a second server needs Linux on both machines; one server runs here too."

# --- Asking and remembering ---------------------------------------------------------------------------

ask() { # ask VAR "question" "default"
    printf '%s [%s]: ' "$2" "$3"
    read -r answer || answer=""
    eval "$1=\${answer:-\$3}"
}
ask_ip() { # like ask, until it is an IPv4 address
    while :; do
        printf '%s%s: ' "$2" "${3:+ [$3]}"
        read -r answer || { [ -n "$3" ] || fail "No address given."; answer=""; }
        answer=${answer:-$3}
        if is_ip "$answer"; then eval "$1=\$answer"; return; fi
        say "  An address like 192.168.0.10 is expected."
    done
}
is_ip() { printf '%s' "$1" | awk -F. 'NF != 4 { exit 1 } { for (i = 1; i <= 4; i++) if ($i !~ /^[0-9]+$/ || $i > 255) exit 1 }' && [ -n "$1" ]; }
yes_no() { # yes_no "question" default(y|n) -> exit status
    printf '%s [%s]: ' "$1" "$2"
    read -r answer || answer=""
    case "${answer:-$2}" in [Yy]*) return 0 ;; *) return 1 ;; esac
}
secret() { # secret VAR "question": read without echo
    printf '%s: ' "$2"
    if [ -t 0 ]; then stty -echo; read -r answer || answer=""; stty echo; printf '\n'
    else read -r answer || answer=""; fi
    eval "$1=\$answer"
}
set_var() { # set_var KEY VALUE: in .env, replacing the line (commented out or not)
    case "$2" in
        *[!A-Za-z0-9_.,:/@%+=-]*)
            # Compose reads $, # and quotes in a value; quoted it is taken as it is.
            case "$2" in
                *\'*) line="$1=\"$(printf '%s' "$2" | sed 's/[\\"$]/\\&/g')\"" ;;
                *) line="$1='$2'" ;;
            esac ;;
        *) line="$1=$2" ;;
    esac
    LINE="$line" awk -v key="$1" '
        !done && $0 ~ "^#?" key "=" { print ENVIRON["LINE"]; done = 1; next }
        $0 ~ "^" key "=" { next }
        { print }
        END { if (!done) print ENVIRON["LINE"] }' .env > .env.new
    cat .env.new > .env
    rm -f .env.new
}
current() { # current KEY: its value in .env, without quotes
    sed -n "s/^$1=//p" .env 2>/dev/null | tail -n 1 | sed "s/^'\(.*\)'\$/\1/; /^\".*\"\$/{ s/^\"//; s/\"\$//; s/\\\\\\(.\\)/\\1/g; }"
}
has_profile() { case ",$(current COMPOSE_PROFILES)," in *",$1,"*) return 0 ;; *) return 1 ;; esac; }
random_hex() { head -c "$1" /dev/urandom | od -An -tx1 | tr -d ' \n'; }

# --- Docker ---------------------------------------------------------------------------------------------

need_docker() {
    if ! command -v docker >/dev/null; then
        say "Docker runs the server and isn't installed yet."
        yes_no "Install it now, with Docker's own script (get.docker.com)?" y || fail "Install it, then run this again: https://docs.docker.com/engine/install/"
        installer=$(mktemp)
        curl -fsSL https://get.docker.com -o "$installer"
        as_root sh "$installer"
        rm -f "$installer"
    fi
    if ! docker info >/dev/null 2>&1; then
        [ "$(id -u)" != 0 ] || fail "Docker doesn't run; start it with: systemctl start docker"
        command -v sudo >/dev/null || fail "Docker can't be used by $(id -un); run this as root."
        [ -z "${VENUS_SUDO:-}" ] || fail "Docker doesn't run; start it with: sudo systemctl start docker"
        say "Docker needs administrator rights here."
        exec sudo env VENUS_SUDO=1 sh "$here/deploy/install.sh" "$@"
    fi
    docker compose version >/dev/null 2>&1 || fail "Docker Compose v2 is needed (docker compose ...)."
}
as_root() { if [ "$(id -u)" = 0 ]; then "$@"; else sudo "$@"; fi; }

health() { curl -fsS -m 3 "$1/api/v1/health" 2>/dev/null; }
start() {
    mkdir -p data certs plugins
    title "Starting"
    docker compose up -d
    say "Waiting for the server..."
    i=0
    until health http://localhost:8080 >/dev/null; do
        i=$((i + 1)); [ $i -lt 90 ] || fail "The server didn't come up; see: docker compose logs venus-local"
        sleep 2
    done
}

# --- The network ----------------------------------------------------------------------------------------

detect() {
    lan_ip=$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')
    router=$(ip -4 route show default 2>/dev/null | awk '{print $3; exit}')
    zone=$(timedatectl show -p Timezone --value 2>/dev/null || cat /etc/timezone 2>/dev/null || echo UTC)
    server_ip=$(current SERVER_IP | grep . || printf '%s' "$lan_ip")
    # The machine may have got another address since.
    if [ -n "$lan_ip" ] && ! ip -4 -o addr show 2>/dev/null | grep -q " $server_ip/"; then server_ip=$lan_ip; fi
    tz=$(current TZ | grep . || printf '%s' "$zone")
    lan_subnet=$(current LAN_SUBNET | grep . || printf '%s.0/24' "${server_ip%.*}")
    upstream=$(current UPSTREAM_DNS | grep . || printf '%s' "$router")
}
in_use() { # in_use ADDRESS: some device has it. The neighbour table also shows those that ignore pings.
    ping -c 1 -W 1 "$1" >/dev/null 2>&1 && return 0
    ip -4 neigh show "$1" 2>/dev/null | grep -Eq 'lladdr .*(REACHABLE|STALE|DELAY|PROBE|PERMANENT)'
}
free_address() { # high addresses are rarely handed out by routers
    last=250
    while [ $last -gt 200 ]; do
        if ! in_use "${server_ip%.*}.$last"; then printf '%s.%s' "${server_ip%.*}" "$last"; return; fi
        last=$((last - 1))
    done
}

# --- One server ----------------------------------------------------------------------------------------

env_file() {
    if [ ! -f .env ]; then cp .env.example .env; chmod 600 .env; fi
}
ask_web_password() {
    web_password=""
    if [ -s data/web-password ] || [ -n "$(current WEB_PASSWORD)" ]; then return; fi
    while :; do
        secret web_password "Password for the web page (at least 8 characters; empty: choose it on the first visit)"
        [ -n "$web_password" ] || break
        if [ ${#web_password} -lt 8 ]; then say "  Too short."; continue; fi
        secret repeat "Again"
        [ "$repeat" = "$web_password" ] && break
        say "  The two differ."
    done
}
set_web_password() {
    [ -n "${web_password:-}" ] || return 0
    body=$(printf '%s' "$web_password" | sed 's/[\\"]/\\&/g')
    curl -fsS -o /dev/null -X POST -H "Content-Type: application/json" -H "X-Requested-With: install" \
        -d "{\"password\":\"$body\"}" "http://localhost:8080/api/v2/session/password" \
        || say "The web password couldn't be set; choose it on the first visit instead."
}
# What stays as it was when the answers don't touch it: the profiles of the database and of the pair.
keep_profiles() { # keep_profiles CHOSEN NAME...
    profiles=$1; shift
    for name in "$@"; do if has_profile "$name"; then profiles="${profiles:+$profiles,}$name"; fi; done
}

quick() {
    env_file
    detect
    [ -n "$server_ip" ] || fail "This machine's network address couldn't be found; use the custom setup."
    title "Quick setup"
    say "  This server   $server_ip"
    say "  Router        ${router:-not found}"
    say "  Time zone     $tz"
    yes_no "Is that right?" y || { custom; return; }
    set_var SERVER_IP "$server_ip"
    set_var TZ "$tz"
    set_var LAN_SUBNET "$lan_subnet"
    chosen=web
    say ""
    if port_53_taken; then
        say "Another DNS server runs on this machine, so this one leaves DNS to it."
    elif has_profile dns || [ -z "$(current COMPOSE_PROFILES)" ]; then
        chosen=dns,web
        set_var UPSTREAM_DNS "$upstream"
    fi
    keep_profiles "$chosen" postgres address
    set_var COMPOSE_PROFILES "$profiles"
    ask_web_password
    finish
}
port_53_taken() { # by something that would keep the battery's DNS from starting, not by ours
    has_profile dns && return 1
    ss -Hlnu "sport = :53" 2>/dev/null | awk '{print $4}' | grep -Eq "^(0\.0\.0\.0|\*|\[::\]|$(printf '%s' "$server_ip" | sed 's/\./\\./g')):53\$"
}

custom() {
    env_file
    detect
    title "Custom setup"
    ask_ip server_ip "This server's address" "$server_ip"
    ask tz "Time zone (schedules and statistics follow it)" "$tz"
    ask lan_subnet "Your home network, where the battery is" "$lan_subnet"
    set_var SERVER_IP "$server_ip"
    set_var TZ "$tz"
    set_var LAN_SUBNET "$lan_subnet"

    chosen=""
    say ""
    say "The battery looks for its server under the vendor's names. Either this machine answers them with"
    say "a small DNS server, or you add them to the one you already run (AdGuard Home, Pi-hole, OpenWrt)."
    if yes_no "Run the DNS server here?" y; then
        chosen=dns
        ask upstream "Your normal DNS server (usually the router)" "$upstream"
        set_var UPSTREAM_DNS "$upstream"
    fi

    say ""
    if yes_no "Web page (the dashboard in a browser)?" y; then
        chosen="${chosen:+$chosen,}web"
        ask web_port "Its port" "$(current WEB_PORT | grep . || echo 8081)"
        set_var WEB_PORT "$web_port"
        ask_web_password
    fi

    say ""
    if yes_no "Keep history in PostgreSQL instead of a file (for years of data or several batteries)?" "$(has_profile postgres && echo y || echo n)"; then
        chosen="${chosen:+$chosen,}postgres"
        password=$(current DATABASE_PASSWORD | grep -v '^change-me$' || true)
        [ -n "$password" ] || password=$(random_hex 16)
        set_var DATABASE_URL "jdbc:postgresql://db:5432/venus"
        set_var DATABASE_PASSWORD "$password"
    else
        sed -i 's|^DATABASE_URL=|#DATABASE_URL=|' .env
    fi

    if has_profile address; then
        chosen="${chosen:+$chosen,}address"
        say ""
        old=$(current SHARED_ADDRESS)
        ask_ip shared "The address both servers share" "$old"
        if [ "$shared" != "$old" ]; then
            check_shared "$shared"
            set_var SHARED_ADDRESS "$shared"
            say "Give the other server the same address, and set it as the DNS server in your router."
        fi
    fi
    set_var COMPOSE_PROFILES "$chosen"

    say ""
    ask ha_url "Home Assistant's MQTT broker, e.g. tcp://homeassistant.local:1883 (empty: none)" "$(current HA_MQTT_URL)"
    set_var HA_MQTT_URL "$ha_url"
    if [ -n "$ha_url" ]; then
        ask ha_user "Broker user (empty: none)" "$(current HA_MQTT_USER)"
        set_var HA_MQTT_USER "$ha_user"
        secret ha_password "Broker password (empty: as it is)"
        if [ -n "$ha_password" ]; then set_var HA_MQTT_PASSWORD "$ha_password"; fi
    fi
    ask ntfy "ntfy topic for alerts, e.g. https://ntfy.sh/your-topic (empty: none)" "$(current NTFY_URL)"
    set_var NTFY_URL "$ntfy"
    finish
}

finish() {
    if [ -z "$(current API_TOKEN)" ]; then set_var API_TOKEN "$(random_hex 24)"; fi
    start
    set_web_password
    address=$(current SHARED_ADDRESS | grep . || current SERVER_IP)
    title "Two things to do in your router"
    say "  1. Reserve $(current SERVER_IP) for this machine (often called DHCP reservation or static lease)."
    router_dns 2 "$address"
    summary "$address"
}
router_dns() { # router_dns NUMBER ADDRESS
    if has_profile dns; then
        say "  $1. Set the DNS server to $2, for the whole network or for the battery alone."
        say "     Then switch the battery's Wi-Fi off and on. Other names work as before."
    else
        say "  $1. In your DNS server, answer these names, and all names under them, with $2:"
        say "     marstekcloud.com, hamedata.com, $(sed -n 's/^#\{0,1\}BATTERY_MQTT_HOST=//p' .env | tail -n 1)"
    fi
    say "  Keep the battery on Wi-Fi: over a network cable it refuses this server."
}
summary() { # summary ADDRESS
    title "For the app and the browser"
    if has_profile web; then say "  Web page       http://$1:$(current WEB_PORT | grep . || echo 8081)"; fi
    say "  App            $1:8080"
    say "  App password   the web page's, or this token: $(current API_TOKEN)"
    title "Check (again any time: ./deploy/install.sh check)"
    ./deploy/check.sh new
}

# --- Two servers --------------------------------------------------------------------------------------

check_shared() { # check_shared ADDRESS: stops, or asks, when it can't be right
    [ "$1" != "$(current SERVER_IP)" ] || fail "$1 is this server's own address; the shared one has to be a third address."
    [ "${1%.*}" = "$(current SERVER_IP | sed 's/\.[0-9]*$//')" ] || yes_no "$1 is in another network than this server. Use it anyway?" n || exit 1
    if [ "$1" != "$(current SHARED_ADDRESS)" ] && in_use "$1"; then fail "$1 is used by another device. Run this again with a free address."; fi
}

second() {
    [ "$(uname -s)" = Linux ] || fail "A second server needs Linux on both machines."
    [ -f .env ] && health http://localhost:8080 >/dev/null || fail "Set up the first server on this machine before adding a second one."
    detect
    [ "$server_ip" = "$(current SERVER_IP)" ] || set_var SERVER_IP "$server_ip"
    if [ -n "$(current PEER_URL)" ]; then
        title "This server already has a second one: $(current PEER_URL)"
        say "  1  Replace it with another machine"
        say "  2  Go back to one server"
        say "  3  Leave it as it is"
        ask choice "Your choice" 3
        case "$choice" in 1) other_off ;; 2) alone; return ;; *) return ;; esac
    fi

    title "A second server"
    say "Another always-on Linux machine that takes the battery over when this one fails. The two share"
    say "one more address on your network, which moves to the one that works."
    say ""
    shared=$(current SHARED_ADDRESS)
    if [ -z "$shared" ]; then
        say "  1  Find a free address for me"
        say "  2  I'll type it myself"
        ask choice "Shared address" 1
        if [ "$choice" != 2 ]; then
            say "Looking for a free one..."
            shared=$(free_address)
            if [ -n "$shared" ]; then yes_no "$shared is free. Use it?" y || shared=""; else say "None found from ${server_ip%.*}.200 up."; fi
        fi
        [ -n "$shared" ] || ask_ip shared "Shared address, one that no device uses" ""
        check_shared "$shared"
    fi

    # A server from before this can't take a second one in: 403 says it can, and has no invitation.
    if [ "$(join_status)" != 403 ]; then
        say "Updating this server first..."
        docker compose pull -q
        start
        [ "$(join_status)" = 403 ] || fail "This server's version can't have a second one yet. Update it, then run this again."
    fi

    code=$(random_hex 16)
    peer_secret=$(random_hex 32)
    in_data 'rm -f /data/peer-joined' </dev/null
    printf 'CODE=%s\nEXPIRES=%s\nPEER_SECRET=%s\nSHARED_ADDRESS=%s\n' "$code" "$(($(date +%s) + INVITE_MINUTES * 60))" "$peer_secret" "$shared" |
        in_data 'umask 077; cat > /data/peer-invite'
    trap 'in_data "rm -f /data/peer-invite" </dev/null >/dev/null 2>&1 || true; exit 130' INT TERM

    title "Now on the second machine, paste this into its terminal"
    say ""
    say "curl -fsSL $SELF | sh -s -- join $server_ip $code"
    say ""
    say "It works once, for $INVITE_MINUTES minutes. Leave this window open; it goes on by itself."
    i=0
    while :; do
        peer_ip=$(in_data 'cat /data/peer-joined 2>/dev/null || true' </dev/null | tr -d '\r\n')
        [ -z "$peer_ip" ] || break
        i=$((i + 1)); [ $i -lt $((INVITE_MINUTES * 20)) ] || { in_data 'rm -f /data/peer-invite' </dev/null; fail "No second machine came. Run this again when it is ready."; }
        sleep 3
    done
    trap - INT TERM
    in_data 'rm -f /data/peer-joined' </dev/null
    say "The second machine is here: $peer_ip"

    set_var PEER_URL "http://$peer_ip:8080"
    set_var PEER_SECRET "$peer_secret"
    set_var SHARED_ADDRESS "$shared"
    if ! has_profile address; then keep_profiles "address" dns web postgres; set_var COMPOSE_PROFILES "$profiles"; fi
    start
    wait_shared "$shared"
    pair_done "$peer_ip"
}
in_data() { docker compose exec -T venus-local sh -c "$1"; }
join_status() { curl -s -m 5 -o /dev/null -w '%{http_code}' -X POST --data-binary x http://localhost:8080/api/v1/peer/join || true; }
wait_shared() {
    say "Waiting for the shared address..."
    i=0
    until health "http://$1:8080" >/dev/null; do
        i=$((i + 1)); [ $i -lt 45 ] || fail "$1 doesn't answer; see: docker compose logs address"
        sleep 2
    done
}
pair_done() { # pair_done OTHER_ADDRESS
    shared=$(current SHARED_ADDRESS)
    title "Last, in your router"
    say "  1. Reserve $(current SERVER_IP) and $1 for the two machines."
    say "     Keep $shared free: outside the range the router hands out, if it shows one."
    router_dns 2 "$shared"
    summary "$shared"
}
other_off() { # two machines must not hold the shared address at once
    if health "$(current PEER_URL)" >/dev/null; then
        say "Switch the other machine off, or stop Venus Local there: docker compose down"
        say "Waiting until it is off..."
        while health "$(current PEER_URL)" >/dev/null; do sleep 2; done
    fi
}
alone() {
    yes_no "No other machine will take over when this one fails. Go on?" n || return 0
    other_off
    set_var PEER_URL ""
    set_var PEER_SECRET ""
    start
    wait_shared "$(current SHARED_ADDRESS)"
    say ""
    say "This server is alone again and keeps $(current SHARED_ADDRESS), so nothing changes in the router or the app."
}

join() { # join [ADDRESS CODE]
    [ "$(uname -s)" = Linux ] || fail "A second server needs Linux on both machines."
    if [ $# -lt 2 ]; then
        title "This is the second server"
        say "On the first server choose \"Add a second server\". It shows a line to paste here."
        printf 'The line: '
        read -r answer || answer=""
        # Its last two words, whatever is in front.
        set -- $(printf '%s' "$answer" | awk '{ print $(NF - 1), $NF }')
        [ $# -eq 2 ] || fail "That isn't the line from the first server."
    fi
    first=$1; code=$2
    is_ip "$first" || fail "That isn't the line from the first server."
    health "http://$first:8080" >/dev/null || fail "The first server ($first) can't be reached from here. Are both machines in the same network?"

    detect
    own=$(ip -4 route get "$first" 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')
    server_ip=${own:-$server_ip}
    [ "$server_ip" != "$first" ] || fail "This is the first server. Paste the line on the other machine."
    title "Second server"
    say "  This machine   $server_ip"
    say "  First server   $first"
    if [ -f .env ]; then say "  Venus Local is already set up here; its history is kept and shared, its settings are replaced."; fi
    yes_no "Go on?" y || exit 1

    kept=""
    if [ -f .env ]; then cp .env ".env.before-pair"; if has_profile postgres; then kept=postgres; fi; else env_file; fi
    mkdir -p data certs plugins
    # Its certificates are taken over too: the battery meets the same ones on both.
    image=$(docker compose config --images venus-local)
    settings=$(docker run --rm -v "$here/certs:/certs" "$image" join "http://$first:8080" "$code" "$server_ip") || exit 1
    chosen=address
    while IFS='=' read -r key value; do
        case "$key" in
            COMPOSE_PROFILES)
                for name in dns web; do case ",$value," in *",$name,"*) chosen="$chosen,$name" ;; esac; done ;;
            [A-Z]*) set_var "$key" "$value" ;;
        esac
    done <<END
$settings
END
    set_var COMPOSE_PROFILES "$chosen${kept:+,$kept}"
    set_var SERVER_IP "$server_ip"
    set_var PEER_URL "http://$first:8080"

    # Started before the first one knows of it, it would look for the battery on its own.
    say "Waiting for the first server..."
    i=0
    until health "http://$first:8080" | grep -q '"peer"'; do
        i=$((i + 1)); [ $i -lt 90 ] || fail "The first server didn't go on. Is its window still open?"
        sleep 2
    done
    start
    wait_shared "$(current SHARED_ADDRESS)"
    say ""
    say "Done. This machine now takes over when the first one fails. What is left to do is shown on the"
    say "first server. Give this machine another power source than the first one if you can."
    title "Check (again any time: ./deploy/install.sh check)"
    sleep 12 # the first exchange
    ./deploy/check.sh new
}

# --- Update -------------------------------------------------------------------------------------------

update() {
    [ -f .env ] || fail "Nothing is installed here yet."
    title "Update"
    fetch "$here"
    # The new version of this file does the rest.
    exec sh "$here/deploy/install.sh" updated
}
updated() {
    docker compose pull
    start
    say ""
    say "This server is up to date."
    if [ -n "$(current PEER_URL)" ]; then say "Now update the other one the same way."; fi
}

# --- The menu -----------------------------------------------------------------------------------------

menu() {
    title "Venus Local"
    if [ -f .env ]; then again=" (keeps what you chose before)"; else again=""; fi
    say "  1  Quick setup$again"
    say "  2  Custom setup: every setting by hand"
    say "  3  Add a second server that takes over when this one fails"
    say "  4  This is the second server"
    say "  5  Check my setup"
    say "  6  Update"
    ask choice "Your choice" "$(if [ -f .env ]; then echo 5; else echo 1; fi)"
    case "$choice" in
        1) quick ;; 2) custom ;; 3) second ;; 4) join ;; 5) ./deploy/check.sh ;; 6) update ;;
        *) fail "1 to 6 is expected." ;;
    esac
}

need_docker "$@"
command="${1:-menu}"
[ $# -eq 0 ] || shift
case "$command" in
    menu|quick|custom|second|update|updated) "$command" ;;
    join) join "$@" ;;
    check) ./deploy/check.sh ;;
    *) fail "Usage: ./deploy/install.sh [quick|custom|second|join ADDRESS CODE|check|update]" ;;
esac
