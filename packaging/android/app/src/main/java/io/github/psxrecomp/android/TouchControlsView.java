package io.github.psxrecomp.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.hardware.input.InputManager;
import android.util.SparseIntArray;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.libsdl.app.SDLActivity;

/**
 * On-screen PlayStation pad drawn over SDL's surface.
 *
 * Each control sends the keyboard key the runtime binds to that button by
 * default (keybinds.ini), through SDL's own key path, so touch input reaches
 * the guest exactly like a keyboard. Several fingers work at once and a finger
 * may slide between controls. MENU holds Select+R1, the runtime's default
 * shortcut for its save-state menu.
 *
 * Like the Lost Odyssey port, the pad hides itself while a physical
 * controller is connected; MENU stays.
 */
final class TouchControlsView extends View implements InputManager.InputDeviceListener {
    // Controls, in hit-test order.
    private static final int UP = 0, DOWN = 1, LEFT = 2, RIGHT = 3;
    private static final int CROSS = 4, CIRCLE = 5, SQUARE = 6, TRIANGLE = 7;
    private static final int L1 = 8, L2 = 9, R1 = 10, R2 = 11;
    private static final int SELECT = 12, START = 13, MENU = 14;
    private static final int COUNT = 15;

    /** Android key codes matching the runtime's default keyboard bindings. */
    private static final int[] KEYS = {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_A,
        KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_R,
        KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_ENTER, 0,
    };
    private static final String[] LABELS = {
        "", "", "", "", "", "", "", "", "L1", "L2", "R1", "R2", "SELECT", "START", "MENU",
    };

    private final InputManager inputManager;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF[] areas = new RectF[COUNT];
    /** Controls each finger presses, as a bit mask per pointer id. */
    private final SparseIntArray fingers = new SparseIntArray();
    /** Fingers holding each control, so a key goes up only when the last lifts. */
    private final int[] holders = new int[COUNT];
    private float dpadCx, dpadCy, dpadRadius;
    private boolean padVisible = true;

    TouchControlsView(Context context) {
        super(context);
        inputManager = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
        for (int i = 0; i < COUNT; i++) areas[i] = new RectF();
        stroke.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        setHapticFeedbackEnabled(true);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        inputManager.registerInputDeviceListener(this, null);
        refreshControllers();
    }

    @Override
    protected void onDetachedFromWindow() {
        inputManager.unregisterInputDeviceListener(this);
        releaseAll();
        super.onDetachedFromWindow();
    }

    @Override public void onInputDeviceAdded(int deviceId) { refreshControllers(); }
    @Override public void onInputDeviceRemoved(int deviceId) { refreshControllers(); }
    @Override public void onInputDeviceChanged(int deviceId) { refreshControllers(); }

