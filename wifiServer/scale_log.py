"""Writes conversation.log: both sides of every exchange with the scale.

For each message it shows the hex exactly as it was sent (encrypted), then the
decrypted bytes, then what each part means. A weigh-in isn't decoded here, because
it has its own file in the messages folder. The scale's key is never written.
"""

import datetime
import textwrap

import scale_protocol as protocol

# The codes the server can send instead of a normal reply, and what they mean.
ERRORS = {
    "EE01": "wrong key",
    "EE02": "the message was damaged or used a different key",
    "EE03": "unknown message type",
    "EE04": "the server had a problem (see journalctl)",
}


def _number(data):
    """Two bytes as one number, high byte first."""
    return int.from_bytes(data, "big")


def _time(data):
    """The scale's 7 time bytes as readable text. ":02" writes 5 as 05."""
    year = data[0] | data[1] << 8  # Low byte first, unlike the other numbers.
    return f"{year}-{data[2]:02}-{data[3]:02} {data[4]:02}:{data[5]:02}:{data[6]:02} UTC"


# Each explain function returns a list of (bytes, meaning) pairs. message[a:b]
# means the bytes from position a up to, but not including, position b.

def _explain_header(message, meaning):
    return [
        (message[0:1], f"message type: {meaning}"),
        (message[1:2], f"length: {message[1]} bytes"),
        (message[2:8], "the scale's hardware address"),
    ]


def _explain_login(message):
    return _explain_header(message, '"Who are my users?"') + [
        (message[8:10], "not known"),
        (message[10:11], "not known; the reply has to repeat it"),
        (message[11:13], "not known"),
        (message[13:15], "scale model"),
        (message[15:17], "hardware version"),
        (message[17:], "check byte"),
    ]


def _explain_finished(message):
    return _explain_header(message, '"I have saved the settings"') + [
        (message[8:-1], "not known"),
        (message[-1:], "check byte"),
    ]


def _explain_users(message):
    """The reply that holds the settings and every user's profile."""
    units = {number: name for name, number in protocol.UNITS.items()}
    parts = [
        (message[0:1], "message type: answer to 26"),
        (message[1:2], f"length: {message[1]} bytes"),
        (message[2:3], "always zero"),
        (message[3:13], f"time: {_time(message[3:10])}, then weekday {message[10]} (Monday is 1)"),
        (message[13:14], f"display unit: {units.get(message[13], '?')}"),
        (message[14:15], 'probably "no firmware update"'),
        (message[15:16], "repeated from the scale's message"),
    ]
    size = protocol.USER_SLOT_BYTES
    for number in range(1, protocol.USER_SLOTS + 1):
        start = 16 + (number - 1) * size
        slot = message[start:start + size]
        if not any(slot):
            parts.append((slot, f"user {number}: empty"))
            continue
        switches = _number(slot[11:13])
        parts += [
            (slot[0:1], f"user {number}: user number"),
            (slot[1:2], f"user {number}: " + ("female" if slot[1] else "male")),
            (slot[2:4], f"user {number}: height {slot[2]}.{slot[3]} cm"),
            (slot[4:5], f"user {number}: age {slot[4]}"),
            (slot[5:6], f"user {number}: always zero"),
            (slot[6:7], f"user {number}: body fat formula {slot[6]}"),
            (slot[7:9], f"user {number}: PIN {_number(slot[7:9])}"),
            (slot[9:11], f"user {number}: last weight {_number(slot[9:11]) / 100:g} kg"),
            # "& 1" and "& 2" pick out the two switches packed into this number. A 1
            # turns something off, so 0 means everything is on.
            (slot[11:13], f"user {number}: measure body fat: {'off' if switches & 1 else 'on'}, "
                          f"show it: {'off' if switches & 2 else 'on'}"),
        ]
    return parts + [(message[120:124], "filler"), (message[124:], "check byte")]


