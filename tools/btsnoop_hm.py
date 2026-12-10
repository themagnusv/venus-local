#!/usr/bin/env python3
"""Decode Marstek HM frames from an Android btsnoop capture (ATT writes/notifications).

Usage: btsnoop_hm.py capture.cfa [--reveal TEXT ...]
Printable runs in payloads are masked as '*' (length kept) except the strings passed with --reveal,
so captures containing secrets (e.g. a Wi-Fi password) can be inspected without exposing them.
"""
import struct, sys, datetime

def records(path):
    with open(path, 'rb') as f:
        assert f.read(8) == b'btsnoop\0'
        f.read(8)
        while True:
            h = f.read(24)
            if len(h) < 24: return
            orig, incl, flags, drops, ts = struct.unpack('>IIIIq', h)
            yield flags, ts, f.read(incl)

def att_packets(path):
    """(time, direction, opcode, handle, value) with ACL fragments reassembled."""
    pending = {}
    for flags, ts, data in records(path):
        if not data or data[0] != 0x02: continue  # H4 ACL only
        hdr, length = struct.unpack('<HH', data[1:5])
        handle, pb = hdr & 0x0FFF, (hdr >> 12) & 0x3
        sent = (flags & 1) == 0  # 0 = host->controller
        key = (handle, sent)
        body = data[5:5 + length]
        if pb in (0, 2):
            pending[key] = bytearray(body)
        else:
            pending.setdefault(key, bytearray()).extend(body)
        buf = pending[key]
        if len(buf) < 4: continue
        l2len, cid = struct.unpack('<HH', buf[:4])
        if len(buf) - 4 < l2len: continue
        del pending[key]
        if cid != 0x0004: continue
        att = bytes(buf[4:4 + l2len])
        if not att: continue
        t = datetime.datetime(2000, 1, 1) + datetime.timedelta(microseconds=ts - 0x00E03AB44A676000)
        op = att[0]
        if op in (0x12, 0x52, 0x1B, 0x1D) and len(att) >= 3:
            yield t, 'TX' if sent else 'RX', op, struct.unpack('<H', att[1:3])[0], att[3:]

def mask(payload, reveal):
    text = bytearray(payload)
    out, i = [], 0
    while i < len(text):
        hit = next((r for r in reveal if text[i:i + len(r)] == r), None)
        if hit:
            out.append(hit.decode()); i += len(hit); continue
        c = text[i]
        out.append('*' if 0x20 <= c < 0x7F else '.')
        i += 1
    return ''.join(out)

def frames(stream):
    """Yield complete HM frames (cmd, payload) from a byte stream (normal and transition forms)."""
    buf = bytearray()
    for chunk in stream:
        buf.extend(chunk)
        while True:
            while buf and buf[0] != 0x73: buf.pop(0)
            if len(buf) < 4: break
            if buf[2] == 0x23 and buf[1] >= 5: n, kind = buf[1], 'N'
            elif buf[3] == 0x23: n, kind = (buf[1] << 8) | buf[2], 'T'
            else: n, kind = (buf[1] << 8) | buf[2], 'O'
            if n < 5 or n > 4096: buf.pop(0); continue
            if len(buf) < n: break
            f = bytes(buf[:n])
            x = 0
            for b in f[:-1]: x ^= b
            if x != f[-1]: buf.pop(0); continue
            del buf[:n]
            if kind == 'N': yield f[3], f[4:-1], f
            elif kind == 'T': yield f[4], f[5:-1], f
            else: yield f[3], f[4:-1], f

def main():
    path = sys.argv[1]
    reveal = [a.encode() for a in sys.argv[3:]] if len(sys.argv) > 2 and sys.argv[2] == '--reveal' else []
    pkts = list(att_packets(path))
    print(f'{len(pkts)} ATT write/notify packets')
    tx_buf, rx_buf = bytearray(), bytearray()
    for t, d, op, h, v in pkts:
        target = tx_buf if d == 'TX' else rx_buf
        target.extend(v)
        out = list(frames([bytes(target)]))
        if out:
            del target[:len(target)]
            for cmd, payload, raw in out:
                # Hex is shown only for payloads with no printable text, so secrets can't leak through it.
                printable = any(0x20 <= b < 0x7F for b in payload) and len(payload) > 3
                hexs = '(hex hidden: contains text)' if printable else (payload.hex(' ') if len(payload) <= 24 else payload[:24].hex(' ') + ' …')
                print(f'{t:%H:%M:%S.%f}'[:-3], d, f'h=0x{h:04x}', f'cmd=0x{cmd:02x}', f'len={len(payload):3d}', '|', mask(payload, reveal), '|', hexs)

if __name__ == '__main__':
    main()
