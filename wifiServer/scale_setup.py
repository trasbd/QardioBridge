"""Give a QardioBase X our own encryption key and server address over Bluetooth.

    python scale_setup.py            Check only: connect, look, change nothing.
    python scale_setup.py --apply    Send new Wi-Fi settings, server and key.

Needs "bleak" (pip install bleak). The commands were worked out from the old
Qardio app; PROTOCOL.md lists them. Close other apps that use the scale first,
because it probably accepts only one Bluetooth connection at a time.
"""

import argparse
import asyncio
import base64
import getpass
import pathlib
import re
import runpy
import secrets
import string

HERE = pathlib.Path(__file__).resolve().parent
KEY_FILE = HERE / "scale_key.txt"
MAC_FILE = HERE.parent / "pythonTest" / "secrets.py"

# The same address the scale used before, so only the key is new to it.
# CHANGED: was ".../yolanda/wsp" with no ":443" and no "?code=". With that, the
# scale joined Wi-Fi but never contacted the server. Yolanda's documentation says
# the port is required, and the scale adds its data right after "code=".
DEFAULT_SERVER_URL = "https://basex-us.getqardio.com:443/yolanda/wsp?code="
# Where the scale may look for firmware updates. It must never lead to real
# firmware, so it points at our own Pi and a page that doesn't exist.
# CHANGED: added the final "/", which Yolanda's documentation shows.
DEFAULT_UPDATE_URL = "http://192.168.86.46:8444/no-updates/"

EXPECTED_MODEL = "BX00"  # QardioBase X
MODEL_CHAR = "00002a24-0000-1000-8000-00805f9b34fb"
FIRMWARE_CHAR = "00002a26-0000-1000-8000-00805f9b34fb"


def short_uuid(number):
    """Turn a short Bluetooth ID such as 0xFFE1 into its full form."""
    return f"0000{number:04x}-0000-1000-8000-00805f9b34fb"


class SetupError(Exception):
    """Something unexpected happened, so we stop instead of pushing on."""


def packet(command, index, data=b""):
    """Build one command: command, total length, index, data, check byte."""
    body = bytes([command, len(data) + 4, index]) + data
    # The check byte is the sum of everything before it; & 0xFF keeps 8 bits.
    return body + bytes([sum(body) & 0xFF])


def pieces(data):
    """Split data into pieces of up to 16 bytes, so each packet is 20 or less."""
    return [data[i:i + 16] for i in range(0, len(data), 16)]


class Scale:
    """Sends commands to the scale and waits for its answers."""

    def __init__(self, client, reply_timeout=5):
        self.client = client
        self.reply_timeout = reply_timeout
        self.replies = asyncio.Queue()
        self.write_char = None
        # NEW: the channels for the feature question. On the BX00 they differ
        # from the setup channels (FFE2/FFE1 instead of FFF2/FFF1).
        self.feature_char = None
        self.feature_notify_char = None

    def find_channel(self):
        """Pick the command and reply channels by the same rule as the app."""
        chars = {}
        has_ffe0 = False
        for service in self.client.services:
            has_ffe0 = has_ffe0 or service.uuid.lower() == short_uuid(0xFFE0)
            for char in service.characteristics:
                chars[char.uuid.lower()] = char
        write_id, notify_id = (0xFFE2, 0xFFE1) if has_ffe0 else (0xFFF2, 0xFFF1)
        write_char = chars.get(short_uuid(write_id))
        notify_char = chars.get(short_uuid(notify_id))
        if write_char is None or notify_char is None:
            raise SetupError(f"channels {write_id:04X}/{notify_id:04X} not found on this scale")
        self.write_char = write_char
        self.feature_char = chars.get(short_uuid(0xFFE2))
        self.feature_notify_char = chars.get(short_uuid(0xFFE1))
        return write_id, notify_id, notify_char

    async def start(self):
        _, _, notify_char = self.find_channel()
        await self.client.start_notify(notify_char, self._on_reply)
        # NEW: also listen where the feature answer arrives, unless that is the
        # same channel we just started listening to.
        extra = self.feature_notify_char
        if extra is not None and extra.uuid != notify_char.uuid:
            await self.client.start_notify(extra, self._on_reply)

    def _on_reply(self, _sender, data):
        self.replies.put_nowait(bytes(data))

    # CHANGED: was always the setup channel; now a caller can pick another one.
    # "char or self.write_char" means: use char if given, else the setup channel.
    async def send(self, data, char=None):
        char = char or self.write_char
        await self.client.write_gatt_char(char, data, response="write" in char.properties)

    async def wait_for(self, wanted, timeout=None):
        """Return the next reply whose first byte is in `wanted`, or None."""
        loop = asyncio.get_running_loop()
        deadline = loop.time() + (timeout or self.reply_timeout)
        while (left := deadline - loop.time()) > 0:
            try:
                reply = await asyncio.wait_for(self.replies.get(), left)
            except asyncio.TimeoutError:
                break
            if len(reply) >= 3 and reply[0] in wanted:
                return reply
            # Other messages are normal, for example the scale's own status.
        return None

    async def ask(self, data, reply_id, what, check_result=False, tries=1):
        """Send one command and require its answer before continuing."""
        for _ in range(tries):
            await self.send(data)
            reply = await self.wait_for({reply_id})
            if reply is not None:
                if check_result and reply[2] != 1:
                    raise SetupError(f"the scale refused: {what}")
                return reply
        raise SetupError(f"no answer from the scale: {what}")

    async def send_text(self, command, data, what):
        """Send text in numbered pieces, waiting for an answer to each one."""
        parts = pieces(data)
        for number, part in enumerate(parts, start=1):
            await self.ask(packet(command, number, part), command + 1,
                           f"{what}, part {number} of {len(parts)}")


