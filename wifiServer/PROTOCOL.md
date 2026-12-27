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

**Seen:** 41 bytes, written as hex. Decrypted with our own key on 2026-12-26.

| Bytes | Content | Certainty |
|---|---|---|
| 0 | `26`, the message type: "who are your users?" | Seen; meaning from server |
| 1 | `12` = 18, the length of the whole message once decrypted | Seen; the count matches |
| 2-7 | A hardware address, one higher than the scale's Wi-Fi address | Seen; probably its Bluetooth address |
| 8-39 | The encrypted part: AES-128, ECB mode, filled up with zero bytes | Seen; our key decrypts it |
| 40 | Check byte: the sum of bytes 0-7 and the decrypted bytes, low 8 bits | Seen; the sum matches (`F4`) |

The encrypted part decrypts to text, which is itself 9 bytes written as hex:

    2900030000053D002E

**From server:** the last four bytes are the model (`053D`) and hardware (`002E`).
The third byte (`03`) must be copied into the reply. The other bytes' meaning is
unknown. This message never contains the weight; that comes in a later one.

**Seen:** the scale showed `EE04` when we replied with `{}`, and `EE09` when it had a
wrongly formatted server address. **From server:** `EE01` = wrong key, `EE02` = bad
check byte, `EE03` = unknown message, `EE04` = server error. `EE09` isn't listed.

## The conversation (from server, confirmed on the scale)

**Seen:** on 2026-12-26 the scale accepted these replies. In two weigh-ins it sent
`26`, `22` and then `21`, all within about 10 seconds, and both saved weights
matched its display. With no users registered, it sent user `FF` and left the
other measurements (such as body fat) at zero.

**Seen:** the scale keeps weigh-ins it couldn't send. After three failed uploads, the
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

In a weigh-in (`21`), byte 8 is the user number (`FF` = not recognised), bytes 9-15
are the UTC time, and bytes 23-24 are the weight in hundredths of a kilogram, high
byte first.

`scale_protocol.py` implements this and `scale_server.py` uses it.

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

**Seen:** after we sent an address without the port and `?code=`, the scale joined
Wi-Fi but didn't look up the server name. After we sent the corrected address, it
connected and uploaded again. The name doesn't have to be Qardio's: the scale also
works with one of our own.

## Network note

The laptop's Wi-Fi connection does not receive the scale's broadcast "who has
this address?" (ARP) requests, so the scale can't find the laptop unless the
laptop contacts it first. The wired Pi receives them normally.
