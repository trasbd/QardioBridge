# QardioBLE

Use a QardioARM blood pressure cuff and a QardioBase X scale without the official Qardio app
or Qardio's servers, which have shut down.

The Android app starts a reading, shows the result, and saves it to
[Health Connect](https://developer.android.com/health-and-fitness/health-connect).
The Wi-Fi server receives weigh-ins straight from the scale, so you can step on it without
opening an app. The repo also has a few small Python scripts for exploring Qardio devices from
a computer.

This is a personal project. It is not affiliated with Qardio and is not a medical device.

## What's in here

| Folder | What it is |
| --- | --- |
| [`QardioBLE/`](QardioBLE) | Android app (Kotlin, Jetpack Compose) for the QardioARM |
| [`wifiServer/`](wifiServer) | Python server and setup tool for the QardioBase X's own Wi-Fi uploads |
| [`pythonTest/`](pythonTest) | Python test scripts for the QardioARM and a Qardio scale |

## Android app

You need a phone with Bluetooth, Health Connect and **Android 14 or newer**.

### Build and install

The app includes [trasbd-android-lib](https://github.com/trasbd/trasbd-android-lib), code shared
with my other apps, as a Git submodule. Get it along with this repo:

```sh
git clone --recurse-submodules https://github.com/trasbd/QardioBLE.git
```

If you already cloned the repo and `QardioBLE/trasbd-lib/` is missing or empty, run
`git submodule update --init`.

Open the inner `QardioBLE/` folder (not the repo root) in Android Studio and run it on your
phone.

### Take a reading

1. Open the app and allow the Bluetooth and location permissions.
2. Tap **Enable Health Connect** and allow it to write blood pressure and heart rate.
   Without this, readings are shown but not saved.
3. Put the cuff on and make sure it is awake.
4. Tap **Connect + Start QardioARM**. The cuff starts inflating once it is connected.

The numbers update during the measurement. Only the final result is saved to Health Connect.

## QardioBase X over Wi-Fi

After a weigh-in, the scale joins your Wi-Fi and sends the result to Qardio's server, which no
longer exists. This replaces that server with one on your own computer and saves each weigh-in
to a CSV file.

It has been tested with one scale (model `BX00`, firmware `V03`). For now it saves **weight
only**. The scale sends zeros for body fat and the rest, probably because no user is registered
on it.

> [!WARNING]
> Setup replaces the encryption key, server address and Wi-Fi details stored on the scale. The
> old key can't be recovered. The server also sends the scale an empty user list, which may
> remove users saved by the Qardio app.

You need Python 3, a computer with Bluetooth for the setup, 2.4 GHz Wi-Fi, and a name for the
server that your network can look up, such as a local DNS record in
[Pi-hole](https://pi-hole.net).

### Set up the scale

1. Install Bleak with `pip install bleak`, and put the scale's Bluetooth address in
   `pythonTest/secrets.py` as described under [Python scripts](#python-scripts).
2. Check that the scale can be found. This changes nothing on it:

   ```sh
   cd wifiServer
   python scale_setup.py
   ```

3. Write the new settings. It asks for your Wi-Fi details, then for a final `yes`. Replace
   `scale.example.com` with your server's name, both times:

   ```sh
   python scale_setup.py --apply --server-url "https://scale.example.com:443/yolanda/wsp?code=" --update-url "http://scale.example.com/no-updates/"
   ```

   Keep the `:443`. The address must include a port, but the scale connects to 443 even if you
   give a different one.

   The update address is where the scale would look for new firmware. Nothing needs to be
   running there.

This creates `scale_key.txt`, which Git ignores. Keep a private backup: the server can't read
the scale's messages without it. If you lose it, run the setup again to make a new key.

### Run the server

In `wifiServer/`, make a certificate. The scale accepts one you made yourself:

```sh
openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -keyout key.pem -out cert.pem -subj "/CN=scale"
```

To try it out, start the server and step on the scale. It needs port 443, which on Linux usually
means running it with `sudo`:

```sh
python scale_server.py --cert cert.pem --key key.pem --port 443
```

The weight is added to `captures/weights.csv`. The scale's display is set to pounds; add
`--unit kg` for kilograms. The server only uses Python's standard library.

If the server is off, the scale keeps the weigh-ins it couldn't send and uploads them after a
later one. We've seen it do this with three.

### Keep it running on a Raspberry Pi

[`qardio-scale.service`](wifiServer/qardio-scale.service) runs the server all the time on Linux,
under its own restricted account. From `wifiServer/`, with the certificate and `scale_key.txt`
there:

```sh
sudo useradd --system --no-create-home --shell /usr/sbin/nologin qardio-scale
sudo install -d /opt/qardio-scale
sudo install -d -g qardio-scale -m 750 /etc/qardio-scale
sudo install -m 644 scale_server.py scale_protocol.py /opt/qardio-scale/
sudo install -g qardio-scale -m 640 cert.pem key.pem scale_key.txt /etc/qardio-scale/
sudo install -m 644 qardio-scale.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now qardio-scale
```

Weigh-ins go to `/var/lib/qardio-scale/weights.csv`. To see what it's doing, run
`journalctl -u qardio-scale`.

The service listens on port 8444, and only for the Pi itself, because it expects
[Caddy](https://caddyserver.com) to have port 443 and pass the scale's requests on. If nothing
else uses port 443, the comments in the service file say what to change instead. For Caddy, add
this to the Caddyfile:

```caddyfile
scale.example.com {
	# Only allow devices on your own network.
	@outside not remote_ip private_ranges
	abort @outside

	reverse_proxy https://127.0.0.1:8444 {
		transport http {
			# The server's homemade certificate, on this same computer.
			tls_insecure_skip_verify
		}
	}
}
```

The scale also accepts the Let's Encrypt certificate that Caddy gets by itself for a public
domain name.

### If it doesn't work

| Problem | What to check |
| --- | --- |
| The scale shows `EE09` | It didn't reach the server when we saw this. Check the server's name, its DNS record, and that it answers on port 443 |
| The scale shows `EE04` | It reached the server but didn't get a reply it could use. Check the server's output |
| The server shows no connection | Some Wi-Fi setups don't pass on the scale's search for the server. Pinging the scale from the server helped here, and so should a wired server |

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
and this project isn't affiliated with Yolanda.

## Python scripts

These need Python 3 and [Bleak](https://github.com/hbldh/bleak), a Bluetooth library:

```sh
cd pythonTest
pip install bleak
python scan.py
```

`scan.py` lists nearby Bluetooth devices. Use it to find your devices' addresses, then put them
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

To take a reading, turn on indications for the measurement characteristic, then write `F1 01` to
the control characteristic. `F1 02` should cancel a reading, but nothing in this repo uses it yet.

The app reads these bytes from each measurement message:

| Byte | Meaning |
| --- | --- |
| 0 | Flags. Bit 4 (`0x10`) is set on the final result and clear while measuring |
| 1 | Systolic pressure (mmHg) |
| 3 | Diastolic pressure (mmHg) |
| 7 | Pulse (bpm) |

The app treats a pulse of 0 with a systolic value of 250 or more as a failed reading.

## License

[MIT](LICENSE)