async def apply_settings(scale, ssid, password, server_url, update_url, key):
    """Send all settings, in the same order as the Qardio app."""
    # Ask which features the scale supports. This changes nothing. Scales with
    # the "router" feature expect one extra byte in the first setup command.
    # CHANGED: this went to the setup channel, but the app sends it to FFE2.
    if scale.feature_char is not None:
        await scale.send(bytes([0x10, 0x01, 0x00, 0x11]), scale.feature_char)
    features = None
    while (reply := await scale.wait_for({0x20}, timeout=3)) is not None:
        if reply[1] == 0x10:
            features = reply
            break
    has_router_mode = features is not None and len(features) > 8 and features[7] & 1
    mode = b"\x01" if has_router_mode else b""
    # NEW: show the answer, so we can tell if the scale ignored the question.
    print(f"  features: {features.hex(' ') if features else 'no answer (continuing without)'}")

    name = base64.b64encode(ssid.encode("utf-8"))  # The app sends it as base64.
    secret = password.encode("latin-1")
    server = server_url.encode("ascii")
    update = update_url.encode("ascii")

    await scale.ask(packet(0x60, len(pieces(name)), mode), 0x61,
                    "start Wi-Fi setup", check_result=True, tries=3)
    print("  the scale agreed to start setup")
    await scale.send_text(0x62, name, "Wi-Fi name")
    await scale.ask(packet(0x64, len(pieces(secret))), 0x65, "start password", check_result=True)
    await scale.send_text(0x66, secret, "Wi-Fi password")
    print("  Wi-Fi name and password sent")
    await scale.ask(packet(0x68, len(pieces(server))), 0x69, "start server address", check_result=True)
    await scale.send_text(0x6A, server, "server address")
    print("  server address sent")
    await scale.ask(packet(0x6E, len(pieces(update))), 0x6F, "start update address", check_result=True)
    await scale.send_text(0x70, update, "update address")
    print("  update address sent")
    await scale.ask(packet(0x72, 1, key.encode("ascii")), 0x73, "encryption key", check_result=True)
    print("  ENCRYPTION KEY ACCEPTED")

    # The scale then reports whether it could join the Wi-Fi network.
    while (reply := await scale.wait_for({0x74, 0x77}, timeout=30)) is not None:
        if reply[0] == 0x74:
            await scale.send(packet(0x75, 1))
        else:
            return reply[2] == 1
    return None


async def read_text(client, uuid):
    try:
        return bytes(await client.read_gatt_char(uuid)).decode("utf-8", "replace").strip("\0 ")
    except Exception:  # Not every scale offers every value.
        return "(not available)"


