#!/usr/bin/env python3
"""Minimal Marstek Open API client (JSON-RPC over UDP)."""
import json, socket, sys

def call(host, method, params=None, port=30000, timeout=4):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind(("", port))
    s.settimeout(timeout)
    req = {"id": 1, "method": method, "params": params or {"id": 0}}
    s.sendto(json.dumps(req).encode(), (host, port))
    try:
        while True:
            data, addr = s.recvfrom(65535)
            if addr[0] == host:
                return json.loads(data)
    except socket.timeout:
        return {"error": "timeout"}
    finally:
        s.close()

if __name__ == "__main__":
    host, method = sys.argv[1], sys.argv[2]
    params = json.loads(sys.argv[3]) if len(sys.argv) > 3 else None
    print(json.dumps(call(host, method, params), indent=2))
