"""Decodes the scale's Wi-Fi messages and builds the replies it expects.

The formats come from reading Yolanda's own server program (see PROTOCOL.md).
Uses only Python's standard library, so it can run on the Raspberry Pi as is.

A message from the scale, once decrypted, is:
    [type] [length] [6-byte hardware address] [data...] [check byte]
A reply is:
    [type + 0x80] [length] [data...] [check byte]
written as hex text, encrypted, written as hex again, with "0X" in front.
"""

import datetime

LOGIN = 0x26         # "Who are your users?" (the version made for Qardio)
MEASUREMENT = 0x21   # A weigh-in
FINISHED = 0x22      # "I have saved what you sent"

UNITS = {"kg": 1, "lb": 2}
USER_SLOTS = 8
USER_SLOT_BYTES = 13


# --- AES-128 encryption ---------------------------------------------------
# Python has no built-in AES, so this is a small version of the published
# standard (FIPS 197). It is slow, but these messages are tiny.

def _times2(value):
    """Double a number using AES's special arithmetic, which stays in one byte."""
    value <<= 1
    return (value ^ 0x11B) if value & 0x100 else value


def _multiply(a, b):
    result = 0
    while b:
        if b & 1:
            result ^= a
        a = _times2(a)
        b >>= 1
    return result


def _make_sbox():
    """Build AES's byte substitution table from its mathematical definition."""
    sbox = []
    for value in range(256):
        inverse = next((i for i in range(256) if _multiply(value, i) == 1), 0)
        result = 0x63
        for shift in range(5):
            result ^= ((inverse << shift) | (inverse >> (8 - shift))) & 0xFF
        sbox.append(result)
    return sbox


_SBOX = _make_sbox()
_INVERSE_SBOX = [_SBOX.index(value) for value in range(256)]


def _round_keys(key):
    words = [list(key[i:i + 4]) for i in range(0, 16, 4)]
    round_constant = 1
    for i in range(4, 44):
        word = list(words[-1])
        if i % 4 == 0:
            word = [_SBOX[b] for b in word[1:] + word[:1]]
            word[0] ^= round_constant
            round_constant = _times2(round_constant)
        words.append([a ^ b for a, b in zip(words[i - 4], word)])
    return [sum(words[i:i + 4], []) for i in range(0, 44, 4)]


def _mix(block, factors):
    mixed = []
    for column in range(0, 16, 4):
        for row in range(4):
            value = 0
            for i in range(4):
                value ^= _multiply(block[column + i], factors[(i - row) % 4])
            mixed.append(value)
    return mixed


def _xor(block, key):
    return [a ^ b for a, b in zip(block, key)]


def _encrypt_block(block, keys):
    block = _xor(block, keys[0])
    for number in range(1, 11):
        block = [_SBOX[b] for b in block]
        block = [block[(i + 4 * (i % 4)) % 16] for i in range(16)]
        if number < 10:
            block = _mix(block, (2, 3, 1, 1))
        block = _xor(block, keys[number])
    return bytes(block)


def _decrypt_block(block, keys):
    block = _xor(block, keys[10])
    for number in range(9, -1, -1):
        block = [block[(i - 4 * (i % 4)) % 16] for i in range(16)]
        block = [_INVERSE_SBOX[b] for b in block]
        block = _xor(block, keys[number])
        if number:
            block = _mix(block, (14, 11, 13, 9))
    return bytes(block)


def encrypt(data, key):
    """Encrypt with AES-128 in ECB mode (each 16-byte block on its own)."""
    data += b"\0" * (-len(data) % 16)  # Fill the last block with zero bytes.
    keys = _round_keys(key)
    return b"".join(_encrypt_block(data[i:i + 16], keys) for i in range(0, len(data), 16))


def decrypt(data, key):
    keys = _round_keys(key)
    plain = b"".join(_decrypt_block(data[i:i + 16], keys) for i in range(0, len(data), 16))
    return plain.rstrip(b"\0")


# --- Messages from the scale ----------------------------------------------

def decode_request(code, key):
    """Turn the hex text after "code=" into the decrypted message's bytes.

    Raises ValueError if it was damaged or encrypted with a different key.
    """
    raw = bytes.fromhex(code)
    encrypted = raw[8:-1]
    if len(raw) < 25 or len(encrypted) % 16:
        raise ValueError(f"unexpected length: {len(raw)} bytes")
    try:
        inner = bytes.fromhex(decrypt(encrypted, key).decode("ascii"))
    except ValueError:  # Also covers text that isn't ASCII.
        raise ValueError("could not decrypt it; the scale may have a different key") from None
    message = raw[:8] + inner + raw[-1:]
    if sum(message[:-1]) & 0xFF != message[-1]:
        raise ValueError("the check byte is wrong")
    return message


def read_measurement(message):
    """Return the user number, time and weight from a weigh-in message."""
    if len(message) < 26:
        raise ValueError(f"weigh-in message is too short: {len(message)} bytes")
    user = message[8]  # 1 to 8, or 255 when the scale doesn't recognise the person.
    year = message[9] | message[10] << 8  # Low byte first.
    month, day, hour, minute, second = message[11:16]
    when = datetime.datetime(year, month, day, hour, minute, second,
                             tzinfo=datetime.timezone.utc)
    kilograms = (message[23] << 8 | message[24]) / 100
    return user, when, kilograms


# --- Replies to the scale -------------------------------------------------

def _encode_reply(message, key):
    message += bytes([sum(message) & 0xFF])
    return b"0X" + encrypt(message.hex().upper().encode(), key).hex().encode()


def login_reply(request, key, unit="lb", now=None):
    """Answer LOGIN with the time, the display unit and an empty user list."""
    now = now or datetime.datetime.now(datetime.timezone.utc)
    clock = bytes([now.year & 0xFF, now.year >> 8, now.month, now.day,
                   now.hour, now.minute, now.second, now.isoweekday(), 0, 0])
    reply = (
        bytes([LOGIN + 0x80, 125, 0]) + clock
        # Yolanda's server copies byte 10 of the question into its answer.
        + bytes([UNITS[unit], 0, request[10]])
        + bytes(USER_SLOTS * USER_SLOT_BYTES)
        # A placeholder that Yolanda's server also sends. The zero after the
        # unit appears to say that there is no firmware update.
        + bytes.fromhex("AABBCCDD")
    )
    return _encode_reply(reply, key)


def measurement_reply(key):
    # Yolanda's server ends this one with 00 for success, unlike the next one.
    return _encode_reply(bytes([MEASUREMENT + 0x80, 4, 0]), key)


def finished_reply(key):
    return _encode_reply(bytes([FINISHED + 0x80, 4, 1]), key)
