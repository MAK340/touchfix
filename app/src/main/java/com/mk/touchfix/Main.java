package com.mk.touchfix;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * TouchFix: re-sends the RG Rotate's touchscreen as a plain touchscreen.
 *
 * The goodix-ts panel reports itself as touchscreen + stylus (source 0x5002),
 * and some Unity games (MTG Arena) ignore it. Touches injected as a plain
 * touchscreen (source 0x1002), like `adb shell input`, work fine.
 *
 * This program runs as the shell user (started through adb / LADB with
 * app_process). It takes exclusive control of the touchscreen device
 * (EVIOCGRAB), reads the raw finger events and injects them back through
 * InputManager as ordinary touchscreen events. When it exits, the grab is
 * released automatically and the touchscreen goes back to normal.
 */
public final class Main {

    private static final String DEFAULT_DEVICE_NAME = "goodix-ts";
    private static final int EVIOCGRAB = 0x40044590;
    private static final int EVENT_SIZE = 24; // struct input_event on 64-bit
    private static final int INJECT_MODE_ASYNC = 0;

    // Options
    private static String devicePath = null;
    private static String deviceName = DEFAULT_DEVICE_NAME;
    private static int rawMax = 720;          // ABS_MT_POSITION_X/Y max
    private static long minPressMs = 60;      // hold quick taps at least this long
    private static boolean grab = true;
    private static boolean verbose = false;

    // Injection state
    private static Object inputManager;
    private static Method injectMethod;
    private static int touchDeviceId = 0;
    private static long downTime = 0;
    private static int consecutiveFailures = 0;

    // Display state
    private static Object windowManager;
    private static Method rotationMethod;
    private static int rotation = 0;
    private static float dispW = 720, dispH = 720;

    public static void main(String[] args) {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--device") && i + 1 < args.length) devicePath = args[++i];
            else if (a.equals("--name") && i + 1 < args.length) deviceName = args[++i];
            else if (a.equals("--max") && i + 1 < args.length) rawMax = Integer.parseInt(args[++i]);
            else if (a.equals("--min-press") && i + 1 < args.length) minPressMs = Long.parseLong(args[++i]);
            else if (a.equals("--no-grab")) grab = false;
            else if (a.equals("-v")) verbose = true;
        }

        log("TouchFix starting");

        // 1) Make sure injection works BEFORE taking the touchscreen away.
        try {
            setUpInjection();
        } catch (Throwable t) {
            log("ERROR: cannot inject touches (" + t + "). Not grabbing the touchscreen. Exiting.");
            System.exit(2);
            return;
        }
        setUpDisplay();

        // 2) Find the touchscreen.
        if (devicePath == null) devicePath = findDevice(deviceName);
        if (devicePath == null) {
            log("ERROR: touchscreen '" + deviceName + "' not found in /dev/input. Exiting.");
            System.exit(3);
            return;
        }
        log("Touchscreen: " + devicePath + " (" + deviceName + "), raw max " + rawMax);

        FileInputStream in;
        try {
            in = new FileInputStream(devicePath);
        } catch (IOException e) {
            log("ERROR: cannot open " + devicePath + ": " + e);
            System.exit(4);
            return;
        }

        // 3) Take exclusive control so Android stops seeing the "stylus" touches.
        if (grab) {
            try {
                ioctlGrab(in.getFD());
                log("Grabbed touchscreen. Finger touches are now relayed as a plain touchscreen.");
            } catch (Throwable t) {
                log("ERROR: could not grab the touchscreen (" + t + "). Exiting so touches are not doubled.");
                closeQuietly(in);
                System.exit(5);
                return;
            }
        } else {
            log("Running WITHOUT grab (--no-grab): touches will be doubled. Testing only.");
        }

        final TouchDecoder decoder = new TouchDecoder(new TouchDecoder.Sink() {
            @Override
            public void onAction(int action, int actionIndex, int count,
                                 int[] ids, int[] xs, int[] ys, int[] majors) {
                inject(action, actionIndex, count, ids, xs, ys, majors);
            }
        });

