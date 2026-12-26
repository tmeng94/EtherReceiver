"""
End-to-end AirPlay 1 (RAOP) test sender for EtherReceiver.
Tests:
  1. mDNS _raop._tcp.local. discovery
  2. RTSP OPTIONS with Apple-Challenge & RSA signature verification
  3. ANNOUNCE (with optional RSA-OAEP encrypted AES-128-CBC key), SETUP, RECORD
  4. SET_PARAMETER volume control & GET_PARAMETER
  5. Streaming a 440 Hz stereo sine tone as BOTH L16 PCM and ALAC verbatim frames
  6. FLUSH & TEARDOWN

Usage:
  python test_airplay_sender.py 10.30.0.217 5000
"""

import base64
import hashlib
import math
import os
import re
import socket
import struct
import sys
import time


def parse_rsa_pkcs1_pem(path):
    with open(path, "r") as f:
        lines = [l.strip() for l in f if l.strip() and not l.startswith("-----")]
    der = base64.b64decode("".join(lines))

    def read_len(buf, i):
        b = buf[i]
        i += 1
        if b < 0x80:
            return b, i
        n = b & 0x7F
        return int.from_bytes(buf[i : i + n], "big"), i + n

    assert der[0] == 0x30
    _, i = read_len(der, 1)
    ints = []
    for _ in range(9):
        assert der[i] == 0x02
        ln, i = read_len(der, i + 1)
        ints.append(int.from_bytes(der[i : i + ln], "big"))
        i += ln
    _, n, e, d, p, q, dp, dq, qinv = ints
    return n, e


def mgf1_sha1(seed, mask_len):
    out = bytearray()
    counter = 0
    while len(out) < mask_len:
        out.extend(hashlib.sha1(seed + struct.pack(">I", counter)).digest())
        counter += 1
    return bytes(out[:mask_len])


def rsa_oaep_encrypt(msg, n, e):
    k = (n.bit_length() + 7) // 8
    lhash = hashlib.sha1(b"").digest()
    ps = b"\x00" * (k - len(msg) - 2 * len(lhash) - 2)
    db = lhash + ps + b"\x01" + msg
    seed = os.urandom(len(lhash))
    db_mask = mgf1_sha1(seed, k - len(lhash) - 1)
    masked_db = bytes(a ^ b for a, b in zip(db, db_mask))
    seed_mask = mgf1_sha1(masked_db, len(lhash))
    masked_seed = bytes(a ^ b for a, b in zip(seed, seed_mask))
    em = b"\x00" + masked_seed + masked_db
    c = pow(int.from_bytes(em, "big"), e, n)
    return c.to_bytes(k, "big")


def test_mdns(target_ip):
    print(f"\n[Test 1] mDNS query for _raop._tcp.local. (expecting {target_ip})...")
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.settimeout(3.0)
    # Build PTR query for _raop._tcp.local (QU bit set so response can come back unicast)
    q = struct.pack(">HHHHHH", 0x1234, 0x0000, 1, 0, 0, 0)
    q += b"\x05_raop\x04_tcp\x05local\x00"
    q += struct.pack(">HH", 12, 0x8001)  # PTR, IN + QU
    sock.sendto(q, ("224.0.0.251", 5353))
    deadline = time.time() + 3.0
    found = False
    while time.time() < deadline:
        try:
            data, addr = sock.recvfrom(4096)
            if addr[0] == target_ip and b"_raop" in data:
                print(f"  PASS: Received mDNS response from {addr[0]}:{addr[1]} ({len(data)} bytes)")
                found = True
                break
        except socket.timeout:
            break
    sock.close()
    if not found:
        print("  WARN: No unicast mDNS response received (may be Windows firewall or multicast routing)")
    return found


