# QardioBridge

Use a QardioARM blood pressure cuff and a QardioBase X scale without the official Qardio app
or Qardio's servers, which have shut down.

The Android app starts a reading, shows the result, and saves it to
[Health Connect](https://developer.android.com/health-and-fitness/health-connect).
The Wi-Fi server receives weigh-ins straight from the scale, so no app needs to be
opened for a weigh-in. The app can also show the latest one. The repository also has a few small Python scripts for exploring Qardio devices from
a computer.

This is a personal project. It is not affiliated with Qardio and is not a medical device.

## Repository contents

| Folder | What it is |
| --- | --- |
| [`QardioBridge/`](QardioBridge) | Android app (Kotlin, Jetpack Compose) for the QardioARM, which also shows weigh-ins from the server |
| [`wifiServer/`](wifiServer) | Python server and setup tool for the QardioBase X's own Wi-Fi uploads |
| [`pythonTest/`](pythonTest) | Python test scripts for the QardioARM and a Qardio scale |

## Android app

A phone with Bluetooth, Health Connect and **Android 14 or newer** is required.

### Build and install

The app includes [trasbd-android-lib](https://github.com/trasbd/trasbd-android-lib), code shared
with other apps by the same author, as a Git submodule. Clone it along with this repository:

```sh
git clone --recurse-submodules https://github.com/trasbd/QardioBridge.git
```

If the repository is already cloned and `QardioBridge/trasbd-lib/` is missing or empty, run
`git submodule update --init`.

Open the inner `QardioBridge/` folder (not the repository root) in Android Studio and run it on
the phone.

### Take a reading

1. Open the app and allow the Bluetooth and location permissions. Android requires
   location access to scan for the cuff.
2. Under **HealthConnect Permissions**, tap **Grant Permission** and allow it to write blood
   pressure and heart rate. Without this, readings are shown but not saved.
3. Put the cuff on and make sure it is awake.
4. Tap **Start Reading**. The cuff starts inflating once it is connected.

The numbers update during the measurement. Only the final result is saved to Health Connect.

The cuff card shows the battery level while connected, and the reason when a reading fails. The
cuff takes AAA batteries.

The console at the bottom shows each step, the start command and the bytes received from the
cuff. **Open Log**, in the menu at the top right, opens a file with the same information, including earlier readings. The log is
excluded from cloud backups.

### Show the latest weigh-in

This needs the Wi-Fi server [on a Raspberry Pi](#keep-it-running-on-a-raspberry-pi) and
[a token](#give-weigh-ins-to-the-app).

1. Open the menu at the top right and tap **Scale Server**. Enter the server's name, such as `scale.example.com`,
   and the token, then tap **Save**.
2. Tap **Get Weight**. The phone must be on the same network as the server.

The card shows the newest weigh-in, its time, and the readings the scale measured. It is empty again
after the app is restarted.

Each weigh-in is saved to Health Connect: weight, body fat, lean mass, bone mass, water, BMR and
pulse. The first time, this includes every earlier weigh-in on the server. After that, only
weigh-ins from a week before the newest saved one are requested. Every weigh-in also stays on the
server.

The token is stored where other apps cannot read it, and is excluded from cloud backups.

## QardioBase X over Wi-Fi

After a weigh-in, the scale joins the Wi-Fi network and sends the result to Qardio's server, which no
longer exists. This replaces that server with a self-hosted one and saves each weigh-in
to readable files.

The scale recognises up to eight people and works out their body fat, water, muscle and other
readings itself. The server gives it the list of people and saves what it sends back. This has
been tested with one scale (model `BX00`, firmware `V03`) and one person.

> [!WARNING]
> Setup replaces the encryption key, server address and Wi-Fi details stored on the scale. The
> old key cannot be recovered. The server also sends the scale its own list of users at every
> weigh-in, which may replace users saved by the Qardio app.

The requirements are Python 3, a computer with Bluetooth for the setup, 2.4 GHz Wi-Fi, and a
name for the server that the local network can look up, such as a local DNS record in
[Pi-hole](https://pi-hole.net).

### Set up the scale

1. Install Bleak with `pip install bleak`, and put the scale's Bluetooth address in
   `pythonTest/secrets.py` as described under [Python scripts](#python-scripts).
2. Check that the scale can be found. This changes nothing on it:

   ```sh
   cd wifiServer
   python scale_setup.py
   ```

3. Write the new settings. The script asks for the Wi-Fi details, then for a final `yes`. Replace
   `scale.example.com` with the server's name, both times:

   ```sh
   python scale_setup.py --apply --server-url "https://scale.example.com:443/yolanda/wsp?code=" --update-url "http://scale.example.com/no-updates/"
   ```

   Keep the `:443`. The address must include a port, but the scale connects to 443 even if
   a different one is given.

   The update address is where the scale would look for new firmware. Nothing needs to be
   running there.

This creates `scale_key.txt`, which Git ignores. Keep a private backup: the server cannot read
the scale's messages without it. If the key is lost, run the setup again to make a new one.

### Add the people who use it

The scale needs to know who is on it to measure more than weight. In `wifiServer/`, copy
`users.example.json` to `users.json` and fill it in:

```json
[
  {
    "name": "Sam",
    "sex": "male",
    "birthday": "1990-05-20",
    "height_in": 70,
    "weight_lb": 180
  }
]
```

- For metric, use `height_cm` and `weight_kg` instead.
- The first person is user 1 on the scale, the second is user 2, and so on. Keep them in the
  same order, or their weigh-ins get mixed up.
- **The weight must be close to the person's real weight**, because the scale uses it to tell
  people apart. Being 2 to 5 kg (about 4 to 11 lb) off was too much. After the first recognised
  weigh-in, the server uses the newest saved weight instead.
- `name` is only a label for the reader and is not sent to the scale.

The server reads this file at every weigh-in, so changes do not need a restart. Git ignores it.

For body fat, stand barefoot and stay on until the display finishes. That took about 30 seconds.

### Run the server

In `wifiServer/`, make a certificate. The scale accepts a self-signed one:

```sh
openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -keyout key.pem -out cert.pem -subj "/CN=scale"
```

To test the setup, start the server and step on the scale. It needs port 443, which on Linux usually
means running it with `sudo`:

```sh
python scale_server.py --cert cert.pem --key key.pem --port 443
```

Weigh-ins are saved in `captures/`, described [below](#what-gets-saved). The scale's display is
set to pounds; add `--unit kg` for kilograms. The server only uses Python's standard library.

If the server is off, the scale keeps the weigh-ins it could not send and uploads them after a
later one. This behaviour was observed with three.

### What gets saved

| In the output folder | What it holds |
| --- | --- |
| `weights.csv` | One row for each weigh-in |
| `messages/` | One JSON file for each weigh-in, such as `2026-12-26_19-51-20_user1.json`. `unknown` in the name means the scale did not recognise the person |
| `conversation.log` | Both sides of every exchange with the scale: the hex as sent, then what it means |

The CSV and JSON have the same readings, and only what the scale sent: weight, body fat, BMI,
water, muscle, bone, protein, BMR, body age, pulse and more. A reading is empty (`null` in the
JSON) if the scale did not measure it. The JSON also has the scale's whole decoded message as hex.

- **Weight is in kilograms**, because that is what the scale sends, whatever its display shows.
- **`time_utc` is in UTC.** The JSON file names use the computer's own time zone.
- In the CSV, user `255` means the scale did not recognise the person.
- A message the server cannot read or does not know gets its own file in `messages/`.

These files hold health data, and `conversation.log` also has each user's sex, age, height,
weight and PIN. The encryption key is never written to them. Git ignores them in the usual
places, but not if another output folder inside the repository is chosen.

### Give weigh-ins to the app

The server can also send each person's saved weigh-ins to a phone. The Android app
[shows the newest one](#show-the-latest-weigh-in).

Access needs a secret token, one for each person. Make one:

```sh
python -c "import secrets; print(secrets.token_urlsafe(32))"
```

Add it to that person's entry in `users.json`, as one more line:

```json
"app_token": "the token from the command above"
```

A token shorter than 32 characters is ignored, and a person without one has no access. The token is
never sent to the scale. To check that it works, replace the server's name and the token here:

```sh
curl -H "Authorization: Bearer TOKEN" "https://scale.example.com/app/weigh-ins"
```

- Each token gives only that person's weigh-ins. Weigh-ins saved as user `255` are never sent.
- Changing the order of the people in `users.json` also changes whose weigh-ins a token gives.
- This expects a certificate that phones trust, such as the one Caddy gets
  [below](#keep-it-running-on-a-raspberry-pi). Android and `curl` refuse the self-signed one by
  default.

The request and reply are described in [`PROTOCOL.md`](wifiServer/PROTOCOL.md#weigh-ins-for-the-app).

### Keep it running on a Raspberry Pi

[`qardio-scale.service`](wifiServer/qardio-scale.service) runs the server all the time on Linux,
under its own restricted account. From `wifiServer/`, with the certificate, `scale_key.txt` and
`users.json` there:

```sh
sudo useradd --system --no-create-home --shell /usr/sbin/nologin qardio-scale
sudo install -d /opt/qardio-scale
sudo install -d -g qardio-scale -m 750 /etc/qardio-scale
sudo install -m 644 scale_server.py scale_app.py scale_protocol.py scale_users.py scale_log.py /opt/qardio-scale/
sudo install -g qardio-scale -m 640 cert.pem key.pem scale_key.txt users.json /etc/qardio-scale/
sudo install -m 644 qardio-scale.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now qardio-scale
```

Weigh-ins go to `/var/lib/qardio-scale/`, which needs `sudo` to read. To change the users later,
edit `/etc/qardio-scale/users.json`. To see what the server is doing, run
`journalctl -u qardio-scale`, or watch the conversation with the scale:

```sh
sudo tail -F /var/lib/qardio-scale/conversation.log
```

The service listens on port 8444, and only for the Pi itself, because it expects
[Caddy](https://caddyserver.com) to have port 443 and pass the scale's requests on. If nothing
else uses port 443, the comments in the service file say what to change instead. For Caddy, add
this to the Caddyfile:

```caddyfile
scale.example.com {
	# Only allow devices on the local network.
	@outside not remote_ip private_ranges
	abort @outside

	reverse_proxy https://127.0.0.1:8444 {
		transport http {
			# The server's self-signed certificate, on this same computer.
			tls_insecure_skip_verify
		}
	}
}
```

The scale also accepts the Let's Encrypt certificate that Caddy gets by itself for a public
domain name.

### Troubleshooting

| Problem | What to check |
| --- | --- |
| The scale shows `EE09` | When this was observed, the scale had not reached the server. Check the server's name, its DNS record, and that it answers on port 443 |
| The scale shows `EE04` | It reached the server but did not get a reply it could use. Check the server's output, which also reports mistakes in `users.json` |
| Weigh-ins are saved as user `255` | The scale did not recognise the person. Check that their weight in `users.json` is close to their real one |
| There is no body fat | Check that the person was recognised, was barefoot, and stayed on until the display finished |
| The server shows no connection | Some Wi-Fi setups do not pass on the scale's search for the server. Pinging the scale from the server helped here, and so should a wired server |

### Check the scale over Bluetooth

This step is not needed for normal use. `scale_register.py` sends one person's profile over Bluetooth,
like the Qardio app did, then prints the results the scale calculates. It helped find a mistake
in the Wi-Fi profile, because the two could be compared.

```sh
python scale_register.py            # Show the messages, but send nothing.
python scale_register.py --apply    # Send them, then listen to a weigh-in.
```

It needs Bleak and reads `users.json`. Use `--user 2` for the second person, or
`--from-server NAME` to read the file from the server with `ssh`. It never deletes users or
resets the scale, but it adds a user if the scale does not know that number and PIN. A weigh-in
made while it is connected may not reach the server.

The message formats are in [`PROTOCOL.md`](wifiServer/PROTOCOL.md).

### Where the protocol came from

The scale's Wi-Fi system was made by Yolanda (also called Qingniu), not Qardio. These public
repositories of theirs made this possible:

- [`qn_wsp_server_doc_english`](https://github.com/YolandaQingniu/qn_wsp_server_doc_english):
  how the scale and server talk to each other, including a request made for Qardio scales
- [`server-wsp-doc`](https://github.com/YolandaQingniu/server-wsp-doc): the server address
  format the scale needs (in Chinese)
- [`QNSDK_DOC_QARDIO`](https://github.com/YolandaQingniu/QNSDK_DOC_QARDIO): the Wi-Fi settings
  the Qardio app sent to the scale

The exact bytes came from studying the Qardio app and Yolanda's published server program
(`wsp_open` v1.0.17), then checking against a real scale. None of their code is included here,
and this project is not affiliated with Yolanda.

## Python scripts

These need Python 3 and [Bleak](https://github.com/hbldh/bleak), a Bluetooth library:

```sh
cd pythonTest
pip install bleak
python scan.py
```

`scan.py` lists nearby Bluetooth devices. Use it to find the devices' addresses, then put them
in a new file, `pythonTest/secrets.py`, which Git ignores:

```python
BPCUFF_MAC = "AA:BB:CC:DD:EE:FF"
SCALE_MAC = "AA:BB:CC:DD:EE:FF"
```

| Script | What it does |
| --- | --- |
| `scan.py` | Lists nearby Bluetooth devices |
| `bp.py` | Starts a QardioARM reading and prints the raw data for 90 seconds |
| `weight.py` | Connects to the scale and prints any raw data it sends (experimental) |

## How the QardioARM works over Bluetooth

The cuff uses the standard Bluetooth blood pressure service, plus one Qardio-specific
characteristic for starting and stopping.

| Purpose | UUID |
| --- | --- |
| Blood pressure service | `00001810-0000-1000-8000-00805f9b34fb` |
| Measurement (sent by the cuff) | `00002a35-0000-1000-8000-00805f9b34fb` |
| Control (written by the app) | `583cb5b3-875d-40ed-9098-c39eb0c1983d` |
| Battery service | `0000180f-0000-1000-8000-00805f9b34fb` |
| Battery level (read by the app) | `00002a19-0000-1000-8000-00805f9b34fb` |

The battery level is one byte. For this cuff (model A100), the Qardio app treats a level below 67
as low and below 60 as empty.

To take a reading, turn on indications for the measurement characteristic, then write `F1 01` to
the control characteristic. `F1 02` should cancel a reading, but nothing in this repository uses it yet.

The app reads these bytes from each measurement message:

| Byte | Meaning |
| --- | --- |
| 0 | Flags. Bit 4 (`0x10`) is set on the final result and clear while measuring |
| 1-2 | Systolic pressure (mmHg) |
| 3-4 | Diastolic pressure (mmHg) |
| 5-6 | Mean pressure (mmHg) |
| 7-8 | Pulse (bpm). Missing while measuring |

Each value is two bytes, low byte first.

A failed reading has a systolic value of 2047 (`FF 07`). The other three values then give the
reason:

| Diastolic | Mean | Pulse | Reason |
| --- | --- | --- | --- |
| 238 | 1 | 0 | Battery too low |
| 1 | 3 | 0 | Could not measure, reposition the cuff |
| 2 | 6 | 0 | Could not measure, reposition the cuff |
| 1 | 5 | 0 | Too much pressure |
| 2 | 8 | 0 | Unreliable measurement |

Any other combination is shown as a general failure. The reasons come from the Qardio app. Only the
battery failure has been received from a real cuff, as `04 FF 07 EE 00 01 00 00 00`.

## License

[MIT](LICENSE)
