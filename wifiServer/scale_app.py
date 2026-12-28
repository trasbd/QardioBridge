"""Gives saved weigh-ins to the Android app.

scale_server.py passes every request whose address starts with /app/ to respond().
There is one address:

    GET /app/weigh-ins?since=2026-12-27T10:05:09Z
    Authorization: Bearer <the person's app_token from users.json>

The reply is JSON with that person's weigh-ins. PROTOCOL.md has an example.
This file only reads weights.csv and users.json; it never changes them.
"""

import csv
import datetime  # NEW: compares the times of weigh-ins.
import hmac
import json
import urllib.parse

import scale_users

PREFIX = "/app/"

# The standard names that go with the HTTP status numbers used here.
STATUS_NAMES = {
    200: "OK",
    400: "Bad Request",
    401: "Unauthorized",
    404: "Not Found",
    405: "Method Not Allowed",
    500: "Internal Server Error",
}


def is_app_request(first_line):
    """Tell whether a request's first line, such as b"GET /app/x HTTP/1.1", is for the app."""
    parts = first_line.split(b" ")
    return len(parts) == 3 and parts[1].startswith(PREFIX.encode())


def _reply(status, content):
    """Build a complete HTTP reply with JSON in it."""
    body = json.dumps(content).encode()
    headers = [
        f"HTTP/1.1 {status} {STATUS_NAMES[status]}",
        "Content-Type: application/json",
        f"Content-Length: {len(body)}",
        # Health data should not be kept in any cache on the way to the app.
        "Cache-Control: no-store",
        "Connection: close",
    ]
    if status == 401:
        # HTTP requires a 401 reply to name the kind of login that is expected.
        headers.append("WWW-Authenticate: Bearer")
    return "\r\n".join(headers).encode() + b"\r\n\r\n" + body


def _find_token(request):
    """Return the token from the Authorization header, or b"" if there is none."""
    headers = request.partition(b"\r\n\r\n")[0]
    for line in headers.split(b"\r\n")[1:]:
        name, _, value = line.partition(b":")
        if name.strip().lower() == b"authorization":
            kind, _, token = value.strip().partition(b" ")
            return token.strip() if kind.lower() == b"bearer" else b""
    return b""


def _find_person(users_path, token):
    """Return (user number, name) for the person with this token, or None."""
    for number, person_token, name in scale_users.app_tokens(users_path):
        # compare_digest always takes equally long. With ==, the time taken could
        # reveal how many characters at the start of a guess were right.
        if hmac.compare_digest(person_token.encode(), token):
            return number, name
    return None


# NEW: this whole function. It reads the time in a request.
def _parse_since(text):
    """Turn "2026-12-27T10:05:09Z" or "2026-12-27" into a time. Raises ValueError if it is neither."""
    # Python versions before 3.11 do not understand the "Z", which means UTC.
    since = datetime.datetime.fromisoformat(text.replace("Z", "+00:00"))
    # A time without a time zone cannot be compared with one that has it, so UTC is
    # assumed. A date without a time means midnight at the start of that day.
    return since if since.tzinfo else since.replace(tzinfo=datetime.timezone.utc)


# CHANGED: was "after", a position in the file. "since" is a time, or None for every
# weigh-in. Only the list is returned now, because there is no position to send back.
def _read_weigh_ins(weights_path, user, since):
    """Return one person's rows of weights.csv from a time onwards."""
    if not weights_path.exists():
        return []
    with weights_path.open(newline="", encoding="utf-8") as file:
        rows = list(csv.DictReader(file))

    weigh_ins = []
    # CHANGED: was rows[after:], which skipped rows by position. Every row is now looked
    # at, because a late upload can put an older weigh-in below a newer one.
    for row in rows:
        if row["user"] != str(user):
            continue
        # NEW: skips weigh-ins from before "since". One at exactly that time is sent.
        if since and datetime.datetime.fromisoformat(row["time_utc"]) < since:
            continue
        # "2026-12-27T01:51:20+00:00" becomes "20261227T015120Z". The same weigh-in
        # always gets the same ID, which Health Connect can use to replace a
        # record instead of adding it twice.
        when = row["time_utc"].replace("+00:00", "Z").replace("-", "").replace(":", "")
        weigh_in = {"id": f"{when}-user{user}", "time_utc": row["time_utc"]}
        for name, text in row.items():
            if name not in ("time_utc", "user"):
                # The CSV calls the weight "kg", but the files in messages/ call it
                # "weight_kg". The app gets the clearer name. json.loads turns text
                # such as "81.65" into a number, and an empty cell becomes null.
                weigh_in["weight_kg" if name == "kg" else name] = json.loads(text) if text else None
        weigh_ins.append(weigh_in)
    return weigh_ins


def respond(request, users_path, weights_path):
    """Answer one request from the app.

    Returns the HTTP reply as bytes, and a line for the server's log. The log line
    never contains the token or any readings.
    """
    method, target, _ = request.split(b"\r\n", 1)[0].decode("latin-1").split(" ")
    address = urllib.parse.urlsplit(target)

    # The token is checked first, so a stranger learns nothing about what exists.
    person = _find_person(users_path, _find_token(request))
    if person is None:
        return _reply(401, {"error": "missing or wrong token"}), "refused: missing or wrong token"
    number, name = person

    if address.path != PREFIX + "weigh-ins":
        return _reply(404, {"error": "unknown address"}), "replied 404 (unknown address)"
    if method != "GET":
        return _reply(405, {"error": "only GET is supported"}), "replied 405 (not GET)"

    # CHANGED: the example was "after=12".
    # parse_qs turns "since=2026-12-27" into {"since": ["2026-12-27"]}: a list, because
    # a name may be given more than once. The last one is used.
    query = urllib.parse.parse_qs(address.query, keep_blank_values=True)
    # CHANGED: was "after", which had to be a whole number. Without "since", every
    # weigh-in is sent.
    try:
        since = _parse_since(query["since"][-1]) if "since" in query else None
    except ValueError:
        error = "since must be a time such as 2026-12-27T10:05:09Z"
        return _reply(400, {"error": error}), "replied 400 (bad since)"

    weigh_ins = _read_weigh_ins(weights_path, number, since)
    # CHANGED: "next_after" is gone, because positions are no longer used.
    content = {"user": number, "name": name, "weigh_ins": weigh_ins}
    return _reply(200, content), f"sent {len(weigh_ins)} weigh-ins to user {number}'s app"


def failure():
    """The reply for a problem on the server, whose details only go to its log."""
    return _reply(500, {"error": "the server had a problem"})