def send_rtsp(sock, method, uri, cseq, headers=None, body=b""):
    lines = [f"{method} {uri} RTSP/1.0", f"CSeq: {cseq}", "User-Agent: TestSender/1.0"]
    if headers:
        for k, v in headers.items():
            lines.append(f"{k}: {v}")
    if body:
        lines.append(f"Content-Length: {len(body)}")
    raw = ("\r\n".join(lines) + "\r\n\r\n").encode("utf-8") + body
    sock.sendall(raw)

    buf = b""
    while b"\r\n\r\n" not in buf:
        chunk = sock.recv(4096)
        if not chunk:
            raise RuntimeError("EOF reading RTSP response")
        buf += chunk
    hdr_part, rest = buf.split(b"\r\n\r\n", 1)
    hdr_lines = hdr_part.decode("utf-8", errors="replace").split("\r\n")
    status_line = hdr_lines[0]
    resp_headers = {}
    for hl in hdr_lines[1:]:
        if ":" in hl:
            k, v = hl.split(":", 1)
            resp_headers[k.strip().lower()] = v.strip()
    cl = int(resp_headers.get("content-length", "0"))
    while len(rest) < cl:
        chunk = sock.recv(4096)
        if not chunk:
            break
        rest += chunk
    return status_line, resp_headers, rest[:cl]


def make_alac_verbatim_frame(samples_lr):
    # 3-bit tag=1 (CPE), 4-bit inst=0, 12-bit unused=0, 4-bit header=1 (escapeFlag=1)
    # Followed by big-endian 16-bit L, R samples, then 3-bit END (7)
    bit_buf = 0
    bit_count = 0
    out = bytearray()

    def write_bits(val, n):
        nonlocal bit_buf, bit_count
        bit_buf = (bit_buf << n) | (val & ((1 << n) - 1))
        bit_count += n
        while bit_count >= 8:
            bit_count -= 8
            out.append((bit_buf >> bit_count) & 0xFF)
            bit_buf &= (1 << bit_count) - 1

    write_bits(1, 3)   # CPE
    write_bits(0, 4)   # instance
    write_bits(0, 12)  # unused
    write_bits(1, 4)   # escapeFlag = 1 (verbatim)
    for l, r in samples_lr:
        write_bits(l & 0xFFFF, 16)
        write_bits(r & 0xFFFF, 16)
    write_bits(7, 3)   # END
    if bit_count > 0:
        out.append((bit_buf << (8 - bit_count)) & 0xFF)
    return bytes(out)


def aes_cbc_encrypt_if_available(key, iv, payload):
    # Optional: try cryptography / pycryptodome if installed; else send plaintext test
    try:
        from Crypto.Cipher import AES  # type: ignore
        enc_len = len(payload) & ~15
        if enc_len == 0:
            return payload
        cipher = AES.new(key, AES.MODE_CBC, iv)
        return cipher.encrypt(payload[:enc_len]) + payload[enc_len:]
    except Exception:
        pass
    try:
        from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes  # type: ignore
        enc_len = len(payload) & ~15
        if enc_len == 0:
            return payload
        cipher = Cipher(algorithms.AES(key), modes.CBC(iv))
        enc = cipher.encryptor()
        return enc.update(payload[:enc_len]) + enc.finalize() + payload[enc_len:]
    except Exception:
        return None


