"""Set up a person on a QardioBase X over Bluetooth, the way Qardio's app did.

    python scale_register.py            Show every message, but send nothing.
    python scale_register.py --apply    Send them, then listen to a weigh-in.

The profile comes from users.json next to this script (users.example.json shows
the format). To read the server's copy instead, add --from-server and the name
you use to connect to it with ssh.

It never deletes users, resets the scale or touches its firmware. If the scale
already knows this user number and PIN, that user is updated. Otherwise a new
user is added. Needs "bleak" (pip install bleak).
"""

import argparse
import asyncio
import datetime
import pathlib
import runpy
import subprocess

import scale_users
from scale_setup import HERE, MAC_FILE, SetupError, check, short_uuid

# Bluetooth channels. All but the last three are standard ones for scales.
TIME = short_uuid(0x2A2B)
USER_CONTROL = short_uuid(0x2A9F)
SEX = short_uuid(0x2A8C)
HEIGHT = short_uuid(0x2A8E)
BIRTHDAY = short_uuid(0x2A85)
AGE = short_uuid(0x2A80)
WEIGHT_RESULT = short_uuid(0x2A9D)
BODY_RESULT = short_uuid(0x2A9C)
FORMULA = short_uuid(0x2AFF)
COMMAND = short_uuid(0xFFE2)
COMMAND_REPLY = short_uuid(0xFFE1)

# Where the README's Raspberry Pi steps put the server's copy.
SERVER_USERS = "/etc/qardio-scale/users.json"

# Readable names for the channels, used when printing.
NAMES = {
    TIME: "time", USER_CONTROL: "user control", SEX: "sex", HEIGHT: "height",
    BIRTHDAY: "birthday", AGE: "age", FORMULA: "formula", COMMAND: "command",
    WEIGHT_RESULT: "weight result", BODY_RESULT: "body result", COMMAND_REPLY: "command reply",
}


def two_bytes(number):
    return number.to_bytes(2, "little")  # Low byte first, unlike most Wi-Fi numbers.


def with_check_byte(*values):
    """Add the sum of all the bytes, low 8 bits, to the end."""
    # The * collects however many values are given into one group.
    return bytes(values) + bytes([sum(values) & 0xFF])


def time_message(now):
    """The current UTC time. isoweekday() is 1 for Monday to 7 for Sunday."""
    return two_bytes(now.year) + bytes([now.month, now.day, now.hour, now.minute,
                                        now.second, now.isoweekday(), 0, 0])


def open_user_message(number, pin):
    return bytes([2, number]) + two_bytes(pin)


def new_user_message(pin):
    return bytes([1]) + two_bytes(pin)


def profile_messages(person, formula):
    """The profile, in the app's order, as (channel, bytes, meaning)."""
    born, age = person["birthday"], person["age"]
    return [
        (SEX, bytes([1 if person["female"] else 0]), "female" if person["female"] else "male"),
        (HEIGHT, two_bytes(person["height_cm"]), f"{person['height_cm']} cm"),
        # The app put the day of the year in the last byte, which looks like a
        # mistake. This sends the day of the month, as the Bluetooth standard says.
        (BIRTHDAY, two_bytes(born.year) + bytes([born.month, born.day]), str(born)),
        (AGE, bytes([age]), f"{age} years"),
        (FORMULA, bytes([formula, 0]), f"body fat formula {formula}, activity level 0"),
    ]


def switch_message(number):
    """Measure body fat and show it: both "off" switches are 0."""
    return with_check_byte(0x13, 0, number, 0)


def show(direction, channel, data, meaning=""):
    print(f"  {direction} {NAMES.get(channel, channel):<14}{data.hex(' ').upper():<33} {meaning}")


# Where each reading is in a body result: its name, the position of its first byte,
# how many bytes it has (low byte first), and what to multiply by. From the app.
BODY_READINGS = [
    ("body fat %", 2, 2, 0.1), ("bmr kcal", 12, 2, 1), ("muscle %", 14, 2, 0.1),
    ("muscle mass kg", 16, 2, 0.05), ("fat-free weight kg", 18, 2, 0.05),
    ("water %", 20, 2, 0.1), ("resistance 50 kHz", 22, 2, 1), ("resistance 500 kHz", 24, 2, 1),
    ("bone mass kg", 26, 2, 0.05), ("visceral fat level", 28, 1, 1),
    ("subcutaneous fat %", 29, 2, 0.1), ("protein %", 31, 2, 0.1), ("body age", 33, 1, 1),
    ("pulse", 34, 1, 1), ("score", 35, 2, 0.1), ("body shape", 37, 1, 1), ("cardiac index", 38, 1, 0.1),
]
BODY_RESULT_BYTES = 39


