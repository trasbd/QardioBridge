# QardioBase X Wi-Fi protocol notes

Each item is marked **seen** (captured from the real scale on 2026-12-26) or
**from app** (read in the decompiled Qardio app) or **from server** (read in
Yolanda's own server program, `wsp_open` v1.0.17, without running it).

## What the scale does after a weigh-in

- **Seen:** joins Wi-Fi, gets an address by DHCP, looks up
  `basex-us.getqardio.com`, then connects to port 443 with TLS 1.2.
- **Seen:** it accepts a self-signed certificate, and also a Let's Encrypt one.
- **Seen:** it always connects to port 443. With `:8444` in its server address it
  still used 443.
- **Seen:** it identifies itself as `esp-idf/1.0 esp32`.
- **Seen:** it sends one request with no body:
  `GET https://basex-us.getqardio.com:443/yolanda/wsp?code=<hex> HTTP/1.0`

Yolanda/Qingniu is the company whose SDK is inside the Qardio app.

## The `code` value

**Seen:** 41 bytes, written as hex. Decrypted with the project's own key on 2026-12-26.

| Bytes | Content | Certainty |
|---|---|---|
| 0 | `26`, the message type: request for the user list | Seen; meaning from server |
| 1 | `12` = 18, the length of the whole message once decrypted | Seen; the count matches |
| 2-7 | A hardware address, one higher than the scale's Wi-Fi address | Seen; probably its Bluetooth address |
| 8-39 | The encrypted part: AES-128, ECB mode, filled up with zero bytes | Seen; the project's key decrypts it |
| 40 | Check byte: the sum of bytes 0-7 and the decrypted bytes, low 8 bits | Seen; the sum matches (`F4`) |

The encrypted part decrypts to text, which is itself 9 bytes written as hex:

    2900030000053D002E

**From server:** the last four bytes are the model (`053D`) and hardware (`002E`).
The third byte (`03`) must be copied into the reply. The other bytes' meaning is
unknown. This message never contains the weight; that comes in a later one.

**Seen:** the scale showed `EE04` when the reply was `{}`, and `EE09` when it had a
wrongly formatted server address. **From server:** `EE01` = wrong key, `EE02` = bad
check byte, `EE03` = unknown message, `EE04` = server error. `EE09` is not listed.

## The conversation (from server, confirmed on the scale)

**Seen:** on 2026-12-26 the scale accepted these replies. In two weigh-ins it sent
`26`, `22` and then `21`, all within about 10 seconds, and both saved weights
matched its display. With no users in the reply, it sent user `FF` and left the
other measurements (such as body fat) at zero. With a user, it sent everything.

**Seen:** the scale keeps weigh-ins it could not send. After three failed uploads, the
next weigh-in sent four `21` messages: the three stored ones, newest first, then the
new one. Each had its own original time.

| Scale sends | Meaning | Reply starts with |
|---|---|---|
| `26` | Asks for its users (Qardio version) | `A6`, 125 bytes |
| `22` | Finished updating its settings | `A2 04 01` |
| `21` | A weigh-in | `A1 04 00` |

Every reply ends with a check byte (sum of all earlier bytes, low 8 bits). It is
written as uppercase hex, filled up with zero bytes to a multiple of 16, encrypted
with AES-128 ECB, written as hex again, and sent with `0X` in front.

The `A6` reply:

| Bytes | Content |
|---|---|
| 0-2 | `A6 7D 00` (`7D` = 125, the length) |
| 3-12 | UTC time: year (low byte first), month, day, hour, minute, second, weekday (Monday = 1), `00 00` |
| 13 | Display unit: 1 = kg, 2 = lb |
| 14 | `00`, apparently "no firmware update" |
| 15 | Byte 10 of the decrypted question |
| 16-119 | Eight user slots of 13 bytes, all zero when empty |
| 120-123 | `AABBCCDD`, a placeholder |
| 124 | Check byte |

### A user slot (from server, confirmed on the scale)

| Bytes | Content | Example |
|---|---|---|
| 0 | User number, 1 to 8 | `01` |
| 1 | `01` = female, `00` = male | `00` |
| 2 | Height, whole centimeters | `B2` = 178 |
| 3 | Height, tenths of a centimeter | `00` |
| 4 | Age | `24` = 36 |
| 5 | Always zero | `00` |
| 6 | Body fat formula | `03` |
| 7-8 | PIN, high byte first | `04 57` = 1111 |
| 9-10 | Last weight in hundredths of a kilogram, high byte first | `1F E5` = 81.65 kg |
| 11-12 | Switches, high byte first | `00 00` |

**Height is not one two-byte number.** Yolanda's server splits it at the decimal point.
**Seen:** when the height was sent high byte first (`00 B2`), the scale still recognised the
person and measured resistance and pulse, but sent zeros for BMI, body fat and
everything else that needs a height. With the order above, it sent all of them.

**Seen:** the scale asks for this list before it finishes measuring, so changes apply
to the same weigh-in. It recognised a person whose last weight was right, but not when
it was 2 to 5 kg off.

**Switches.** Yolanda's documentation says 1 means "show". The Qardio app treats 1 as
"off", and the scale agrees with the app:

| Value | What the scale did (seen) |
|---|---|
| 0 | Measured and showed everything |
| 1 | Only weighed |
| 2 | Measured resistance and pulse, but only showed the weight |
| 255 | Only weighed |

The value 2 was only tried while the height was wrong.

**Formulas.** From server, the default is 3, and it is the only one seen working. 1, 2,
4, 5 and 6 were only tried while the height was wrong. The app adds 10 for athletes.

### A weigh-in (`21`)

114 bytes once decrypted. Byte 8 is the user number (`FF` = not recognised), bytes
9-15 are the UTC time (year low byte first), and bytes 23-24 are the weight in
hundredths of a kilogram, high byte first. **Seen:** the weight is always in
kilograms, whatever unit the display uses.

These readings are also high byte first. Divide by the last column to get the value.
Zero means "not measured".

| Bytes | Reading | Divide by |
|---|---|---|
| 26-27 | resistance 50khz | 1 |
| 29-30 | resistance 500khz | 1 |
| 32-33 | bmi | 100 |
| 35-36 | body fat percent | 100 |
| 38-39 | body shape | 10 |
| 41-42 | fat free weight kg | 100 |
| 44-45 | subcutaneous fat percent | 100 |
| 47-48 | visceral fat level | 100 |
| 50-51 | water percent | 100 |
| 53-54 | skeletal muscle percent | 100 |
| 56-57 | muscle mass kg | 100 |
| 59-60 | bone mass kg | 100 |
| 62-63 | protein percent | 100 |
| 65-66 | bmr kcal | 1 |
| 68-69 | body age | 100 |
| 77-78 | score | 100 |
| 80-81 | pulse | 100 |
| 83-84 | cardiac index | 100 |
| 112 | Formula used | 1 |
| 113 | Check byte | |

The names come from Yolanda's server program. **Seen:** with a profile that worked, they
closely matched the results the same scale sent over Bluetooth a few minutes earlier.
The unit of "resistance" is probably ohms.

**Seen:** the scale shows its results before it sends this message, so it calculates
them itself.

`scale_protocol.py` implements this, `scale_server.py` uses it, and `scale_log.py`
explains each message in `conversation.log`.

## Weigh-ins for the app

This part was designed for this project and has nothing to do with Qardio or Yolanda.
`scale_app.py` implements it, on the same address and port as the scale's uploads.

    GET /app/weigh-ins?after=3 HTTP/1.1
    Host: scale.example.com
    Authorization: Bearer <app_token>

The reply, shortened here, has one entry for each of that person's weigh-ins:

```json
{
  "user": 1,
  "name": "Sam",
  "weigh_ins": [
    {
      "id": "20261227T100509Z-user1",
      "time_utc": "2026-12-27T10:05:09+00:00",
      "weight_kg": 81.65,
      "body_fat_percent": 20.5,
      "pulse": null
    }
  ],
  "next_after": 4
}
```

An entry has every reading in the weigh-in table above, under the same names as in the
JSON files. `null` means "not measured".

**Asking only for new weigh-ins.** `after` is a position in `weights.csv`, not a time. The
app saves `next_after` once it has stored the weigh-ins, then sends it as `after` the next
time. Without `after`, everything is sent. A time would not be safe, because the scale can
upload an older weigh-in after a newer one. `next_after` counts everyone's rows, so it can
grow by more than the number of entries received.

If `after` is past the end of the file, everything is sent again. If rows are removed from
`weights.csv` by hand, a request without `after` is needed to be sure that nothing is missed.

**Avoiding duplicates.** The same weigh-in always has the same `id`.

| Status | Meaning |
|---|---|
| 200 | The weigh-ins are in the reply; the list may be empty |
| 400 | `after` is not a whole number |
| 401 | The token is missing or wrong |
| 404 | Unknown address |
| 405 | Not a `GET` request |
| 500 | The server had a problem; its log says which |

Errors are JSON too, such as `{"error": "missing or wrong token"}`.

## Setting the server and key over Bluetooth (from app)

During setup, the app downloaded `serverURL`, `OTAURL` and `secretKey` from
Qardio and sent them to the scale. No fallback key was found in the app. The app
stored its copy in the `scalex_encryption_key` preferences.

Each command is `[command] [total length] [index] [data...] [sum of all previous bytes, low 8 bits]`.
Text is sent in pieces of up to 16 bytes, numbered from 1.

| Step | Command | Data | Reply |
|---|---|---|---|
| 1 | `0x60` start Wi-Fi setup | index = number of name pieces; some versions add a mode byte | `0x61` |
| 2 | `0x62` network name | base64 of the name, in pieces | `0x63` |
| 3 | `0x64` start password | index = number of pieces | `0x65` |
| 4 | `0x66` password | plain text, in pieces | `0x67` |
| 5 | `0x68` start server address | index = number of pieces | `0x69` |
| 6 | `0x6A` server address | plain text, in pieces | `0x6B` |
| 7 | `0x6E` start update address | index = number of pieces | `0x6F` |
| 8 | `0x70` update address | plain text, in pieces | `0x71` |
| 9 | `0x72` encryption key | index 1, exactly 16 characters | `0x73`, third byte `01` = accepted |

**From app:** if the scale has service `FFE0`, commands go to `FFE2` and replies
come back on `FFE1`. Otherwise they use `FFF2` and `FFF1`.

**Seen:** this scale (model `BX00`, firmware `V03`) has no `FFE0` service, so
setup uses `FFF2`/`FFF1`. It also has `FFE2`/`FFE1`, used for other commands.

**From app:** writing `10 01 00 11` to `FFE2` asks for the scale's features. In the reply
(starting `20 10`), if the lowest bit of byte 7 is set, step 1 needs a mode byte
of `01`. After the key is accepted, the scale may send `0x74`; the app answers
`0x75`, and `0x77` then says whether Wi-Fi connected (third byte `01` = yes).

`scale_setup.py` does all of this. **Seen:** the real scale accepted all of these without registering a user first.

**From Yolanda's documentation:** the server address needs a port, and the scale
adds its data right after `?code=`, for example
`https://basex-us.getqardio.com:443/yolanda/wsp?code=`.

**Seen:** after an address without the port and `?code=` was sent, the scale joined
Wi-Fi but did not look up the server name. After the corrected address was sent, it
connected and uploaded again. The name does not have to be Qardio's: the scale also
works with a different name.

## Users and results over Bluetooth (from app)

**Seen:** the scale accepted all of these from `scale_register.py`, except "add user",
which was not needed. A user sent only over Wi-Fi could be opened over Bluetooth with the
same number and PIN, so both use one list. At the next weigh-in, the Wi-Fi profile
replaced the Bluetooth one.

Numbers are low byte first here, unlike most of the Wi-Fi ones.

| Channel | Data | Example |
|---|---|---|
| `2A2B` time | The same 10 bytes as in the `A6` reply | |
| `2A9F` open user | `02`, number, PIN | `02 01 57 04` |
| `2A9F` add user | `01`, PIN | `01 57 04` |
| `2A8C` sex | `01` = female, `00` = male | `00` |
| `2A8E` height | Centimeters, two bytes | `B2 00` |
| `2A85` birthday | Year (two bytes), month, day | `C6 07 05 14` |
| `2A80` age | One byte | `24` |
| `2AFF` formula | Formula, activity level | `03 00` |
| `FFE2` switches | `13 00`, user number, switches, check byte | `13 00 01 00 14` |

`2A9F` answers with `20`, the command, then the result: `01` means it worked. After "add
user", the next byte is the new user's number.

The results arrive on `2A9C` in two parts, 39 bytes in all. `BODY_READINGS` in
`scale_register.py` lists the positions. The live weight is on `2A9D`: bytes 1-2, times
0.05 kg.

**Seen:** a weigh-in made while a laptop was connected over Bluetooth was not sent to the
Wi-Fi server.

## Network note

The laptop's Wi-Fi connection does not receive the scale's broadcast "who has
this address?" (ARP) requests, so the scale cannot find the laptop unless the
laptop contacts it first. The wired Pi receives them normally.
