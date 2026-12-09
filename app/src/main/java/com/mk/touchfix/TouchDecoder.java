package com.mk.touchfix;

/**
 * Decodes Linux multitouch "protocol B" input events (as produced by the
 * goodix-ts driver) into pointer actions in the same order Android would
 * deliver them: pointer-ups, then a move, then pointer-downs.
 *
 * Pure Java, no Android dependencies, so it can be unit-tested on a PC.
 */
public final class TouchDecoder {

    // event types
    public static final int EV_SYN = 0x00;
    public static final int EV_KEY = 0x01;
    public static final int EV_ABS = 0x03;
    // EV_SYN codes
    public static final int SYN_REPORT = 0;
    public static final int SYN_DROPPED = 3;
    // EV_ABS codes
    public static final int ABS_MT_SLOT = 0x2f;
    public static final int ABS_MT_TOUCH_MAJOR = 0x30;
    public static final int ABS_MT_POSITION_X = 0x35;
    public static final int ABS_MT_POSITION_Y = 0x36;
    public static final int ABS_MT_TRACKING_ID = 0x39;

    // Actions (same values as android.view.MotionEvent)
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MOVE = 2;
    public static final int ACTION_CANCEL = 3;
    public static final int ACTION_POINTER_DOWN = 5;
    public static final int ACTION_POINTER_UP = 6;

    public static final int MAX_SLOTS = 10;

    /** Receives decoded actions. Arrays are only valid during the call. */
    public interface Sink {
        /**
         * @param action      one of the ACTION_* constants
         * @param actionIndex index into the arrays of the pointer that changed
         * @param count       number of pointers in the arrays
         * @param ids         pointer ids (0..MAX_SLOTS-1)
         * @param xs          raw x per pointer
         * @param ys          raw y per pointer
         * @param majors      raw touch major per pointer
         */
        void onAction(int action, int actionIndex, int count,
                      int[] ids, int[] xs, int[] ys, int[] majors);
    }

    private static final class Slot {
        int trackingId = -1;   // -1 = no contact
        int x, y, major;
    }

    private final Slot[] slots = new Slot[MAX_SLOTS];
    private int curSlot = 0;

    // What has been delivered to the sink so far (indexed by slot).
    private final boolean[] sentDown = new boolean[MAX_SLOTS];
    private final int[] sentX = new int[MAX_SLOTS];
    private final int[] sentY = new int[MAX_SLOTS];
    private final int[] sentMajor = new int[MAX_SLOTS];

    private final Sink sink;

    // scratch buffers
    private final int[] ids = new int[MAX_SLOTS];
    private final int[] xs = new int[MAX_SLOTS];
    private final int[] ys = new int[MAX_SLOTS];
    private final int[] majors = new int[MAX_SLOTS];

    private boolean dropping = false;

    public TouchDecoder(Sink sink) {
        this.sink = sink;
        for (int i = 0; i < MAX_SLOTS; i++) slots[i] = new Slot();
    }

    public void feed(int type, int code, int value) {
        if (type == EV_SYN) {
            if (code == SYN_DROPPED) {
                // Events were lost; drop everything until the next report
                // and cancel any gesture in progress.
                dropping = true;
                cancelAll();
                return;
            }
            if (code == SYN_REPORT) {
                if (dropping) {
                    dropping = false;
                    // After a drop the slot state is unreliable: forget it.
                    for (Slot s : slots) s.trackingId = -1;
                    return;
                }
                flush();
            }
            return;
        }
        if (dropping || type != EV_ABS) return;
        switch (code) {
            case ABS_MT_SLOT:
                curSlot = (value >= 0 && value < MAX_SLOTS) ? value : -1;
                break;
            case ABS_MT_TRACKING_ID:
                if (curSlot >= 0) slots[curSlot].trackingId = value;
                break;
            case ABS_MT_POSITION_X:
                if (curSlot >= 0) slots[curSlot].x = value;
                break;
            case ABS_MT_POSITION_Y:
                if (curSlot >= 0) slots[curSlot].y = value;
                break;
            case ABS_MT_TOUCH_MAJOR:
                if (curSlot >= 0) slots[curSlot].major = value;
                break;
            default:
                break;
        }
    }

    private int countSent() {
        int n = 0;
        for (int i = 0; i < MAX_SLOTS; i++) if (sentDown[i]) n++;
        return n;
    }

    /** Fill scratch arrays with all pointers currently delivered as down. */
    private int fillSent() {
        int n = 0;
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (!sentDown[i]) continue;
            ids[n] = i;
            xs[n] = sentX[i];
            ys[n] = sentY[i];
            majors[n] = sentMajor[i];
            n++;
        }
        return n;
    }

    private int indexOf(int slot, int n) {
        for (int i = 0; i < n; i++) if (ids[i] == slot) return i;
        return -1;
    }

    private void flush() {
        // 1) Pointer ups (including a contact that was replaced by a new
        //    tracking id in the same slot).
        for (int s = 0; s < MAX_SLOTS; s++) {
            if (!sentDown[s]) continue;
            boolean stillDown = slots[s].trackingId >= 0;
            boolean replaced = stillDown && slots[s].trackingId != lastId[s];
            if (!stillDown || replaced) {
                int n = fillSent();
                int idx = indexOf(s, n);
                int action = (n == 1) ? ACTION_UP : ACTION_POINTER_UP;
                sink.onAction(action, idx, n, ids, xs, ys, majors);
                sentDown[s] = false;
            }
        }

        // 2) One move for pointers that stayed down and changed position.
        boolean moved = false;
        for (int s = 0; s < MAX_SLOTS; s++) {
            if (!sentDown[s]) continue;
            Slot sl = slots[s];
            if (sl.x != sentX[s] || sl.y != sentY[s] || sl.major != sentMajor[s]) {
                sentX[s] = sl.x;
                sentY[s] = sl.y;
                sentMajor[s] = sl.major;
                moved = true;
            }
        }
        if (moved) {
            int n = fillSent();
            sink.onAction(ACTION_MOVE, 0, n, ids, xs, ys, majors);
        }

        // 3) Pointer downs.
        for (int s = 0; s < MAX_SLOTS; s++) {
            Slot sl = slots[s];
            if (sl.trackingId < 0 || sentDown[s]) continue;
            sentDown[s] = true;
            lastId[s] = sl.trackingId;
            sentX[s] = sl.x;
            sentY[s] = sl.y;
            sentMajor[s] = sl.major;
            int n = fillSent();
            int idx = indexOf(s, n);
            int action = (n == 1) ? ACTION_DOWN : ACTION_POINTER_DOWN;
            sink.onAction(action, idx, n, ids, xs, ys, majors);
        }
    }

    private final int[] lastId = new int[MAX_SLOTS];

    /** Cancel any gesture in progress (e.g. after SYN_DROPPED or on exit). */
    public void cancelAll() {
        if (countSent() == 0) return;
        int n = fillSent();
        sink.onAction(ACTION_CANCEL, 0, n, ids, xs, ys, majors);
        for (int i = 0; i < MAX_SLOTS; i++) sentDown[i] = false;
    }

    /** True if a contact is currently down. */
    public boolean anyDown() {
        return countSent() > 0;
    }
}