def _explain_ok(message):
    """The short reply that says a message arrived safely."""
    # Replies are numbered 0x80 higher than the message they answer.
    return [
        (message[0:1], f"message type: answer to {message[0] - 0x80:02X}"),
        (message[1:2], f"length: {message[1]} bytes"),
        (message[2:3], '"OK, saved"'),
        (message[3:], "check byte"),
    ]


# Which function explains each message type. Functions can be stored in a
# dictionary like any other value, so _describe can look up the right one.
EXPLAIN = {
    protocol.LOGIN: _explain_login,
    protocol.FINISHED: _explain_finished,
    protocol.LOGIN + 0x80: _explain_users,
    protocol.FINISHED + 0x80: _explain_ok,
    protocol.MEASUREMENT + 0x80: _explain_ok,
}


def weigh_in_file(reading):
    """The name of a weigh-in's file, such as 2026-12-26_18-56-48_user1.json."""
    # astimezone() changes the time from UTC to this computer's time zone.
    when = datetime.datetime.fromisoformat(reading["time_utc"]).astimezone()
    who = "unknown" if reading["user"] == 255 else f"user{reading['user']}"
    return f"{when:%Y-%m-%d_%H-%M-%S}_{who}.json"


def _summarize_weigh_in(message):
    """Say that a weigh-in arrived and what was in it, but not the values."""
    reading = protocol.read_measurement(message)
    # None means the scale didn't measure it. "[name for ... if ...]" makes a list of
    # only the names that pass the test.
    sent = [name for name, _, _ in protocol.READINGS if reading[name] is not None]
    missing = [name for name, _, _ in protocol.READINGS if reading[name] is None]
    who = "not recognised" if reading["user"] == 255 else str(reading["user"])
    lines = ["  Meaning:", '    WEIGH-IN RECEIVED (message type 21: "Here is a weigh-in")', f"    user: {who}"]
    for label, names in (("sent", ["weight"] + sent), ("not measured", missing)):
        text = f"{label}: " + (", ".join(names).replace("_", " ") or "nothing")
        lines += textwrap.wrap(text, 96, initial_indent="    ", subsequent_indent="      ")
    return lines + [f"    values saved in: messages/{weigh_in_file(reading)}"]


def _wrap(text):
    """Split long text into indented lines, so the log fits on a screen."""
    return textwrap.wrap(text, 96, initial_indent="    ", subsequent_indent="    ")


def _describe(message):
    """Lines showing a decrypted message: all of its bytes, then each part."""
    lines = ["  Decoded:"] + _wrap(message.hex(" ").upper())
    explain = EXPLAIN.get(message[0])
    if explain is None:
        return lines + ["  Meaning: unknown message type"]
    lines.append("  Meaning:")
    for data, meaning in explain(message):
        # An empty profile is 13 zeros, so it is shortened. "<31" pads the bytes
        # to 31 characters, which lines up the meanings.
        shown = "00 ..." if len(data) > 10 and not any(data) else data.hex(" ").upper()
        lines.append(f"    {shown:<31}{meaning}")
    return lines


def exchange(code, reply, key):
    """Return the log text for one message from the scale and our reply to it."""
    now = datetime.datetime.now()
    lines = ["=" * 100, f"{now:%Y-%m-%d %H:%M:%S}", "", "SCALE -> PI", "  Hex as sent:"] + _wrap(code)
    try:
        message = protocol.decode_request(code, key)
        if message[0] == protocol.MEASUREMENT:
            lines += _summarize_weigh_in(message)
        else:
            lines += _describe(message)
    except (ValueError, IndexError) as error:
        lines.append(f"  Could not decode it: {error}")

    # An error reply looks like 0XEE04, so characters 2 to 5 hold the code.
    text = reply.decode("ascii")
    lines += ["", "PI -> SCALE", "  Hex as sent:"] + _wrap(text)
    if text[2:6] in ERRORS:
        lines.append(f"  Meaning: error, {ERRORS[text[2:6]]}")
    else:
        lines += _describe(protocol.decode_reply(reply, key))
    return "\n".join(lines) + "\n\n"
