"""Stand-in for Qardio's dead server (basex-us.getqardio.com).

It answers the scale's encrypted (TLS) connection with our own certificate,
decrypts what the scale sends, and sends the reply the scale expects. In the
output folder, weights.csv gets one row of readings for each weigh-in, and
the messages folder gets a file with everything the scale sent about it.
conversation.log shows both sides of every exchange, raw and decoded.

It also gives the saved weigh-ins to the Android app, through scale_app.py.

Usage: python scale_server.py --cert cert.pem --key key.pem [--port 8444]
Uses only Python's standard library, so there is nothing to install.
"""

# CHANGED: the description above. It said the server saves exactly what the scale
# sends and only mentioned weights.csv. It now describes the readable files.
# NEW: the sentence above about the Android app.

import argparse
import datetime
import json  # NEW: used to write the files in the messages folder.
import os  # NEW: used to make sure a weight is really on the disk.
import pathlib
import re  # NEW: used to find the "code=" value in a request.
import socket
import ssl

import scale_app  # NEW: a file of this project, which answers the Android app.
import scale_log  # NEW: our own file, which explains messages for conversation.log.
import scale_protocol  # NEW: our own file, which decodes messages and builds replies.
import scale_users  # NEW: our own file, which reads users.json.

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


# NEW: this whole function. The part that waits for the disk was in save_weight
# before. It's separate now because three kinds of file use it.
def write(path, mode, text):
    """Write text to a file, and wait until it is really on the disk."""
    # Mode "a" adds to the end, so earlier lines are never rewritten and a power
    # cut can't lose them. Mode "w" makes a new file, or replaces the old one.
    with path.open(mode, encoding="utf-8") as file:
        file.write(text)
        file.flush()  # Hands the text from Python to Windows or Linux...
        os.fsync(file.fileno())  # ...which then has to finish writing it to the disk.


# NEW: this whole function. It replaces the .bin files, which held each request
# exactly as it arrived, still encrypted.
def save_message(out_dir, name, details):
    """Save one decoded message as a readable file in the messages folder."""
    folder = out_dir / "messages"
    folder.mkdir(exist_ok=True)
    # indent=2 puts each value on its own line.
    write(folder / name, "w", json.dumps(details, indent=2) + "\n")


# NEW: the columns of weights.csv, and the reading that goes in each. The last
# part makes a column for every entry in READINGS, so a reading added there gets
# one too. (Then an existing weights.csv has to be made again to match.)
# {name: name for ...} builds a dictionary with a loop, "_" stands for values we
# don't need, and "**" copies that dictionary's entries into this one.
CSV_COLUMNS = {
    "time_utc": "time_utc", "user": "user", "kg": "weight_kg",
    **{name: name for name, _, _ in scale_protocol.READINGS},
    "formula": "formula",
}


# CHANGED: was save_weight, which saved the user, time and weight. It now saves
# every reading, and a JSON file as well as the CSV row. The lb column is gone,
# because the scale only sends kilograms.
def save_weigh_in(message, out_dir):
    """Save one weigh-in to both files, unless it is already there."""
    reading = scale_protocol.read_measurement(message)
    # Take the readings in the same order as the columns. Anything that wasn't
    # measured is left empty.
    values = [reading[name] for name in CSV_COLUMNS.values()]
    row = ",".join("" if value is None else str(value) for value in values) + "\n"
    path = out_dir / "weights.csv"
    # CHANGED: starts empty for a new file. The column names are added further down.
    saved = path.read_text() if path.exists() else ""
    # The scale may send a weigh-in again if it missed our reply.
    if row in saved:
        log("  WEIGHT already saved earlier")
        return
    # The full message goes first. If saving the row then fails, the scale sends
    # the weigh-in again, and nothing is lost. "decoded_hex" is the whole message,
    # in case we learn to read more of it later.
    save_message(out_dir, scale_log.weigh_in_file(reading),
                 {**reading, "decoded_hex": message.hex(" ")})
    # CHANGED: uses write() from above. A new file gets the column names first.
    write(path, "a", row if saved else ",".join(CSV_COLUMNS) + "\n" + row)
    user = reading["user"]
    # CHANGED: also says who it was. 255 means the scale didn't recognise them.
    log(f"  WEIGHT saved to {path} ({'nobody recognised' if user == 255 else f'user {user}'})")


