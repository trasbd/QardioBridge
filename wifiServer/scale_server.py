"""Stand-in for Qardio's dead server (basex-us.getqardio.com).

It answers the scale's encrypted (TLS) connection with our own certificate,
saves exactly what the scale sends, decrypts it, and sends the reply the scale
expects. Weigh-ins are added to weights.csv in the output folder.

Usage: python scale_server.py --cert cert.pem --key key.pem [--port 8444]
Uses only Python's standard library, so there is nothing to install.
"""

import argparse
import datetime
import os  # NEW: used to make sure a weight is really on the disk.
import pathlib
import re  # NEW: used to find the "code=" value in a request.
import socket
import ssl

import scale_protocol  # NEW: our own file, which decodes messages and builds replies.

# Largest upload we keep. A weigh-in should be far smaller than this.
MAX_BYTES = 1_000_000


def log(message):
    # flush=True prints straight away, even when output goes to a file.
    print(f"{datetime.datetime.now():%Y-%m-%d %H:%M:%S} {message}", flush=True)


def read_request(conn):
    """Read one HTTP request and return its raw bytes.

    An HTTP request is headers, a blank line, then an optional body. The body's
    size is given by Content-Length, or it arrives in "chunks" ending with a
    zero-length chunk. If the data isn't HTTP at all, we just keep whatever
    arrives before the scale goes quiet.
    """
    data = b""
    sent_continue = False
    try:
        while len(data) < MAX_BYTES:
            headers, blank_line, body = data.partition(b"\r\n\r\n")
            if blank_line:
                # Header names are case-insensitive, so compare in lower case.
                fields = {}
                for line in headers.split(b"\r\n")[1:]:
                    name, _, value = line.partition(b":")
                    fields[name.strip().lower()] = value.strip()

                if b"chunked" in fields.get(b"transfer-encoding", b"").lower():
                    if body == b"0\r\n\r\n" or body.endswith(b"\r\n0\r\n\r\n"):
                        break
                else:
                    length = fields.get(b"content-length", b"0")
                    if len(body) >= (int(length) if length.isdigit() else 0):
                        break

                # Some clients wait for this go-ahead before sending the body.
                if fields.get(b"expect", b"").lower() == b"100-continue" and not sent_continue:
                    conn.sendall(b"HTTP/1.1 100 Continue\r\n\r\n")
                    sent_continue = True

            piece = conn.recv(4096)
            if not piece:  # Empty means the other side closed the connection.
                break
            data += piece
    except socket.timeout:
        log("  the scale stopped sending; keeping what arrived")
    return data


# NEW: this whole function.
def save_weight(message, out_dir):
    """Add one weigh-in to weights.csv, unless it is already there."""
    user, when, kilograms = scale_protocol.read_measurement(message)
    row = f"{when.isoformat()},{user},{kilograms:.2f},{kilograms * 2.20462262:.1f}\n"
    path = out_dir / "weights.csv"
    saved = path.read_text() if path.exists() else "time_utc,user,kg,lb\n"
    # The scale may send a weigh-in again if it missed our reply.
    if row in saved:
        log("  WEIGHT already saved earlier")
        return
    # CHANGED: was path.write_text(saved + row), which rewrote the whole file, so a
    # power cut at that moment could have lost every weight. Now only the new
    # line is added ("a" means append).
    with path.open("a") as file:
        file.write(row if path.stat().st_size else saved + row)
        file.flush()
        os.fsync(file.fileno())  # Wait until it is on the disk before telling the scale.
    log(f"  WEIGHT saved to {path}")


# NEW: this whole function. It replaces the old fixed "{}" reply, which was a
# guess and made the scale show EE04.
def answer(code, scale_key, unit, out_dir):
    """Work out the reply to one message from the scale."""
    try:
        message = scale_protocol.decode_request(code, scale_key)
    except ValueError as error:
        log(f"  COULD NOT READ IT: {error}")
        return b"0XEE02"  # Yolanda's own server sends these codes for errors.

    kind = message[0]
    if kind == scale_protocol.LOGIN:
        log("  the scale asked for its users")
        return scale_protocol.login_reply(message, scale_key, unit)
    if kind == scale_protocol.MEASUREMENT:
        # If this fails, the error is logged and the scale gets an error code,
        # so it isn't told that a weight was saved when it wasn't.
        try:
            save_weight(message, out_dir)
        except (ValueError, OSError) as error:
            log(f"  COULD NOT SAVE THE WEIGHT: {error}")
            return b"0XEE04"
        return scale_protocol.measurement_reply(scale_key)
    if kind == scale_protocol.FINISHED:
        log("  the scale finished updating its settings")
        return scale_protocol.finished_reply(scale_key)
    log(f"  UNKNOWN MESSAGE TYPE {kind:02X}")
    return b"0XEE03"


