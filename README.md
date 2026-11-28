# ESP32 Tuner + Stepper – Android App

Classic Bluetooth (SPP) companion app for the ESP32 firmware.

## Features
- Scan / connect to device named **ESP32-Tuner**
- Select **Microphone** or **Motor** mode
- Microphone mode: live tuner output (note, frequency, cents)
- Motor mode: enter number of steps + Left / Right buttons

## How to build the APK

1. Install **Android Studio** (Hedgehog / Iguana or newer recommended).
2. Open the folder `ESP32TunerApp` as a project.
3. Let Gradle sync (it will download the Android Gradle Plugin and dependencies).
4. Connect a phone or start an emulator.
5. **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
6. The APK will be at  
   `app/build/outputs/apk/debug/app-debug.apk`

You can also use **Run** (green triangle) to install and launch directly.

## Permissions
The app requests:
- `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` (Android 12+)
- Location (only on older Android for classic discovery)

## Pairing tip
You can pre-pair the ESP32 in the phone’s Bluetooth settings.  
The app will automatically use the already-paired device named `ESP32-Tuner`.

## Protocol
All commands are plain text lines ending with `\n`:

| Command     | Action                          |
|-------------|---------------------------------|
| `MIC`       | Enter microphone / tuner mode   |
| `STEPPER`   | Enter stepper / motor mode      |
| `Q`         | Return to idle                  |
| `L400`      | Move left 400 microsteps        |
| `R200`      | Move right 200 microsteps       |

The ESP32 streams tuner results and status messages back as text lines.