        // 4) Relay loop.
        byte[] buf = new byte[EVENT_SIZE * 64];
        int have = 0;
        try {
            while (true) {
                int n = in.read(buf, have, buf.length - have);
                if (n < 0) break;
                have += n;
                int off = 0;
                while (have - off >= EVENT_SIZE) {
                    int type = u16(buf, off + 16);
                    int code = u16(buf, off + 18);
                    int value = s32(buf, off + 20);
                    decoder.feed(type, code, value);
                    off += EVENT_SIZE;
                }
                if (off > 0) {
                    System.arraycopy(buf, off, buf, 0, have - off);
                    have -= off;
                }
                if (consecutiveFailures >= 20) {
                    log("ERROR: injection keeps failing. Releasing the touchscreen and exiting.");
                    break;
                }
            }
        } catch (IOException e) {
            log("Read error: " + e);
        } finally {
            decoder.cancelAll();
            closeQuietly(in); // closing the fd releases the grab
            log("TouchFix stopped. Touchscreen is back to normal.");
        }
        System.exit(0);
    }

    // ---------------------------------------------------------------- inject

    private static void setUpInjection() throws Exception {
        Class<?> imClass = Class.forName("android.hardware.input.InputManager");
        Method getInstance = imClass.getDeclaredMethod("getInstance");
        getInstance.setAccessible(true);
        inputManager = getInstance.invoke(null);
        injectMethod = imClass.getMethod("injectInputEvent",
                Class.forName("android.view.InputEvent"), int.class);
        injectMethod.setAccessible(true);

        // Use the id of a device that supports touchscreen, like `input tap` does.
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d != null && (d.getSources() & InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) {
                    touchDeviceId = id;
                    break;
                }
            }
        } catch (Throwable ignored) {
            touchDeviceId = 0;
        }
        log("Injection ready (device id " + touchDeviceId + ")");
    }

    private static void inject(int action, int actionIndex, int count,
                               int[] ids, int[] xs, int[] ys, int[] majors) {
        long now = SystemClock.uptimeMillis();
        if (action == TouchDecoder.ACTION_DOWN) {
            downTime = now;
            updateDisplay(); // pick up rotation changes once per gesture
        }
        if (action == TouchDecoder.ACTION_UP && minPressMs > 0) {
            long held = now - downTime;
            if (held < minPressMs) {
                try {
                    Thread.sleep(minPressMs - held);
                } catch (InterruptedException ignored) {
                }
                now = SystemClock.uptimeMillis();
            }
        }

        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.id = ids[i];
            p.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = p;

            float[] xy = mapToDisplay(xs[i], ys[i]);
            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.x = xy[0];
            c.y = xy[1];
            c.pressure = 1.0f;
            c.size = 1.0f;
            float major = majors[i] > 0 ? majors[i] * (dispW / rawMax) : 1f;
            c.touchMajor = major;
            c.touchMinor = major;
            coords[i] = c;
        }

        int fullAction = action;
        if (action == TouchDecoder.ACTION_POINTER_DOWN || action == TouchDecoder.ACTION_POINTER_UP) {
            fullAction = action | (actionIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        }

        MotionEvent ev = MotionEvent.obtain(downTime, now, fullAction, count, props, coords,
                0, 0, 1f, 1f, touchDeviceId, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            Object ok = injectMethod.invoke(inputManager, ev, INJECT_MODE_ASYNC);
            if (Boolean.FALSE.equals(ok)) {
                consecutiveFailures++;
                if (verbose) log("inject returned false");
            } else {
                consecutiveFailures = 0;
            }
        } catch (Throwable t) {
            consecutiveFailures++;
            if (verbose) log("inject failed: " + t);
        } finally {
            ev.recycle();
        }
        if (verbose) log("action " + action + " idx " + actionIndex + " n " + count
                + " x " + xs[0] + " y " + ys[0]);
    }

    // --------------------------------------------------------------- display

    private static void setUpDisplay() {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Method gws = wmg.getDeclaredMethod("getWindowManagerService");
            gws.setAccessible(true);
            windowManager = gws.invoke(null);
            Class<?> iwm = windowManager.getClass();
            try {
                rotationMethod = iwm.getMethod("getDefaultDisplayRotation");
            } catch (NoSuchMethodException e) {
                rotationMethod = iwm.getMethod("getRotation");
            }
        } catch (Throwable t) {
            log("Note: rotation lookup unavailable (" + t + "); assuming rotation 0");
            rotationMethod = null;
        }
        updateDisplay();
        log("Display " + (int) dispW + "x" + (int) dispH + ", rotation " + rotation);
    }

    private static void updateDisplay() {
        if (rotationMethod != null) {
            try {
                rotation = ((Integer) rotationMethod.invoke(windowManager)) & 3;
            } catch (Throwable ignored) {
            }
        }
        try {
            Class<?> dmg = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Method gi = dmg.getDeclaredMethod("getInstance");
            gi.setAccessible(true);
            Object inst = gi.invoke(null);
            Method gdi = dmg.getDeclaredMethod("getDisplayInfo", int.class);
            gdi.setAccessible(true);
            Object info = gdi.invoke(inst, 0);
            Field lw = info.getClass().getField("logicalWidth");
            Field lh = info.getClass().getField("logicalHeight");
            dispW = lw.getInt(info);
            dispH = lh.getInt(info);
        } catch (Throwable ignored) {
            // keep previous values
        }
    }

    /** Map raw panel coordinates (0..rawMax) to the rotated logical display. */
    static float[] mapToDisplay(int rx, int ry) {
        float nx = rx / (float) rawMax; // 0..1 in panel space
        float ny = ry / (float) rawMax;
        float x, y;
        switch (rotation) {
            case 1: // 90
                x = ny;
                y = 1f - nx;
                break;
            case 2: // 180
                x = 1f - nx;
                y = 1f - ny;
                break;
            case 3: // 270
                x = 1f - ny;
                y = nx;
                break;
            default:
                x = nx;
                y = ny;
        }
        return new float[]{clamp(x) * (dispW - 1), clamp(y) * (dispH - 1)};
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    // ------------------------------------------------------------- low level

    private static String findDevice(String name) {
        // On the Rotate, /sys/class/input and /proc/bus/input are blocked for the
        // shell user, but `getevent -p` can still read device names.
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"getevent", "-p"});
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            String line;
            String cur = null;
            String found = null;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("add device")) {
                    int i = line.indexOf("/dev/input/");
                    cur = i >= 0 ? line.substring(i).trim() : null;
                } else if (line.startsWith("name:") && cur != null && found == null) {
                    String n = line.substring(5).trim();
                    if (n.length() >= 2 && n.startsWith("\"") && n.endsWith("\"")) {
                        n = n.substring(1, n.length() - 1);
                    }
                    if (n.equals(name)) found = cur;
                }
            }
            p.waitFor();
            if (found != null) return found;
        } catch (Exception e) {
            log("Note: getevent lookup failed (" + e + ")");
        }
        File[] files = new File("/dev/input").listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (!f.getName().startsWith("event")) continue;
            String sysName = readFirstLine("/sys/class/input/" + f.getName() + "/device/name");
            if (sysName != null && sysName.trim().equals(name)) return f.getAbsolutePath();
        }
        return null;
    }

    private static String readFirstLine(String path) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            byte[] b = new byte[256];
            int n = in.read(b);
            if (n <= 0) return null;
            String s = new String(b, 0, n, "UTF-8");
            int nl = s.indexOf('\n');
            return nl >= 0 ? s.substring(0, nl) : s;
        } catch (IOException e) {
            return null;
        } finally {
            closeQuietly(in);
        }
    }

    /** EVIOCGRAB through libcore (the shell user may open the device read-only). */
    private static void ioctlGrab(FileDescriptor fd) throws Exception {
        Class<?> libcore = Class.forName("libcore.io.Libcore");
        Field osField = libcore.getDeclaredField("os");
        osField.setAccessible(true);
        Object os = osField.get(null);
        Exception last = null;
        for (Method m : os.getClass().getMethods()) {
            if (!m.getName().equals("ioctlInt")) continue;
            Class<?>[] pt = m.getParameterTypes();
            try {
                m.setAccessible(true);
                if (pt.length == 2) {
                    // ioctlInt(fd, cmd): passes a pointer to an int (non-zero => grab)
                    m.invoke(os, fd, EVIOCGRAB);
                    return;
                } else if (pt.length == 3) {
                    Object arg = pt[2].getConstructor(int.class).newInstance(1); // Int32Ref(1)
                    m.invoke(os, fd, EVIOCGRAB, arg);
                    return;
                }
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw last;
        throw new NoSuchMethodException("ioctlInt");
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8);
    }

    private static int s32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | (b[o + 3] << 24);
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    private static void log(String s) {
        System.out.println("[touchfix] " + s);
        System.out.flush();
    }
}
