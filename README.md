# TouchFix

Makes the **Anbernic RG Rotate** touchscreen work in Unity games that ignore it (for example **MTG Arena**).

## Why

The Rotate's touch panel (`goodix-ts`) reports itself to Android as a touchscreen **and** a stylus (input source `0x5002`). Some Unity games treat that as a pen and ignore your finger: buttons light up but never trigger. Touches sent as a plain touchscreen (source `0x1002`, like `adb shell input tap`) work fine.

TouchFix runs in the background as the adb shell user. It takes exclusive control of the touch panel, reads your finger touches and sends them back to Android as an ordinary touchscreen. No root needed.

## Easiest: the app (no PC)

1. Install **Shizuku** on the Rotate (free: https://shizuku.rikka.app/download/) and start it with **Wireless debugging** (Shizuku shows the steps).
2. Download **TouchFix.apk** from the [latest release](../../releases/latest) and install it.
3. Open TouchFix, grant the Shizuku permission, tap **Start TouchFix**.

TouchFix keeps running after you close the app. After a reboot, start Shizuku again, then tap Start in TouchFix.

## Alternative: install and start from a Windows PC

1. Download **TouchFix.zip** from the [latest release](../../releases/latest) and unzip it.
2. Turn on **USB debugging** on the Rotate and plug it into the PC.
3. Double-click **install-and-start.bat**. Allow USB debugging on the Rotate if it asks.
4. Unplug. TouchFix keeps running until you stop it or reboot.

After a reboot, run `install-and-start.bat` again (or start it on the device, below).

## Start / stop on the Rotate itself (no PC)

Use LADB (or any app with an adb shell over Wireless debugging):

```
sh /data/local/tmp/touchfix/start.sh
sh /data/local/tmp/touchfix/stop.sh
```

From a PC: `stop.bat`.

## Safety

- TouchFix checks that it can send touches **before** it takes over the panel. If it can't, it exits and leaves the touchscreen alone.
- If sending touches keeps failing, it releases the panel and exits.
- If anything goes wrong, **reboot** (hold power). The touchscreen is always back to normal after a reboot.

## Options

Pass options to `start.sh`, e.g. `sh /data/local/tmp/touchfix/start.sh -v`

| Option | Meaning |
|---|---|
| `-v` | verbose log |
| `--min-press <ms>` | minimum press length for quick taps (default 60) |
| `--name <name>` | touch device name (default `goodix-ts`) |
| `--device <path>` | touch device path, e.g. `/dev/input/event0` |
| `--max <n>` | panel's raw max coordinate (default 720) |
| `--no-grab` | testing only: don't take over the panel (touches get doubled) |

Log: `/data/local/tmp/touchfix/touchfix.log`
