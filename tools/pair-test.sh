#!/bin/bash
# Two empty machines (containers with their own Docker) become a pair the way a user does it: quick
# setup on the first, "Add a second server", the line it shows on the second. Then a fake battery uses
# the shared address, the first machine loses power, and the battery has to be on the second.
#
# By hand, before a release that changes the installer: it runs Docker inside Docker, which not every
# machine does well. The takeover itself is tested on every push by tools/pair-test/pair-test.py.
#
#   tools/pair-test.sh [IMAGE_TAG]     images venus-local, venus-web (this tag) and venus-address:1 must exist
#   KEEP=1 leaves the machines running for a look; clean up with: tools/pair-test.sh --clean
set -euo pipefail
cd "$(dirname "$0")/.."
TAG=${1:-latest}
IMAGES=ghcr.io/themagnusv
NET=venus-pair-test
A=10.213.77.10 B=10.213.77.11 SHARED=10.213.77.250
work=$(mktemp -d)

clean() { docker rm -fv vp-a vp-b vp-battery vp-pull >/dev/null 2>&1 || true; docker network rm $NET >/dev/null 2>&1 || true; }
if [ "$TAG" = --clean ]; then clean; exit; fi
finish() {
    status=$?
    if [ $status -ne 0 ]; then
        tail -n 40 "$work"/*.log || true
        for m in vp-a vp-b; do echo "== $m"; docker exec $m sh -c 'docker ps -a; docker logs --tail 25 venus-local-address; docker logs --tail 12 venus-local-mqtt; docker logs --tail 15 venus-local' 2>&1 || true; done
        docker logs --tail 15 vp-battery 2>&1 || true
        sudo -n dmesg 2>/dev/null | grep -i 'apparmor="DENIED"' | tail -n 5 || true
    fi
    [ -n "${KEEP:-}" ] || clean
    rm -rf "$work"
    exit $status
}
trap finish EXIT
step() { printf '\n== %s (%ss)\n' "$*" "$SECONDS"; }
wait_for() { # wait_for SECONDS "what" command...
    local until=$((SECONDS + $1)) what=$2; shift 2
    until "$@" >/dev/null 2>&1; do [ $SECONDS -lt $until ] || { echo "Not in time: $what" >&2; return 1; }; sleep 1; done
    echo "$what: ok"
}
token() { docker exec vp-a sed -n 's/^API_TOKEN=//p' /venus/.env; }
api() { docker exec "$1" curl -fsS -m 3 -H "Authorization: Bearer $TOKEN" "http://$2:8080$3"; }

clean
step "Two machines"
printf 'FROM docker:28-dind\nRUN apk add --no-cache curl iproute2\n' | docker build -q -t venus-test-machine - >/dev/null
docker network create --subnet 10.213.77.0/24 $NET >/dev/null
for m in "vp-a $A" "vp-b $B"; do
    set -- $m
    docker run -d --privileged --name "$1" --hostname "$1" --network $NET --ip "$2" -e DOCKER_TLS_CERTDIR= venus-test-machine >/dev/null
done
printf 'FROM python:3-alpine\nRUN pip install -q paho-mqtt\n' | docker build -q -t venus-fake-battery - >/dev/null
docker save "$IMAGES/venus-local:$TAG" "$IMAGES/venus-web:$TAG" $IMAGES/venus-address:1 -o "$work/images.tar"
# The others come through an empty Docker: the store of a used one can lack layers, and what it saves then doesn't load.
docker run -d --privileged --name vp-pull -e DOCKER_TLS_CERTDIR= venus-test-machine >/dev/null
wait_for 40 "Docker for the images" docker exec vp-pull docker info
docker exec vp-pull sh -c 'docker pull -q eclipse-mosquitto:2.0.21 && docker pull -q coredns/coredns:1.15.0' >/dev/null
docker exec vp-pull docker save eclipse-mosquitto:2.0.21 coredns/coredns:1.15.0 > "$work/others.tar"
docker rm -fv vp-pull >/dev/null
prepare() {
    wait_for 40 "$1: Docker" docker exec "$1" docker info
    docker exec -i "$1" docker load -q < "$work/images.tar" >/dev/null
    docker exec -i "$1" docker load -q < "$work/others.tar" >/dev/null
    docker exec "$1" mkdir /venus
    tar -c deploy docker-compose.yml .env.example server/docker | docker exec -i "$1" tar -x -C /venus
    docker exec "$1" sed -i "s/^#VENUS_TAG=.*/VENUS_TAG=$TAG/" /venus/.env.example
}
prepare vp-a & one=$!; prepare vp-b & two=$!; wait $one; wait $two

step "First server: quick setup"
printf '1\ny\nsecret-pass-1\nsecret-pass-1\n' | docker exec -i vp-a /venus/deploy/install.sh > "$work/first.log" 2>&1
TOKEN=$(token)
grep -q "Set the DNS server to $A" "$work/first.log"

step "Second server"
printf '3\n1\ny\n' | docker exec -i vp-a /venus/deploy/install.sh > "$work/second.log" 2>&1 & adding=$!
wait_for 60 "The line for the second machine" grep -q ' join ' "$work/second.log"
line=$(grep -o 'join [0-9.]* [0-9a-f]*$' "$work/second.log")
printf '4\ncurl -fsSL https://example/install.sh | sh -s -- %s\ny\n' "$line" | docker exec -i vp-b /venus/deploy/install.sh > "$work/join.log" 2>&1
wait $adding
cat "$work/second.log" "$work/join.log"
grep -q "Set the DNS server to $SHARED" "$work/second.log"
grep -q '\[  ok  \] The other server is reached' "$work/join.log"
[ "$(docker exec vp-b sed -n 's/^API_TOKEN=//p' /venus/.env)" = "$TOKEN" ]
[ "$(docker exec vp-a sha256sum /venus/certs/server.p12)" = "$(docker exec vp-b sha256sum /venus/certs/server.p12)" ]
# The code is used up.
! docker exec vp-b docker run --rm "$IMAGES/venus-local:$TAG" join "http://$A:8080" "${line##* }" "$B" 2>/dev/null

step "A battery on the shared address"
on() { docker exec "$1" ip -4 -o addr show | grep -q " $SHARED/"; }
on vp-a
docker run -d --name vp-battery --network $NET --dns $SHARED -v "$PWD/tools/fake-battery.py:/fake.py:ro" venus-fake-battery python -u /fake.py --interval 10 >/dev/null
here() { api "$1" localhost /api/v2/server | grep -q '"batteriesHere":true'; }
online() { api vp-b "$1" /api/v2/devices | grep -q '"online":true'; }
wait_for 90 "The battery is recorded" online $SHARED
here vp-a
wait_for 30 "The second server has it too" sh -c "docker exec vp-b curl -fsS -H 'Authorization: Bearer $TOKEN' http://localhost:8080/api/v1/devices | grep -q 0a1b2c3de4f5"

step "The first machine loses power"
docker kill vp-a >/dev/null
wait_for 30 "The address moved" on vp-b
wait_for 120 "The battery is on the second server" here vp-b
wait_for 60 "It answers there" online $SHARED

step "It comes back"
docker start vp-a >/dev/null
wait_for 90 "The first server runs" api vp-a localhost /api/v2/server
sleep 15
on vp-b
! on vp-a
here vp-b
echo; echo "Passed in $SECONDS s"