    private void refreshControllers() {
        boolean controller = false;
        for (int id : inputManager.getInputDeviceIds()) {
            InputDevice device = inputManager.getInputDevice(id);
            if (device == null || device.isVirtual()) continue;
            int sources = device.getSources();
            if ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                controller = true;
                break;
            }
        }
        if (padVisible == !controller) return;
        padVisible = !controller;
        releaseAll();
        invalidate();
    }

    /** Releases every key the overlay holds (pause, hide, detach). */
    void releaseAll() {
        for (int i = 0; i < COUNT; i++) {
            if (holders[i] > 0) {
                holders[i] = 0;
                send(i, false);
            }
        }
        fingers.clear();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float unit = Math.min(w, h) / 9f;          // one button diameter
        float margin = unit * 0.45f;
        // D-pad, lower left.
        dpadRadius = unit * 1.45f;
        dpadCx = margin + dpadRadius;
        dpadCy = h - margin - dpadRadius;
        float arm = dpadRadius * 0.38f;
        areas[UP].set(dpadCx - arm, dpadCy - dpadRadius, dpadCx + arm, dpadCy - arm);
        areas[DOWN].set(dpadCx - arm, dpadCy + arm, dpadCx + arm, dpadCy + dpadRadius);
        areas[LEFT].set(dpadCx - dpadRadius, dpadCy - arm, dpadCx - arm, dpadCy + arm);
        areas[RIGHT].set(dpadCx + arm, dpadCy - arm, dpadCx + dpadRadius, dpadCy + arm);
        // Face buttons, lower right, in the PlayStation diamond.
        float r = unit * 0.5f;
        float gap = unit * 0.95f;
        float fx = w - margin - dpadRadius;
        float fy = h - margin - dpadRadius;
        circle(TRIANGLE, fx, fy - gap, r);
        circle(CROSS, fx, fy + gap, r);
        circle(SQUARE, fx - gap, fy, r);
        circle(CIRCLE, fx + gap, fy, r);
        // Shoulders, upper corners.
        float sw = unit * 1.5f, sh = unit * 0.7f, top = unit * 0.5f;
        areas[L2].set(margin, top, margin + sw, top + sh);
        areas[L1].set(margin, top + sh * 1.25f, margin + sw, top + sh * 2.25f);
        areas[R2].set(w - margin - sw, top, w - margin, top + sh);
        areas[R1].set(w - margin - sw, top + sh * 1.25f, w - margin, top + sh * 2.25f);
        // Select / Start, bottom centre; MENU, top centre.
        float pw = unit * 1.3f, ph = unit * 0.5f;
        areas[SELECT].set(w / 2f - pw - unit * 0.2f, h - margin - ph, w / 2f - unit * 0.2f, h - margin);
        areas[START].set(w / 2f + unit * 0.2f, h - margin - ph, w / 2f + pw + unit * 0.2f, h - margin);
        areas[MENU].set(w / 2f - pw / 2f, top * 0.6f, w / 2f + pw / 2f, top * 0.6f + ph);
        text.setTextSize(unit * 0.28f);
        stroke.setStrokeWidth(Math.max(2f, unit * 0.05f));
    }

    private void circle(int id, float cx, float cy, float r) {
        areas[id].set(cx - r, cy - r, cx + r, cy + r);
    }

    private boolean active(int id) {
        return padVisible || id == MENU;
    }

    /** Controls under (x, y), as a bit mask. The d-pad yields diagonals. */
    private int hit(float x, float y) {
        int mask = 0;
        float dx = x - dpadCx, dy = y - dpadCy;
        float distance = (float) Math.hypot(dx, dy);
        if (padVisible && distance <= dpadRadius * 1.15f && distance >= dpadRadius * 0.12f) {
            double angle = Math.toDegrees(Math.atan2(dy, dx));   // 0 = right, 90 = down
            if (angle > -67.5 && angle < 67.5) mask |= 1 << RIGHT;
            if (angle > 22.5 && angle < 157.5) mask |= 1 << DOWN;
            if (angle > 112.5 || angle < -112.5) mask |= 1 << LEFT;
            if (angle > -157.5 && angle < -22.5) mask |= 1 << UP;
            return mask;
        }
        float slack = Math.min(getWidth(), getHeight()) / 9f * 0.12f;
        for (int id = CROSS; id < COUNT; id++) {
            if (!active(id)) continue;
            RectF a = areas[id];
            if (x >= a.left - slack && x <= a.right + slack && y >= a.top - slack && y <= a.bottom + slack) {
                mask |= id == MENU ? (1 << MENU) : (1 << id);
                break;
            }
        }
        return mask;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        int index = event.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                update(event.getPointerId(index), hit(event.getX(index), event.getY(index)));
                break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < event.getPointerCount(); i++) {
                    update(event.getPointerId(i), hit(event.getX(i), event.getY(i)));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                update(event.getPointerId(index), 0);
                fingers.delete(event.getPointerId(index));
                break;
            case MotionEvent.ACTION_CANCEL:
                releaseAll();
                break;
            default:
                break;
        }
        return true;
    }

    private void update(int pointer, int mask) {
        int before = fingers.get(pointer, 0);
        if (before == mask) return;
        fingers.put(pointer, mask);
        boolean pressedNew = false;
        for (int id = 0; id < COUNT; id++) {
            int bit = 1 << id;
            if ((mask & bit) != 0 && (before & bit) == 0) {
                if (holders[id]++ == 0) {
                    send(id, true);
                    pressedNew = true;
                }
            } else if ((mask & bit) == 0 && (before & bit) != 0) {
                if (--holders[id] == 0) send(id, false);
            }
        }
        if (pressedNew) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        invalidate();
    }

    private static void send(int id, boolean down) {
        if (id == MENU) {
            // Select+R1: the runtime's save-state menu shortcut.
            key(KEYS[SELECT], down);
            key(KEYS[R1], down);
        } else {
            key(KEYS[id], down);
        }
    }

    private static void key(int code, boolean down) {
        if (down) SDLActivity.onNativeKeyDown(code);
        else SDLActivity.onNativeKeyUp(code);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (padVisible) {
            drawDpad(canvas);
            drawFace(canvas, TRIANGLE, Color.rgb(64, 226, 160));
            drawFace(canvas, CIRCLE, Color.rgb(255, 102, 102));
            drawFace(canvas, CROSS, Color.rgb(124, 178, 232));
            drawFace(canvas, SQUARE, Color.rgb(255, 105, 248));
            for (int id = L1; id <= START; id++) drawPill(canvas, id);
        }
        drawPill(canvas, MENU);
    }

    private int alphaFor(int id) {
        return holders[id] > 0 ? 200 : 90;
    }

    private void drawDpad(Canvas canvas) {
        for (int id = UP; id <= RIGHT; id++) {
            fill.setColor(Color.argb(alphaFor(id), 230, 230, 240));
            canvas.drawRoundRect(areas[id], 8f, 8f, fill);
        }
        fill.setColor(Color.argb(90, 230, 230, 240));
        float arm = dpadRadius * 0.38f;
        canvas.drawRect(dpadCx - arm, dpadCy - arm, dpadCx + arm, dpadCy + arm, fill);
    }

    private void drawFace(Canvas canvas, int id, int symbolColor) {
        RectF a = areas[id];
        float cx = a.centerX(), cy = a.centerY(), r = a.width() / 2f;
        fill.setColor(Color.argb(alphaFor(id), 30, 30, 36));
        canvas.drawCircle(cx, cy, r, fill);
        stroke.setColor(Color.argb(holders[id] > 0 ? 255 : 170, Color.red(symbolColor),
                Color.green(symbolColor), Color.blue(symbolColor)));
        float s = r * 0.45f;
        switch (id) {
            case TRIANGLE:
                path.reset();
                path.moveTo(cx, cy - s);
                path.lineTo(cx + s * 0.95f, cy + s * 0.7f);
                path.lineTo(cx - s * 0.95f, cy + s * 0.7f);
                path.close();
                canvas.drawPath(path, stroke);
                break;
            case CIRCLE:
                canvas.drawCircle(cx, cy, s, stroke);
                break;
            case CROSS:
                canvas.drawLine(cx - s, cy - s, cx + s, cy + s, stroke);
                canvas.drawLine(cx - s, cy + s, cx + s, cy - s, stroke);
                break;
            default:
                canvas.drawRect(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.85f, cy + s * 0.85f, stroke);
                break;
        }
    }

    private void drawPill(Canvas canvas, int id) {
        RectF a = areas[id];
        float radius = a.height() / 2f;
        fill.setColor(Color.argb(alphaFor(id), 30, 30, 36));
        canvas.drawRoundRect(a, radius, radius, fill);
        text.setColor(Color.argb(holders[id] > 0 ? 255 : 190, 235, 235, 245));
        float baseline = a.centerY() - (text.descent() + text.ascent()) / 2f;
        canvas.drawText(LABELS[id], a.centerX(), baseline, text);
    }
}
