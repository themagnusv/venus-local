#!/bin/sh
# Writes keepalived's configuration from the container's settings and runs it.
set -eu

: "${SHARED_ADDRESS:?set it in .env}" "${SERVER_IP:?set it in .env}"
peer=$(printf '%s' "${PEER_URL:-}" | sed 's|^[a-z]*://||; s|[:/].*||')

# The network interface with this machine's address, and that network's size.
found=$(ip -4 -o addr show | awk -v ip="$SERVER_IP" '{ split($4, a, "/"); if (a[1] == ip) { print $2, a[2]; exit } }')
[ -n "$found" ] || { echo "SERVER_IP=$SERVER_IP isn't an address of this machine" >&2; sleep 10; exit 1; }
interface=${found% *}
prefix=${found#* }

# Without a second server (it was taken out) the address just stays here.
if [ -n "$peer" ]; then peers="unicast_src_ip $SERVER_IP
    unicast_peer { $peer }"; else peers=""; fi

mkdir -p /etc/keepalived
cat > /etc/keepalived/keepalived.conf <<END
global_defs {
    enable_script_security
    script_user root
}
vrrp_script venus {
    script "/check.sh"
    interval 5
    timeout 4
    fall 12     # a minute: an update of the server must not move the battery
    rise 2
}
vrrp_instance venus {
    # Neither is the main one: the address stays where it is until that machine fails.
    state BACKUP
    nopreempt
    interface $interface
    # Has to differ from other such groups on the network.
    virtual_router_id ${SHARED_ADDRESS##*.}
    priority 100
    advert_int 1
    $peers
    virtual_ipaddress { $SHARED_ADDRESS/$prefix }
    track_script { venus }
}
END

# The battery's names on the shared address, so the router needs only that one as its DNS server.
# Without the dns profile the user's own DNS does it.
case ",${COMPOSE_PROFILES:-}," in *,dns,*)
    set --
    for name in marstekcloud.com hamedata.com "$BATTERY_MQTT_HOST"; do
        # "local": no IPv6 address, the battery then uses this one.
        set -- "$@" "--address=/$name/$SHARED_ADDRESS" "--local=/$name/"
    done
    for server in $UPSTREAM_DNS; do set -- "$@" "--server=$server"; done
    # bind-dynamic: only this address, and only while it is here; others may have port 53 elsewhere.
    (while :; do
        dnsmasq --keep-in-foreground --conf-file=/dev/null --no-resolv --no-hosts --cache-size=1000 --local-ttl=60 \
            --user=root --bind-dynamic --listen-address="$SHARED_ADDRESS" "$@" || true
        sleep 2
    done) &
esac

exec keepalived --dont-fork --log-console --log-detail
