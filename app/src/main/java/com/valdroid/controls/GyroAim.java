package com.valdroid.controls;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import com.valdroid.InstanceSettings;

/**
 * Gyroscope aiming (after XDroid360's GyroAim, which came from Zomdroid's): while Attack is held
 * (drawing a bow), turning or tilting the phone turns the camera. Off by default, an option of the
 * instance.
 *
 * <p>Attack is the right trigger in the gamepad layout or on a physical pad, the left mouse button in
 * the keyboard-and-mouse layout. With the trigger the turn is added to the right stick, so the game
 * stays in its gamepad mode (a mouse movement would switch its button hints to the keyboard's); with
 * the mouse button it moves the mouse. Only in the world, while the game holds the mouse: never in a
 * menu or the inventory. Nothing in the game changes.
 *
 * <p>Every right-stick and trigger value passes {@link #axis} once on its way to the game (InputSink
 * with the native engine's backend, VirtualGamepad on box64), every mouse button {@link #mouseButton}.
 * The sensor is listened to only while aiming.
 */
public final class GyroAim implements SensorEventListener {
    private static final String TAG = "ValDroid/Gyro";

    /** The trigger pressed this far counts as Attack held. */
    private static final float TRIGGER_ON = 0.15f;
    /** Turn rate (rad/s) below which the phone counts as held still (hand tremor). */
    private static final float RATE_DEAD = 0.03f;
    /** Stick: the turn rate (rad/s) that gives full deflection at sensitivity 1. */
    private static final float FULL_RATE = 4f;
    /** Stick: a small turn still gets past the game's stick dead zone (the Input System's is 0.125). */
    private static final float ANTI_DEADZONE = 0.15f;
    /** Mouse: the share of the game's width one radian of turn moves the mouse at sensitivity 1. */
    private static final float MOUSE_PER_RAD = 0.25f;
    public static final float SENSITIVITY_MIN = 0.5f, SENSITIVITY_MAX = 5f, SENSITIVITY_DEFAULT = 1.5f;

    private static final int OFF = 0, STICK = 1, MOUSE = 2;
    private static final int RX = 2, RY = 3, RT = 5;

    private static final GyroAim INSTANCE = new GyroAim();

    public static GyroAim get() { return INSTANCE; }

    private boolean enabled, invertX, invertY;
    private float sensitivity = SENSITIVITY_DEFAULT;

    /** The real right stick and right trigger, as last sent to the game. */
    private float rightX, rightY, rightTrigger;
    private boolean leftMouse;
    private int mode = OFF;
    /** Stick mode: the deflection the phone's turn adds now. */
    private float gyroX, gyroY;
    private boolean loggedActive;

    private SensorManager sensors;
    private Sensor gyro;
    private Display display;
    private boolean listening;
    private long lastEventNs;

    private GyroAim() {}

    /** Whether the phone has a gyroscope at all (the settings offer the option only then). */
    public static boolean available(Context context) {
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        return sm != null && sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null;
    }

    /** The game is on screen: the instance's settings. From the UI thread. */
    public synchronized void start(Context context, String instanceName) {
        InstanceSettings is = instanceName != null ? new InstanceSettings(instanceName) : null;
        enabled = is != null && is.isGyroAim();
        sensitivity = is != null ? Math.max(SENSITIVITY_MIN, Math.min(SENSITIVITY_MAX, is.getGyroSensitivity()))
                : SENSITIVITY_DEFAULT;
        invertX = is != null && is.isGyroInvertX();
        invertY = is != null && is.isGyroInvertY();
        if (enabled && sensors == null && context != null) {
            Context app = context.getApplicationContext();
            sensors = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
            gyro = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            display = wm == null ? null : wm.getDefaultDisplay();
        }
        if (enabled) {
            Log.i(TAG, "gyroscope aim on, sensitivity " + sensitivity
                    + (invertX ? ", left-right inverted" : "") + (invertY ? ", up-down inverted" : "")
                    + (gyro == null ? ", but the phone has no gyroscope" : ""));
        }
        update();
    }

    /** The game left the screen: no sensor, no added turn. */
    public synchronized void stop() {
        enabled = false;
        leftMouse = false;
        update();
    }