# NEW: this whole function. It replaces the old fixed "{}" reply, which was a
# guess and made the scale show EE04.
# CHANGED: added users_path, the file with the scale's users.
def answer(code, scale_key, unit, out_dir, users_path):
    """Work out the reply to one message from the scale."""
    try:
        message = scale_protocol.decode_request(code, scale_key)
    except ValueError as error:
        log(f"  COULD NOT READ IT: {error}")
        # NEW: keep it as it arrived, so it can still be looked into.
        # %f is millionths of a second, so two of these can't share a name.
        save_message(out_dir, f"{datetime.datetime.now():%Y-%m-%d_%H-%M-%S-%f}_unreadable.json",
                     {"problem": str(error), "code": code})
        return b"0XEE02"  # Yolanda's own server sends these codes for errors.

    kind = message[0]
    if kind == scale_protocol.LOGIN:
        # NEW: reads the file every time, so edits work without a restart. If it has
        # a mistake, the scale gets an error instead of a wrong or empty list, and
        # keeps the weigh-in to send later.
        try:
            users = scale_users.load(users_path, out_dir / "weights.csv")
        except (ValueError, OSError) as error:
            log(f"  PROBLEM IN {users_path}: {error}")
            return b"0XEE04"
        # CHANGED: now logs and sends the users.
        log(f"  the scale asked for its users; sending {len(users)}")
        return scale_protocol.login_reply(message, scale_key, unit, users=users)
    if kind == scale_protocol.MEASUREMENT:
        # If this fails, the error is logged and the scale gets an error code,
        # so it isn't told that a weight was saved when it wasn't.
        try:
            # CHANGED: was save_weight, which saved only the weight.
            save_weigh_in(message, out_dir)
        except (ValueError, OSError) as error:
            log(f"  COULD NOT SAVE THE WEIGHT: {error}")
            return b"0XEE04"
        return scale_protocol.measurement_reply(scale_key)
    if kind == scale_protocol.FINISHED:
        log("  the scale finished updating its settings")
        return scale_protocol.finished_reply(scale_key)
    log(f"  UNKNOWN MESSAGE TYPE {kind:02X}")
    # NEW: keep these too, in case one turns out to matter.
    save_message(out_dir, f"{datetime.datetime.now():%Y-%m-%d_%H-%M-%S-%f}_type-{kind:02X}.json",
                 {"decoded_hex": message.hex(" ")})
    return b"0XEE03"


# CHANGED: added scale_key, unit and users_path, which are needed to build replies.
def handle(raw_conn, address, context, out_dir, scale_key, unit, users_path):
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

        # CHANGED: no longer saves the request as a .bin file; answer() saves the
        # decoded message instead. Only the size is logged, because the rest is
        # your health data.
        log(f"  RECEIVED {len(data)} bytes")

        first_line = data.split(b"\r\n", 1)[0]
        # NEW: requests from the Android app. They are handled before the scale's
        # replies below, which are unchanged. Requests are answered one at a time, so
        # reading weights.csv here can never overlap with a weigh-in being saved.
        if scale_app.is_app_request(first_line):
            try:
                reply, summary = scale_app.respond(data, users_path, out_dir / "weights.csv")
            # "Exception" covers nearly every kind of error. A problem with the app's
            # request must never stop the server, because the scale needs it too.
            except Exception as error:
                reply, summary = scale_app.failure(), f"COULD NOT ANSWER THE APP: {error!r}"
            conn.sendall(reply)
            log(f"  {summary}")
            return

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
            body = answer(code[1].decode(), scale_key, unit, out_dir, users_path) if code else b"0XEE02"
            conn.sendall(
                b"HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                # "%d" puts the reply's size into the header.
                b"Content-Length: %d\r\nConnection: close\r\n\r\n" % len(body) + body
            )
            log(f"  replied with {len(body)} bytes")
            # NEW: this comes after the reply, so the scale never waits for it. A
            # problem with the log is only reported, because the weigh-in is
            # already saved.
            if code:
                try:
                    write(out_dir / "conversation.log", "a",
                          scale_log.exchange(code[1].decode(), body, scale_key))
                except (ValueError, IndexError, OSError) as error:
                    log(f"  could not write conversation.log: {error!r}")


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
    # NEW: without this file, the scale gets an empty list, as before.
    parser.add_argument("--users", help="file listing the people the scale should recognise",
                        default=pathlib.Path(__file__).with_name("users.json"))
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
                # CHANGED: passes on scale_key, unit and the users file too.
                handle(raw_conn, address, context, out_dir, scale_key, args.unit,
                       pathlib.Path(args.users))
            except OSError as error:
                # One bad connection should not stop the server.
                log(f"  connection error: {error!r}")


if __name__ == "__main__":
    main()