def read_body_result(data):
    """Return the readings in a complete body result as {name: value}."""
    return {name: round(int.from_bytes(data[start:start + size], "little") * factor, 2)
            for name, start, size, factor in BODY_READINGS}


class Connection:
    """Sends messages to the scale and prints both sides.

    "async" marks functions that can pause, and "await" is where they do. While one
    waits for the scale, Python can still handle messages that arrive.
    """

    def __init__(self, client, reply_timeout=8):
        self.client = client
        self.reply_timeout = reply_timeout
        # A queue holds answers until ask_user_control takes them. Users only.
        self.answers = asyncio.Queue()
        self.last_weight = None
        self.body_result = b""
        self.chars = {char.uuid.lower(): char for service in client.services
                      for char in service.characteristics}

    async def listen(self):
        """Ask the scale to send us its answers and results as they happen."""
        for channel in (USER_CONTROL, COMMAND_REPLY, WEIGHT_RESULT, BODY_RESULT):
            if channel in self.chars:
                await self.client.start_notify(self.chars[channel], self._receiver(channel))

    def _receiver(self, channel):
        # Returns a function that remembers which channel it listens to.
        def receive(_sender, data):
            data = bytes(data)
            if channel == WEIGHT_RESULT:
                # The scale repeats this many times a second, so only show changes.
                if data != self.last_weight:
                    kilograms = int.from_bytes(data[1:3], "little") * 0.05
                    show("<-", channel, data, f"{kilograms:.2f} kg")
                self.last_weight = data
                return
            show("<-", channel, data)
            if channel == USER_CONTROL:
                self.answers.put_nowait(data)
            elif channel == BODY_RESULT:
                # It arrives in two parts, so join them before reading it.
                self.body_result += data
                if len(self.body_result) >= BODY_RESULT_BYTES:
                    print("\n  THE SCALE'S RESULTS:")
                    for name, value in read_body_result(self.body_result).items():
                        print(f"    {name:<20}{value:g}")
                    print()
                    self.body_result = b""
        return receive

    async def send(self, channel, data, meaning=""):
        """Print a message and write it to one of the scale's channels."""
        if channel not in self.chars:
            raise SetupError(f"this scale has no '{NAMES[channel]}' channel")
        show("->", channel, data, meaning)
        char = self.chars[channel]
        # Ask the scale to confirm that it arrived, if this channel can do that.
        await self.client.write_gatt_char(char, data, response="write" in char.properties)

    async def ask_user_control(self, data, meaning):
        """Send a user command and return its answer: 20, command, result, ..."""
        while not self.answers.empty():
            self.answers.get_nowait()  # Forget anything left from before.
        await self.send(USER_CONTROL, data, meaning)
        try:
            while True:
                answer = await asyncio.wait_for(self.answers.get(), self.reply_timeout)
                if len(answer) >= 3 and answer[:2] == bytes([0x20, data[0]]):
                    return answer
        except asyncio.TimeoutError:
            raise SetupError(f"no answer from the scale: {meaning}") from None


async def register(connection, person, number, pin, formula):
    """Open or create the user, then send the profile. Returns the user number."""
    now = datetime.datetime.now(datetime.timezone.utc)
    await connection.send(TIME, time_message(now), "UTC time")
    answer = await connection.ask_user_control(open_user_message(number, pin),
                                               f"open user {number}, PIN {pin}")
    if answer[2] == 1:
        print(f"  user {number} already exists, so it will be updated")
    else:
        print(f"  the scale has no user {number} with that PIN (answer {answer[2]}); adding one")
        answer = await connection.ask_user_control(new_user_message(pin), f"new user, PIN {pin}")
        if answer[2] != 1 or len(answer) < 4:
            raise SetupError("the scale could not add a user; it may already have 8")
        number = answer[3]
        print(f"  THE SCALE ADDED USER {number}")
        answer = await connection.ask_user_control(open_user_message(number, pin),
                                                   f"open user {number}, PIN {pin}")
        if answer[2] != 1:
            raise SetupError(f"the scale would not open its new user {number}")
    for channel, data, meaning in profile_messages(person, formula):
        await connection.send(channel, data, meaning)
    await connection.send(COMMAND, switch_message(number), "measure body fat and show it")
    return number


