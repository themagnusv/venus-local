#!/usr/bin/env python3
"""Two servers, two brokers, one fake battery and an address that moves: everything a real pair does,
on this machine in Docker. Needs only Docker and a built server; takes about seven minutes.

  ./gradlew :server:app:installDist && tools/pair-test/pair-test.py [--keep]
  tools/pair-test/pair-test.py --server IMAGE --address IMAGE     # built images, as in install-test.yml

A "machine" is a container that owns the network; its server, broker and address container join it, so
no Docker runs inside Docker. The installer's own steps for a pair: tools/pair-test.sh, by hand before
a release.

Server A keeps its history in TimescaleDB, server B in SQLite. "Machine off" takes the network away
and kills the containers, so the battery's connection dies without a goodbye, like in a power cut.
"""
import argparse, json, subprocess, sys, tempfile, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
NET, SUBNET = "venus-pair-test", "10.77.0.0/24"
IP = {"a": "10.77.0.11", "b": "10.77.0.12"}
SHARED, DB_IP, BATTERY_IP = "10.77.0.50", "10.77.0.20", "10.77.0.101"
SECRET = "pair-test-secret-0123456789"
BATTERY = "0a1b2c3de4f5"
NAMES = ["eu.hamedata.com", "a40nr6osvmmaw-ats.iot.eu-west-3.amazonaws.com"]
DEVID = "123456789012345678901234"
work = Path(tempfile.mkdtemp(prefix="pair-test-"))
failed = []
images = {"server": "venus-pair-test-server", "address": "venus-pair-test-address"}


def sh(*args, check=True, stdin=None):
    r = subprocess.run(args, capture_output=True, text=True, input=stdin)
    if check and r.returncode:
        raise RuntimeError(f"{' '.join(args)}\n{r.stdout}{r.stderr}")
    return r.stdout


def name(part):
    return f"pair-test-{part}"


def run(part, *args):
    sh("docker", "run", "-d", "--name", name(part), *args)