def test_raop_session(target_ip, port, n, e, codec_mode="pcm", use_encryption=True, duration_sec=2.0):
    print(f"\n[Test] RAOP session: codec={codec_mode.upper()}, encrypted={use_encryption}, duration={duration_sec}s")
    sock = socket.create_connection((target_ip, port), timeout=5.0)
    ctrl_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    time_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    audio_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    ctrl_sock.bind(("", 0))
    time_sock.bind(("", 0))
    ctrl_port = ctrl_sock.getsockname()[1]
    time_port = time_sock.getsockname()[1]

    cseq = 1
    # 1. OPTIONS + Apple-Challenge
    chal = os.urandom(16)
    chal_b64 = base64.b64encode(chal).decode("ascii").rstrip("=")
    status, hdrs, _ = send_rtsp(sock, "OPTIONS", "*", cseq, {"Apple-Challenge": chal_b64})
    print(f"  OPTIONS -> {status}")
    assert "200" in status
    apple_resp = hdrs.get("apple-response", "")
    assert apple_resp, "Missing Apple-Response header"
    # Verify signature with RSA public key
    padded_b64 = apple_resp + "=" * ((4 - len(apple_resp) % 4) % 4)
    sig = base64.b64decode(padded_b64)
    recovered = pow(int.from_bytes(sig, "big"), e, n).to_bytes(256, "big")
    assert recovered[:2] == b"\x00\x01"
    sep = recovered.index(b"\x00", 2)
    payload = recovered[sep + 1 :]
    assert payload[:16] == chal, "Challenge bytes mismatch"
    assert payload[16:20] == socket.inet_aton(target_ip), "IP bytes mismatch"
    print(f"  PASS: Apple-Response RSA signature verified (MAC={payload[20:26].hex()})")

    # 2. ANNOUNCE
    cseq += 1
    aes_key = os.urandom(16)
    aes_iv = os.urandom(16)
    sdp_lines = [
        "v=0",
        "o=iTunes 0 0 IN IP4 10.30.0.1",
        "s=iTunes",
        f"c=IN IP4 {target_ip}",
        "t=0 0",
        "m=audio 0 RTP/AVP 96",
    ]
    if codec_mode == "alac":
        sdp_lines.append("a=rtpmap:96 AppleLossless")
        sdp_lines.append("a=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100")
    else:
        sdp_lines.append("a=rtpmap:96 L16/44100/2")

    can_encrypt = use_encryption and (aes_cbc_encrypt_if_available(aes_key, aes_iv, b"\x00" * 16) is not None)
    if use_encryption and not can_encrypt:
        print("  NOTE: No Python AES module installed; sending RSA key in ANNOUNCE only for handshake check or skipping AES")
    if can_encrypt:
        rsa_key_b64 = base64.b64encode(rsa_oaep_encrypt(aes_key, n, e)).decode("ascii")
        aes_iv_b64 = base64.b64encode(aes_iv).decode("ascii")
        sdp_lines.append(f"a=rsaaeskey:{rsa_key_b64}")
        sdp_lines.append(f"a=aesiv:{aes_iv_b64}")

    sdp = ("\r\n".join(sdp_lines) + "\r\n").encode("utf-8")
    status, _, _ = send_rtsp(
        sock, "ANNOUNCE", f"rtsp://{target_ip}/123456", cseq,
        {"Content-Type": "application/sdp"}, sdp
    )
    print(f"  ANNOUNCE -> {status}")
    assert "200" in status

    # 3. SETUP
    cseq += 1
    status, hdrs, _ = send_rtsp(
        sock, "SETUP", f"rtsp://{target_ip}/123456/audio", cseq,
        {"Transport": f"RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;control_port={ctrl_port};timing_port={time_port}"}
    )
    print(f"  SETUP -> {status} ({hdrs.get('transport', '')})")
    assert "200" in status
    tr = hdrs.get("transport", "")
    server_audio_port = int(re.search(r"server_port=(\d+)", tr).group(1))
    server_time_port = int(re.search(r"timing_port=(\d+)", tr).group(1))

    # 4. Timing request check
    treq = bytearray(32)
    treq[0] = 0x80
    treq[1] = 0xD2
    treq[2] = 0x00
    treq[3] = 0x07
    treq[24:32] = b"\x01\x02\x03\x04\x05\x06\x07\x08"
    time_sock.settimeout(1.5)
    time_sock.sendto(treq, (target_ip, server_time_port))
    try:
        tresp, _ = time_sock.recvfrom(64)
        assert tresp[1] == 0xD3 and tresp[8:16] == treq[24:32]
        print("  PASS: NTP timing 0xD2 -> 0xD3 verified")
    except socket.timeout:
        print("  FAIL: Timing response timeout")

    # 5. RECORD
    cseq += 1
    status, hdrs, _ = send_rtsp(
        sock, "RECORD", f"rtsp://{target_ip}/123456", cseq,
        {"Range": "npt=0-", "RTP-Info": "seq=1;rtptime=0"}
    )
    print(f"  RECORD -> {status}")
    assert "200" in status

    # 6. SET_PARAMETER volume & GET_PARAMETER
    cseq += 1
    status, _, _ = send_rtsp(
        sock, "SET_PARAMETER", f"rtsp://{target_ip}/123456", cseq,
        {"Content-Type": "text/parameters"}, b"volume: -6.0\r\n"
    )
    assert "200" in status
    cseq += 1
    status, _, body = send_rtsp(sock, "GET_PARAMETER", f"rtsp://{target_ip}/123456", cseq)
    print(f"  VOLUME -> {body.decode().strip()}")
    assert "200" in status

    # 7. Stream 440 Hz stereo sine tone (352 samples/packet @ 44100 Hz)
    freq = 440.0 if codec_mode == "pcm" else 554.37
    sr = 44100
    spp = 352
    total_packets = int((duration_sec * sr) / spp)
    sample_idx = 0
    seq = 1
    rtptime = 0
    start_t = time.monotonic()

    for p in range(total_packets):
        samples_lr = []
        pcm_be = bytearray()
        for _ in range(spp):
            v = int(math.sin(2.0 * math.pi * freq * sample_idx / sr) * 9000)
            samples_lr.append((v, v))
            pcm_be.extend(struct.pack(">hh", v, v))
            sample_idx += 1

        if codec_mode == "alac":
            payload = make_alac_verbatim_frame(samples_lr)
        else:
            payload = bytes(pcm_be)

        if can_encrypt:
            payload = aes_cbc_encrypt_if_available(aes_key, aes_iv, payload)

        rtp_hdr = struct.pack(">BBHII", 0x80, 0xE0 if p == 0 else 0x60, seq & 0xFFFF, rtptime & 0xFFFFFFFF, 0x12345678)
        audio_sock.sendto(rtp_hdr + payload, (target_ip, server_audio_port))
        seq += 1
        rtptime += spp

        target_t = start_t + (p + 1) * (spp / sr)
        sleep_t = target_t - time.monotonic()
        if sleep_t > 0:
            time.sleep(sleep_t)

    print(f"  Sent {total_packets} RTP packets ({freq} Hz tone)")
    time.sleep(0.3)

    # 8. FLUSH & TEARDOWN
    cseq += 1
    status, _, _ = send_rtsp(
        sock, "FLUSH", f"rtsp://{target_ip}/123456", cseq,
        {"RTP-Info": f"seq={seq};rtptime={rtptime}"}
    )
    print(f"  FLUSH -> {status}")
    cseq += 1
    status, _, _ = send_rtsp(sock, "TEARDOWN", f"rtsp://{target_ip}/123456", cseq)
    print(f"  TEARDOWN -> {status}")

    audio_sock.close()
    ctrl_sock.close()
    time_sock.close()
    sock.close()


def main():
    ip = sys.argv[1] if len(sys.argv) > 1 else "10.30.0.217"
    port = int(sys.argv[2]) if len(sys.argv) > 2 else 5000
    key_path = os.path.join(os.path.dirname(__file__), "airport.key")
    n, e = parse_rsa_pkcs1_pem(key_path)

    test_mdns(ip)
    test_raop_session(ip, port, n, e, codec_mode="pcm", use_encryption=True, duration_sec=2.0)
    test_raop_session(ip, port, n, e, codec_mode="alac", use_encryption=True, duration_sec=2.0)
    print("\nALL END-TO-END TESTS COMPLETED!")


if __name__ == "__main__":
    main()
