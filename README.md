# QardioBLE

Use a QardioARM blood pressure cuff over Bluetooth, without the official Qardio app.

The Android app starts a reading, shows the result, and saves it to
[Health Connect](https://developer.android.com/health-and-fitness/health-connect).
The repo also has a few small Python scripts for exploring Qardio devices from a computer.

This is a personal project. It is not affiliated with Qardio and is not a medical device.

## What's in here

| Folder | What it is |
| --- | --- |
| [`QardioBLE/`](QardioBLE) | Android app (Kotlin, Jetpack Compose) for the QardioARM |
| [`pythonTest/`](pythonTest) | Python test scripts for the QardioARM and a Qardio scale |

## Android app

You need a phone with Bluetooth, Health Connect and **Android 13 or newer**. The project's
`minSdk` is 26, so it will install on older versions, but the Bluetooth code uses calls that
were added in Android 13.

### Build and install

Open the inner `QardioBLE/` folder (not the repo root) in Android Studio and run it on your
phone. Or, with JDK 17 or newer, the Android SDK, and USB debugging turned on:

```sh
cd QardioBLE
./gradlew installDebug
```

On Windows, use `.\gradlew.bat installDebug`.

### Take a reading

1. Open the app and allow the Bluetooth and location permissions.
2. Tap **Enable Health Connect** and allow it to write blood pressure and heart rate.
   Without this, readings are shown but not saved.
3. Put the cuff on and make sure it is awake.
4. Tap **Connect + Start QardioARM**. The cuff starts inflating once it is connected.

The numbers update during the measurement. Only the final result is saved to Health Connect.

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
