"""Reads users.json, the list of people the scale should recognise.

The first person in the list is user 1 on the scale, the second is user 2, and
so on, up to 8. Keep people in the same order, or their weigh-ins get mixed up.
users.example.json shows the format. "name" is only for you; the scale never
gets it.
"""

import csv
import datetime
import json

MAX_USERS = 8
# NEW: the shortest app_token that is accepted. It stops an empty value, or a
# placeholder that was never replaced, from working as a password.
MIN_TOKEN_LENGTH = 32


def _number(person, metric, us, factor):
    """Read a value given in either unit, for example height_cm or height_in."""
    # These are only equal if both units are given or neither is.
    if (metric in person) == (us in person):
        raise ValueError(f"needs either {metric} or {us}")
    name = metric if metric in person else us
    value = person[name]
    # bool is checked too because Python counts true and false as numbers.
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise ValueError(f"{name} must be a number")
    return value if name == metric else value * factor


def _last_weights(weights_path):
    """Each user's newest weight in weights.csv, as {user number: kilograms}."""
    newest = {}
    if weights_path.exists():
        with weights_path.open(newline="") as file:
            for row in csv.DictReader(file):
                when, user = row["time_utc"], int(row["user"])
                # These times all have the same format, so comparing them as text
                # also puts them in time order.
                if user not in newest or when > newest[user][0]:
                    newest[user] = (when, float(row["kg"]))
    return {user: kilograms for user, (when, kilograms) in newest.items()}


def load(path, weights_path, today=None):
    """Return the users as dictionaries, ready for scale_protocol.login_reply.

    Raises ValueError if something in the file is wrong or missing.
    """
    if not path.exists():
        return []
    return parse(path.read_text(encoding="utf-8"), _last_weights(weights_path), today)


# NEW: this whole function, used by scale_app.py. It is separate from parse() so
# that a mistake in someone's token never stops the scale from getting its users,
# and a mistake in a height or birthday never locks the app out.
def app_tokens(path):
    """Return (user number, token, name) for each person who has a usable app_token."""
    if not path.exists():
        return []
    people = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(people, list):
        raise ValueError("it must be a list of people")
    found = []
    # The numbering is the same as in parse(): the first person is user 1.
    for number, person in enumerate(people, start=1):
        token = person.get("app_token") if isinstance(person, dict) else None
        if isinstance(token, str) and len(token) >= MIN_TOKEN_LENGTH:
            found.append((number, token, person.get("name")))
    return found


def parse(text, last_weights=None, today=None):
    """Do the same for the text of a users.json file."""
    today = today or datetime.date.today()
    last_weights = last_weights or {}
    people = json.loads(text)
    if not isinstance(people, list) or len(people) > MAX_USERS:
        raise ValueError(f"it must be a list of up to {MAX_USERS} people")

    users = []
    for number, person in enumerate(people, start=1):
        try:
            if not isinstance(person, dict):
                raise ValueError("must be inside { }")
            if person.get("sex") not in ("male", "female"):
                raise ValueError('sex must be "male" or "female"')
            try:
                born = datetime.date.fromisoformat(person.get("birthday"))
            except (TypeError, ValueError):
                # "from None" hides the original, more technical error.
                raise ValueError('birthday must look like "1990-12-31"') from None
            # True counts as 1 here, so this subtracts a year if their birthday
            # hasn't come yet this year.
            age = today.year - born.year - ((today.month, today.day) < (born.month, born.day))
            height = round(_number(person, "height_cm", "height_in", 2.54))
            # Only used until this person's first recognised weigh-in.
            weight = _number(person, "weight_kg", "weight_lb", 0.45359237)
            weight = last_weights.get(number, weight)
            # The limits for age and height are the ones the Qardio app used.
            for name, value, low, high in (("age", age, 3, 120), ("height in cm", height, 40, 240),
                                           ("weight in kg", weight, 5, 300)):
                if not low <= value <= high:
                    raise ValueError(f"{name} must be from {low} to {high}")
        except ValueError as error:
            raise ValueError(f"person {number}: {error}") from None
        users.append({
            "number": number,
            "female": person["sex"] == "female",
            "age": age,
            "birthday": born,  # Only used by scale_register.py.
            "height_cm": height,
            "last_weight_kg": weight,
            # Yolanda's system gives everyone a fixed number from 1000 to 9999,
            # which works like a PIN over Bluetooth. This makes 1111, 2222, ...
            "key": number * 1111,
        })
    return users