async def check(client):
    """Look at the scale without sending any commands."""
    model = await read_text(client, MODEL_CHAR)
    print(f"  model: {model}, firmware: {await read_text(client, FIRMWARE_CHAR)}")
    for service in client.services:
        print(f"  service {service.uuid[4:8]}")
        for char in service.characteristics:
            print(f"    {char.uuid[4:8]}  {', '.join(char.properties)}")
    if EXPECTED_MODEL not in model:
        raise SetupError(f"expected model {EXPECTED_MODEL}, so stopping here")
    write_id, notify_id, _ = Scale(client).find_channel()
    print(f"  setup channel: {write_id:04X}, replies on {notify_id:04X}")


def ask_settings(args):
    """Collect and validate the settings before we need the scale awake."""
    ssid = input("Wi-Fi name (2.4 GHz): ").strip()
    password = getpass.getpass("Wi-Fi password (hidden while you type): ")
    if not ssid or len(ssid) > 32:
        raise SetupError("the Wi-Fi name must be 1 to 32 characters")
    if not 8 <= len(password) <= 64:
        raise SetupError("the Wi-Fi password must be 8 to 64 characters")
    if not (ssid.isprintable() and password.isascii()):
        raise SetupError("the name or password has characters this script can't send")
    for url in (args.server_url, args.update_url):
        if not url.isascii() or not url.startswith(("http://", "https://")):
            raise SetupError(f"not a usable address: {url}")
        # NEW: the scale stores at most 128 characters.
        if len(url) > 128:
            raise SetupError(f"address is longer than 128 characters: {url}")
    # NEW: catch the mistake described at DEFAULT_SERVER_URL before sending it.
    # The pattern means: http(s)://name:port/anything, ending in "code=".
    if not re.fullmatch(r"https?://[^/:]+:\d+/.*code=", args.server_url):
        raise SetupError("the server address needs a port and must end in code=, "
                         "like http://name:80/yolanda/wsp?code=")

    # Reuse a saved key, so running this again doesn't lock out our server.
    if KEY_FILE.exists():
        key = KEY_FILE.read_text().strip()
    else:
        letters = string.ascii_letters + string.digits
        key = "".join(secrets.choice(letters) for _ in range(16))
    if len(key) != 16 or not key.isascii():
        raise SetupError(f"{KEY_FILE.name} must contain exactly 16 characters")

    print(f"\nThis will replace the scale's settings with:\n  Wi-Fi:   {ssid}\n"
          f"  Server:  {args.server_url}\n  Updates: {args.update_url}\n"
          f"  Key:     saved in {KEY_FILE}\nThe old key cannot be recovered.")
    if input("Type yes to continue: ").strip().lower() != "yes":
        raise SetupError("cancelled, nothing was changed")
    # Save the key before sending it, so it can't be lost if something fails.
    KEY_FILE.write_text(key + "\n")
    return ssid, password, key


async def run(args):
    from bleak import BleakClient, BleakScanner

    settings = ask_settings(args) if args.apply else None
    address = args.address or runpy.run_path(str(MAC_FILE))["SCALE_MAC"]
    print("\nStep on the scale to wake it. Looking for it for up to 60 seconds...")
    device = await BleakScanner.find_device_by_address(address, timeout=60)
    if device is None:
        raise SetupError("the scale was not found")
    async with BleakClient(device, timeout=20) as client:
        print("Connected.")
        await check(client)
        if settings is None:
            print("\nCheck finished. Nothing was changed.")
            return
        ssid, password, key = settings
        scale = Scale(client)
        await scale.start()
        print("Sending settings...")
        joined = await apply_settings(scale, ssid, password, args.server_url, args.update_url, key)
        print("\nDone. " + {True: "The scale joined your Wi-Fi.",
                            False: "But the scale could NOT join your Wi-Fi; check the name and password.",
                            None: "The scale didn't report whether it joined your Wi-Fi."}[joined])


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apply", action="store_true", help="send new settings (asks first)")
    parser.add_argument("--address", help="Bluetooth address; default is SCALE_MAC in pythonTest/secrets.py")
    parser.add_argument("--server-url", default=DEFAULT_SERVER_URL)
    parser.add_argument("--update-url", default=DEFAULT_UPDATE_URL)
    args = parser.parse_args()
    try:
        asyncio.run(run(args))
    except SetupError as error:
        raise SystemExit(f"\nStopped: {error}")


if __name__ == "__main__":
    main()