def read_person(args):
    """Get the chosen person from users.json, here or on the server."""
    if args.from_server:
        # The server's copy is private, so reading it needs sudo there. The options
        # stop ssh from opening a normal session or asking for a password.
        # DEVNULL gives ssh no keyboard input, so it can't take the "yes" typed later.
        result = subprocess.run(
            ["ssh", "-o", "RemoteCommand=none", "-o", "RequestTTY=no", "-o", "BatchMode=yes",
             args.from_server, f"sudo -n cat {SERVER_USERS}"],
            stdin=subprocess.DEVNULL, capture_output=True, text=True, encoding="utf-8", timeout=30)
        if result.returncode != 0:
            raise SetupError(f"could not read {SERVER_USERS} on {args.from_server}: {result.stderr.strip()}")
        text, source = result.stdout, f"{args.from_server}:{SERVER_USERS}"
    else:
        if not args.users.exists():
            raise SetupError(f"{args.users} not found; copy users.example.json to make it, or use --from-server")
        text, source = args.users.read_text(encoding="utf-8"), str(args.users)
    try:
        people = scale_users.parse(text)
    except ValueError as error:
        raise SetupError(f"mistake in {source}: {error}") from None
    if args.user > len(people):
        raise SetupError(f"{source} has {len(people)} people, so there is no person {args.user}")
    print(f"Using person {args.user} from {source}")
    return people[args.user - 1]  # Lists count from 0.


def preview(person, args):
    """Print every message that --apply would send, without sending any."""
    print("\nMessages to the scale (all numbers are hexadecimal):")
    show("->", TIME, time_message(datetime.datetime.now(datetime.timezone.utc)), "UTC time")
    show("->", USER_CONTROL, open_user_message(args.user, args.pin), f"open user {args.user}, PIN {args.pin}")
    show("->", USER_CONTROL, new_user_message(args.pin), "new user, only if that one doesn't exist")
    for message in profile_messages(person, args.formula):
        show("->", *message)  # The * passes the three values separately.
    show("->", COMMAND, switch_message(args.user), "measure body fat and show it")


async def run(args):
    person = read_person(args)
    args.pin = person["key"]  # The same PIN the Wi-Fi server sends.
    preview(person, args)
    if not args.apply:
        print("\nNothing was sent. Add --apply to send it.")
        return
    if input("\nType yes to send these to the scale: ").strip().lower() != "yes":
        raise SetupError("cancelled, nothing was sent")

    # Imported here so the preview also works without Bleak installed.
    from bleak import BleakClient, BleakScanner
    address = args.address or runpy.run_path(str(MAC_FILE))["SCALE_MAC"]
    print("\nTap the scale with your foot to wake it. Looking for up to 60 seconds...")
    device = await BleakScanner.find_device_by_address(address, timeout=60)
    if device is None:
        raise SetupError("the scale was not found")
    async with BleakClient(device, timeout=20) as client:
        print("Connected.")
        await check(client)
        connection = Connection(client)
        await connection.listen()
        print("\nSending ('->' is to the scale, '<-' is from it):")
        number = await register(connection, person, args.user, args.pin, args.formula)
        print(f"\nPROFILE SENT for user {number}.")
        if number != args.user:
            print(f"NOTE: the scale chose user {number}, not {args.user}. Tell Claude before weighing in.")
        print("Now step on barefoot and stay on until the display finishes.\n"
              "Listening for 90 seconds; press Ctrl+C to stop early.")
        for _ in range(90):
            if not client.is_connected:
                print("The scale disconnected, which is normal when it goes to sleep.")
                break
            await asyncio.sleep(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apply", action="store_true", help="send the messages (asks first)")
    parser.add_argument("--user", type=int, default=1, choices=range(1, 9),
                        help="which person in users.json; default is the first")
    parser.add_argument("--users", type=pathlib.Path, default=HERE / "users.json")
    parser.add_argument("--from-server", metavar="NAME", help="read users.json from this server with ssh")
    parser.add_argument("--formula", type=int, default=3, choices=range(1, 7))
    parser.add_argument("--address", help="Bluetooth address; default is SCALE_MAC in pythonTest/secrets.py")
    args = parser.parse_args()
    try:
        asyncio.run(run(args))
    except SetupError as error:
        raise SystemExit(f"\nStopped: {error}")
    except KeyboardInterrupt:
        print("\nStopped listening.")


if __name__ == "__main__":
    main()
