#!/usr/bin/env python3
"""A fake Venus E 3.0 on Control 148, for testing an install end to end without a real battery.

Does what the battery does on the network: resolves the vendor names (through the DNS it is given),
asks for the time over HTTP, uploads over HTTPS, connects to the MQTT broker over TLS, announces itself
and answers status (cd=1) and BMS (cd=14) requests, and answers the local API (JSON-RPC, UDP 30000).

  pip install paho-mqtt
  fake-battery.py [--interval SECONDS]

Run it with the DNS the battery would use, e.g. `docker run --dns <server-ip> ...`.
"""
import argparse, json, socket, ssl, threading, time, urllib.request

import paho.mqtt.client as mqtt

BLE_MAC = "0a1b2c3de4f5"
TOPIC_ID = "a1B2c3D4e5F6g7H8i9J0k1L2"
MODEL = "VNSE3-0"
TIME_HOST = "eu.hamedata.com"
UPLOAD_HOST = "eu.hamedata.com"
MQTT_HOST = "a40nr6osvmmaw-ats.iot.eu-west-3.amazonaws.com"

STATUS = (
    "cd=1,tot_i=842,tot_o=0,ele_d=172,ele_m=842,grd_d=0,grd_m=0,inc_d=0,inc_m=0,grd_f=68,grd_o=0,grd_t=6,"
    "gct_s=0,cel_s=1,cel_p=512,cel_c=100,err_t=800,err_a=1,dev_n=148,grd_y=0,wor_m=1,"
    + ",".join(f"tim_{i}=0|0|0|0|0|0|0" for i in range(9))
    + ",tim_9=0|0|23|59|127|-2200|1,cts_m=0,bac_u=1,tra_a=74,tra_i=0,tra_o=0,htt_p=0,prc_c=0,prc_d=4,"
    "wif_s=31,inc_a=0,set_v=1,mcp_w=2500,mdp_w=800,ct_t=4,phase_t=0,dchrg_t=0,bms_v=114,fc_v=202512040647,"
    "wifi_n=Home,seq_s=1,ctrl_r=0,par=0,gen=0,ble=1,shelly_p=1010,c_ratio=100,udp=1,api=1,net=0,port=30000,"
    "inv_v=117,id=2|0|0|0|0,lk=0,bp=-112,ei=80,eb=0,rp=-112,gp=0,vp=79,bl=1,dod=88,bl_p=0,led=1,as=0,lf=0"
)
BMS = (
    "cd=14,b_ver=114,b_chv=576,b_rci=0,b_rdi=1000,b_soc=100,b_soh=0,b_cap=5120,b_vol=5411,b_cur=-4,b_tem=23,"
    "b_chf=2,b_slf=0,b_cpc=512,b_err=0,b_war=0,b_ret=0,b_ent=2"
)


def log(*parts):
    print(time.strftime("%H:%M:%S"), *parts, flush=True)


def legacy_tls():
    context = ssl.create_default_context()
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE  # the battery accepts the stand-in's self-signed certificate
    context.set_ciphers("DEFAULT:@SECLEVEL=0")
    return context


def cloud_calls(interval):
    query = f"uid=123456789012345678901234&aid={MODEL}&sv=148"
    while True:
        try:
            ip = socket.gethostbyname(TIME_HOST)
            request = urllib.request.Request(f"http://{ip}/app/neng/getDateInfoeu.php?{query}", headers={"Host": TIME_HOST})
            log("time", urllib.request.urlopen(request, timeout=30).read().decode().strip())
            ip = socket.gethostbyname(UPLOAD_HOST)
            request = urllib.request.Request(
                f"https://{ip}/data-upload/v1/venus/{BLE_MAC}", data=b'{"soc":100}', method="POST",
                headers={"Host": UPLOAD_HOST, "Content-Type": "application/json"},
            )
            log("upload", urllib.request.urlopen(request, timeout=30, context=legacy_tls()).status)
        except Exception as e:  # keep going like the battery does
            log("cloud call failed:", e)
        time.sleep(interval)


def broker():
    base = f"marstek_energy/{MODEL}"
    requests, answers = f"{base}/App/{TOPIC_ID}/ctrl", f"{base}/device/{TOPIC_ID}/ctrl"
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=f"mst_{BLE_MAC}")
    client.tls_set_context(legacy_tls())

    def on_connect(c, _userdata, _flags, reason, _props):
        log("broker connected:", reason)
        c.subscribe(requests)
        c.publish(requests, "cd=01")  # the battery announces itself with a poll on its own topic

    def on_message(c, _userdata, message):
        command = message.payload.decode().strip()
        reply = {"cd=01": STATUS, "cd=1": STATUS, "cd=14": BMS}.get(command)
        log("mqtt", command, "->", "answered" if reply else "ignored")
        if reply:
            c.publish(answers, reply)

    client.on_connect, client.on_message = on_connect, on_message
    while True:
        try:
            client.connect(socket.gethostbyname(MQTT_HOST), 8883, keepalive=120)
            client.loop_forever()
        except Exception as e:
            log("broker failed:", e)
            time.sleep(10)


def local_api():
    results = {
        "Marstek.GetDevice": {"device": "VenusE 3.0", "ver": 148, "ble_mac": BLE_MAC, "wifi_mac": "0a1b2c3d4e50"},
        "ES.GetStatus": {"id": 0, "bat_soc": 100, "bat_cap": 5120, "pv_power": 0, "ongrid_power": 0, "offgrid_power": 112},
        "ES.GetMode": {"id": 0, "mode": "UPS", "ongrid_power": 0, "offgrid_power": 112, "bat_soc": 100},
        "Bat.GetStatus": {"id": 0, "soc": 100, "charg_flag": True, "dischrg_flag": True, "bat_temp": 23.0, "bat_capacity": 5120, "rated_capacity": 5120},
        "Wifi.GetStatus": {"id": 0, "ssid": "Home", "rssi": -60, "sta_ip": "", "sta_gate": "", "sta_mask": "", "sta_dns": ""},
    }
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind(("0.0.0.0", 30000))
    while True:
        data, sender = sock.recvfrom(4096)
        try:
            request = json.loads(data)
        except ValueError:
            continue
        method, rid = request.get("method"), request.get("id", 0)
        result = results.get(method)
        if method == "Marstek.GetDevice":
            probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            probe.connect((sender[0], 9))
            result = dict(result, ip=probe.getsockname()[0])
            probe.close()
        reply = {"id": rid, "src": f"{MODEL}-{BLE_MAC}"}
        reply.update({"result": result} if result is not None else {"error": {"code": -32601, "message": "Method not found"}})
        sock.sendto(json.dumps(reply).encode(), sender)
        log("local api", method, "from", sender[0])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--interval", type=int, default=60, help="seconds between time requests and uploads")
    args = parser.parse_args()
    threading.Thread(target=local_api, daemon=True).start()
    threading.Thread(target=broker, daemon=True).start()
    cloud_calls(args.interval)