    /** A right-stick or trigger value on its way to the game; returns the value to send. */
    public synchronized float axis(int axis, float value) {
        switch (axis) {
            case RX: rightX = value; return clamp(value + gyroX);
            case RY: rightY = value; return clamp(value + gyroY);
            case RT: rightTrigger = value; update(); return value;
            default: return value;
        }
    }

    /** A mouse button on its way to the game (GLFW 0 = left). */
    public synchronized void mouseButton(int button, boolean pressed) {
        if (button != 0) return;
        leftMouse = pressed;
        update();
    }

    /** Aiming or not, and how; the sensor on or off; the added turn goes when aiming stops. */
    private void update() {
        int now = !enabled ? OFF : rightTrigger >= TRIGGER_ON ? STICK : leftMouse ? MOUSE : OFF;
        if (now != mode) {
            if (mode == STICK) clearStick();
            mode = now;
            if (mode != OFF && !loggedActive) {
                loggedActive = true;
                Log.i(TAG, "aiming with the gyroscope (" + (mode == STICK ? "right stick" : "mouse") + ")");
            }
        }
        boolean want = mode != OFF && gyro != null;
        if (want == listening) return;
        listening = want;
        lastEventNs = 0;
        if (want) sensors.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
        else if (sensors != null) sensors.unregisterListener(this);
    }

    private void clearStick() {
        if (gyroX == 0 && gyroY == 0) return;
        gyroX = gyroY = 0;
        InputSink.sendRightStickRaw(rightX, rightY);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_GYROSCOPE) return;
        synchronized (this) {
            if (mode == OFF) return;
            long last = lastEventNs;
            lastEventNs = event.timestamp;
            if (last == 0) return;
            float dt = (event.timestamp - last) * 1e-9f;
            if (dt <= 0 || dt > 0.1f) return;   // a gap: not a turn
            // In the world only: in a menu or the inventory the game lets the mouse go.
            if (InputSink.hasMouseLockSignal() && !InputSink.isMouseLocked()) {
                if (mode == STICK) clearStick();
                return;
            }
            int rotation = display == null ? Surface.ROTATION_90 : display.getRotation();
            float yaw = yawRate(event.values, rotation) * (invertX ? -1 : 1);
            // Positive pitch looks up; the stick's and the mouse's y grow downwards.
            float pitch = -pitchRate(event.values, rotation) * (invertY ? -1 : 1);
            if (mode == STICK) {
                gyroX = deflection(yaw);
                gyroY = deflection(pitch);
                InputSink.sendRightStickRaw(clamp(rightX + gyroX), clamp(rightY + gyroY));
            } else {
                float k = MOUSE_PER_RAD * sensitivity * dt;
                if (Math.abs(yaw) < RATE_DEAD) yaw = 0;
                if (Math.abs(pitch) < RATE_DEAD) pitch = 0;
                if (yaw != 0 || pitch != 0) InputSink.sendLookDelta(yaw * k, pitch * k);
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    /** A turn rate as stick deflection: nothing below the tremor, then past the game's dead zone. */
    private float deflection(float rate) {
        if (Math.abs(rate) < RATE_DEAD) return 0;
        float d = Math.min(1f, Math.abs(rate) / FULL_RATE * sensitivity);
        d = ANTI_DEADZONE + (1f - ANTI_DEADZONE) * d;
        return Math.min(1f, d) * Math.signum(rate);
    }

    private static float clamp(float v) {
        return v > 1f ? 1f : (v < -1f ? -1f : v);
    }

    /**
     * Turning left-right: like a steering wheel (around the axis out of the screen) and around the
     * screen's vertical axis, which in landscape is the device's x axis. Positive to the right.
     */
    static float yawRate(float[] v, int rotation) {
        float up = rotation == Surface.ROTATION_270 ? -v[0]
                : rotation == Surface.ROTATION_90 ? v[0]
                : rotation == Surface.ROTATION_180 ? -v[1] : v[1];
        return -(v[2] + up);
    }

    /**
     * Tilting the top edge towards or away from the player: around the screen's horizontal axis,
     * which in landscape is the device's y axis. Positive when the top edge comes towards the
     * player, which looks up.
     */
    static float pitchRate(float[] v, int rotation) {
        return rotation == Surface.ROTATION_270 ? v[1]
                : rotation == Surface.ROTATION_90 ? -v[1]
                : rotation == Surface.ROTATION_180 ? -v[0] : v[0];
    }
}