def api(server, path, body=None, method=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(f"http://{IP[server]}:8080{path}", data=data, method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=5) as r:
        text = r.read().decode()
        return json.loads(text) if text else None


def quiet(call, default=None):
    try:
        return call()
    except Exception:
        return default


def until(what, check, seconds=60, must=True):
    start = time.time()
    while time.time() - start < seconds:
        value = quiet(check)
        if value:
            print(f"  ok   {what} ({time.time() - start:.0f} s)", flush=True)
            return value
        time.sleep(0.5)
    expect(what, False)
    if must:
        raise SystemExit("can't go on without it")


def expect(what, ok, detail=""):
    print(f"  {'ok  ' if ok else 'FAIL'} {what} {'' if ok else detail}", flush=True)
    if not ok:
        failed.append(what)


def step(text):
    print(f"\n{text}", flush=True)


def start_server(s):
    other = "b" if s == "a" else "a"
    database = ["-e", f"DATABASE_URL=jdbc:postgresql://{DB_IP}:5432/venus", "-e", "DATABASE_PASSWORD=venus"] if s == "a" else []
    run(f"{s}-server", "--network", f"container:{name(s)}", "-v", f"{work}/{s}/data:/data", "-v", f"{work}/{s}/certs:/certs",
        "-e", "TZ=Europe/Kyiv", "-e", "MQTT_PORT=0", "-e", "MQTT_BROKER=tcp://127.0.0.1:1883", "-e", f"LAN_SUBNET={SUBNET}",
        "-e", f"PEER_URL=http://{IP[other]}:8080", "-e", f"PEER_SECRET={SECRET}", *database, images["server"])


def start_broker(s):
    until(f"{s.upper()}: certificate", lambda: (work / s / "certs/mqtt-cert.pem").exists())
    run(f"{s}-broker", "--network", f"container:{name(s)}", "-v", f"{ROOT}/server/docker/mosquitto.conf:/mosquitto/config/mosquitto.conf:ro",
        "-v", f"{work}/{s}/certs:/certs:ro", "eclipse-mosquitto:2.0.21")


def start_address(s):
    other = "b" if s == "a" else "a"
    run(f"{s}-address", "--init", "--network", f"container:{name(s)}", "--cap-add", "NET_ADMIN", "--cap-add", "NET_BROADCAST", "--cap-add", "NET_RAW",
        "-e", f"SHARED_ADDRESS={SHARED}", "-e", f"SERVER_IP={IP[s]}", "-e", f"PEER_URL=http://{IP[other]}:8080", images["address"])


def stop_address(s):
    sh("docker", "stop", name(f"{s}-address"))
    sh("docker", "rm", name(f"{s}-address"))


def machine_on(s):
    run(s, "--network", NET, "--ip", IP[s], "--cap-add", "NET_ADMIN", "alpine:3", "sleep", "infinity")
    start_server(s)
    start_broker(s)
    start_address(s)


def machine_off(s):
    sh("docker", "exec", name(s), "ip", "link", "set", "eth0", "down")
    sh("docker", "rm", "-f", *[name(f"{s}-{part}") for part in ("server", "broker", "address")], name(s))


def holds(s):
    return f" {SHARED}/" in sh("docker", "exec", name(s), "ip", "-4", "-o", "addr", "show")


def active(s):
    return api(s, "/api/v2/server")["peer"]["batteriesHere"]


def psql(sql):
    return sh("docker", "exec", "-i", name("db"), "psql", "-U", "venus", "-d", "venus", "-At", "-v", "ON_ERROR_STOP=1", stdin=sql)


def rows(s):
    """Every reading by its millisecond, and every event, as each store has them."""
    if s == "a":
        samples = psql("SELECT floor(extract(epoch FROM ts) * 1000)::bigint FROM sample;").split()
        events = psql("SELECT uid || '|' || kind FROM event;").split("\n")
    else:
        out = sh("docker", "run", "--rm", "-v", f"{work}/b/data:/data", "--entrypoint", "python", "venus-pair-test-battery", "-c",
                 "import sqlite3,json;c=sqlite3.connect('/data/history.db');"
                 "print(json.dumps([[r[0] for r in c.execute('SELECT ts FROM sample')],[r[0] for r in c.execute(\"SELECT uid||'|'||kind FROM event\")]]))")
        samples, events = json.loads(out)
    return [int(t) for t in samples], sorted(e for e in events if e)


def battery_log(word):
    return [line for line in sh("docker", "logs", name("battery")).split("\n") if word in line]


def last_reading_age(s):
    latest = api(s, "/api/v1/devices")[0]["latest"]["ts"]
    return time.time() - __import__("datetime").datetime.fromisoformat(latest.replace("Z", "+00:00")).timestamp()


def scenario():
    step("Server A has the battery and its history; server B joins with nothing")
    run("db", "--network", NET, "--ip", DB_IP, "-e", "POSTGRES_DB=venus", "-e", "POSTGRES_USER=venus", "-e", "POSTGRES_PASSWORD=venus", "timescale/timescaledb:latest-pg17")
    machine_on("a")
    until("A holds the shared address", lambda: holds("a"), 120)
    # The very first server has to be listening when a battery announces itself; later ones learn of it from the other.
    until("A listens on its broker", lambda: "recording all topics" in sh("docker", "logs", name("a-server")))
    run("battery", "--network", NET, "--ip", BATTERY_IP, *[f"--add-host={n}:{SHARED}" for n in NAMES], "venus-pair-test-battery")
    until("A finds and records the battery", lambda: api("a", "/api/v1/devices")[0]["latest"], 90)
    psql(f"INSERT INTO sample (device_id, ts, soc, activity) SELECT '{BATTERY}', now() - interval '1 day' - i * interval '15 s', 50, 'Standby' FROM generate_series(1, 20000) i;")
    until("A controls it", lambda: api("a", f"/api/v2/devices/{BATTERY}/name", {"name": "Garage"}, "PUT"), 70)
    asked = len(battery_log("local api"))
    machine_on("b")
    until("B answers", lambda: api("b", "/api/v1/health"))
    until("B has A's whole history", lambda: api("b", "/api/v1/devices")[0]["name"] == "Garage" and not api("b", "/api/v2/server")["peer"]["catchingUp"], 60)
    until("A is active, B isn't", lambda: active("a") and not active("b"), 40)
    expect("the address stayed on A", holds("a") and not holds("b"))
    upload = json.dumps({"devid": DEVID, "content": "wm=1;ss=home;pw=secret;time=1"}).encode()
    urllib.request.urlopen(urllib.request.Request(f"http://{IP['a']}/external-services/api/v2/devices/backup-configs", data=upload, method="POST", headers={"Content-Type": "application/json"}), timeout=5)
    until("a backup saved on A is on B", lambda: (work / "b/data/backups" / f"{DEVID}.txt").exists() or "pw=secret" in sh("docker", "exec", name("b-server"), "cat", f"/data/backups/{DEVID}.txt"), 30)  # A may first have to notice that B is there: it looks every 10 s
    try:
        api("b", f"/api/v1/devices/{BATTERY}/mqtt", {"payload": "cd=01"})
        expect("B refuses a change while the battery is on A", False)
    except urllib.error.HTTPError as e:
        expect("B refuses a change while the battery is on A", e.code == 409, str(e.code))

    step("A loses power; the address moves to B")
    machine_off("a")
    until("the address is on B", lambda: holds("b"), 60)
    until("the battery is on B", lambda: active("b") and last_reading_age("b") < 15, 300)
    until("B controls it", lambda: api("b", f"/api/v2/devices/{BATTERY}/name", {"name": "Cellar"}, "PUT"), 70)

    step("A comes back; the address stays on B")
    machine_on("a")
    until("A answers", lambda: api("a", "/api/v1/health"))
    until("A has what B recorded, and B's new name", lambda: api("a", "/api/v1/devices")[0]["name"] == "Cellar" and last_reading_age("a") < 40, 120)
    time.sleep(15)  # long enough for A to claim it, if it did
    expect("B keeps the address and the battery", holds("b") and not holds("a") and active("b") and not active("a"))

    step("Only B's server restarts (an update); the battery stays on B's broker")
    connections = len(battery_log("broker connected"))
    sh("docker", "rm", "-f", name("b-server"))
    start_server("b")
    until("B answers", lambda: api("b", "/api/v1/health"))
    until("B is active again", lambda: active("b") and last_reading_age("b") < 15, 120)
    expect("the battery never reconnected", len(battery_log("broker connected")) == connections)

    step("Back to A on purpose: the address moves while both run")
    stop_address("b")
    until("the address is on A", lambda: holds("a"), 60)
    start_address("b")
    until("the battery is on A", lambda: active("a") and not active("b") and last_reading_age("a") < 15, 300)

    step("Both lose power and come back together")
    machine_off("a")
    machine_off("b")
    time.sleep(5)
    machine_on("b")
    machine_on("a")
    until("exactly one holds the address", lambda: holds("a") != holds("b"), 120)
    until("the battery is on that one", lambda: active("a") == holds("a") and active("b") == holds("b") and holds("a") != holds("b") and last_reading_age("a" if holds("a") else "b") < 15, 300)
    time.sleep(12)

    step("What is left")
    (sa, ea), (sb, eb) = rows("a"), rows("b")
    young = max(sa + sb) - 30_000  # the newest may not have crossed yet
    missing = {t for t in sa if t < young} ^ {t for t in sb if t < young}
    expect(f"the same {len(sa)} readings on both", not missing and len(sa) > 20_000, f"{len(missing)} differ")
    expect("no reading twice", len(sa) == len(set(sa)) and len(sb) == len(set(sb)))
    expect(f"the same {len(ea)} events on both", ea == eb, f"{set(ea) ^ set(eb)}")
    kinds = [e.split("|")[1] for e in ea]
    expect("no false offline or grid alert", not {"Offline", "GridLost"} & set(kinds), str(kinds))
    print(f"       events: {kinds}")
    expect("the local API wasn't asked again after the first search", len(battery_log("local api")) == asked, str(battery_log("local api")[asked:]))


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--keep", action="store_true", help="leave the containers running")
    parser.add_argument("--server", help="a server image, instead of the one built here with installDist")
    parser.add_argument("--address", help="a venus-address image, instead of building deploy/address")
    args = parser.parse_args()
    cleanup()
    if args.server:
        images["server"] = args.server
    else:
        sh("docker", "build", "-q", "-t", images["server"], "-f", f"{ROOT}/tools/pair-test/Dockerfile.server", str(ROOT))
    if args.address:
        images["address"] = args.address
    else:
        sh("docker", "build", "-q", "-t", images["address"], f"{ROOT}/deploy/address")
    sh("docker", "build", "-q", "-t", "venus-pair-test-battery", "-f", f"{ROOT}/tools/pair-test/Dockerfile.battery", str(ROOT))
    sh("docker", "network", "create", "--subnet", SUBNET, NET)
    try:
        scenario()
    finally:
        for part in ("a-server", "b-server", "a-broker", "b-broker", "a-address", "b-address", "battery"):
            r = subprocess.run(["docker", "logs", name(part)], capture_output=True, text=True)
            Path(work / f"{part}.log").write_text(r.stdout + r.stderr)
        print(f"\nlogs in {work}")
        if not args.keep:
            cleanup()
    print("\nFAILED: " + ", ".join(failed) if failed else "\nall good")
    sys.exit(1 if failed else 0)


def cleanup():
    names = [n for n in sh("docker", "ps", "-a", "--format", "{{.Names}}").split() if n.startswith("pair-test-")]
    if names:
        sh("docker", "rm", "-f", *names)
    sh("docker", "network", "rm", NET, check=False)


if __name__ == "__main__":
    main()