# CHANGED: added scale_key and unit, which are needed to build replies.
def handle(raw_conn, address, context, out_dir, scale_key, unit):
    raw_conn.settimeout(10)
    log(f"connection from {address[0]}")
    try:
        # The encryption handshake happens here. If the scale distrusts our
        # certificate, it hangs up here, usually with an alert such as "unknown ca".
        conn = context.wrap_socket(raw_conn, server_side=True)
    except (ssl.SSLError, OSError) as error:
        log(f"  HANDSHAKE FAILED: {error!r}")
        raw_conn.close()
        return

    with conn:
        log(f"  handshake finished: {conn.version()} {conn.cipher()[0]}")
        try:
            data = read_request(conn)
        except (ssl.SSLError, OSError) as error:
            # A client can also reject the certificate just after the handshake.
            log(f"  FAILED AFTER HANDSHAKE: {error!r}")
            return
        if not data:
            log("  the scale connected but sent nothing")
            return

        path = out_dir / f"{datetime.datetime.now():%Y%m%d-%H%M%S-%f}.bin"
        path.write_bytes(data)
        # Only the size is logged; the saved file holds your health data.
        log(f"  RECEIVED {len(data)} bytes, saved to {path}")

        first_line = data.split(b"\r\n", 1)[0]
        # NEW: only the upload address gets "200 OK"; anything else gets "404 Not
        # Found". Before, every request got 200, which a firmware update check
        # could have mistaken for an update.
        if b"HTTP/1." in first_line and b"/yolanda/wsp" not in first_line:
            conn.sendall(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            log("  replied 404 (not the upload address)")
        # CHANGED: was "if"; now "elif", so a request gets only one of the replies.
        elif b"HTTP/1." in first_line:
            # CHANGED: was always "{}" labelled as JSON. Now it is the real
            # reply, sent as plain text.
            code = re.search(rb"[?&]code=([0-9A-Fa-f]+)", first_line)
            body = answer(code[1].decode(), scale_key, unit, out_dir) if code else b"0XEE02"
            conn.sendall(
                b"HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                # "%d" puts the reply's size into the header.
                b"Content-Length: %d\r\nConnection: close\r\n\r\n" % len(body) + body
            )
            log(f"  replied with {len(body)} bytes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cert", required=True)
    parser.add_argument("--key", required=True)
    parser.add_argument("--port", type=int, default=8444)
    parser.add_argument("--bind", default="0.0.0.0")
    parser.add_argument("--out", default="captures")
    # NEW: the two options below. The key file is the one scale_setup.py made.
    parser.add_argument("--scale-key", help="file with the scale's 16-character key",
                        default=pathlib.Path(__file__).with_name("scale_key.txt"))
    parser.add_argument("--unit", choices=scale_protocol.UNITS, default="lb",
                        help="what the scale should display")
    args = parser.parse_args()

    scale_key = pathlib.Path(args.scale_key).read_text().strip().encode()
    if len(scale_key) != 16:
        parser.error("the scale's key must be exactly 16 characters")

    out_dir = pathlib.Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(args.cert, args.key)

    with socket.create_server((args.bind, args.port)) as server:
        log(f"listening on {args.bind}:{args.port}")
        # One connection at a time is enough for one scale.
        while True:
            raw_conn, address = server.accept()
            try:
                # CHANGED: passes on scale_key and unit too.
                handle(raw_conn, address, context, out_dir, scale_key, args.unit)
            except OSError as error:
                # One bad connection should not stop the server.
                log(f"  connection error: {error!r}")


if __name__ == "__main__":
    main()
