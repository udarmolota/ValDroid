// Derived from Zomdroid (MIT) — see NOTICE.
package com.valdroid.controls;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;

public class StickControlElement extends AbstractControlElement {
    public static final float SQRT_2 = (float) Math.sqrt(2.0);
    private static final float STICK_DEAD_ZONE = 0.3f;
    private final StickControlDrawable drawable;
    int pointerId = -1;
    /**
     * Gamepad-stick gain, kept from ValDroid's own stick: a thumb on glass overshoots, so the
     * camera (right) stick ships at 70%. Stored in the description's sensitivity field, where
     * DEFAULT_SENSITIVITY (2.0, what every layout without the field gets) means 1:1.
     */
    private float sensitivity;
    // OUTLINE (the original look) or CONSOLE; see ControlElementDescription.STICK_STYLES.
    private ControlElementDescription.Style style;

    // Floating joystick: while a finger holds the stick away from where the layout puts it, the
    // drawable sits under that finger and the layout position is remembered here. Everything the
    // editor and the saved layout see (describe, getCenterX/Y) keeps reporting the home position.
    private boolean displaced;
    private float homeX, homeY;

    // Swipe to look (ControlElementDescription.swipeLook), after XDroid360's VirtualPadView.moveLook:
    // the finger's speed, not its distance from the touch-down point, deflects the stick, so a
    // resting finger cannot keep the camera turning.
    private boolean swipeLook;
    private boolean swiping;                    // the current finger is a swipe, not a stick touch
    private float swipeLastX, swipeLastY;
    private long swipeLastTime;
    // No movement for this long = the finger stopped: the stick goes back to zero.
    private static final long SWIPE_IDLE_MS = 42;
    // XDroid360's tuning: full deflection at 1/9 of the reference speed below.
    private static final float SWIPE_BOOST = 9.0f;
    private final Runnable swipeIdle = () -> { if (swiping) sendAxes(0f, 0f); };

    public StickControlElement(InputControlsView parentView, ControlElementDescription elementDescription) {
        super(parentView, elementDescription);
        this.sensitivity = elementDescription.sensitivity > 0f ? elementDescription.sensitivity
                : ControlElementDescription.DEFAULT_SENSITIVITY;
        this.style = ControlElementDescription.stickStyle(elementDescription.style);
        this.swipeLook = elementDescription.swipeLook;
        this.drawable = new StickControlDrawable(parentView, elementDescription);
        this.bindings.clear();
        if (elementDescription.bindings != null) {
          this.bindings.addAll(Arrays.asList(elementDescription.bindings));
        }
    }

    @Override
    public void setInputType(InputType inputType) {
        ArrayList<GLFWBinding> oldBindings = new ArrayList<>(this.bindings);
        clearBindings();
        this.inputType = inputType;
        if (this.inputType == InputType.MNK) {
            this.bindings.add(GLFWBinding.KEY_A);
            this.bindings.add(GLFWBinding.KEY_W);
            this.bindings.add(GLFWBinding.KEY_D);
            this.bindings.add(GLFWBinding.KEY_S);
        } else if (this.inputType == InputType.GAMEPAD) {
          GLFWBinding stick = GLFWBinding.LEFT_JOYSTICK;
          if (!oldBindings.isEmpty()) {
            GLFWBinding b = oldBindings.get(0);
            if (b == GLFWBinding.LEFT_JOYSTICK || b == GLFWBinding.RIGHT_JOYSTICK) {
              stick = b;
            }
          }
          this.bindings.add(stick);
        }
    }

    private void dispatchEvent() {
        float dx = this.drawable.innerCenterX - this.drawable.outerCenterX;
        float dy = this.drawable.innerCenterY - this.drawable.outerCenterY;
        float r = this.drawable.outerRadius;
        float nx = clamp(dx * SQRT_2 / r, -1.f, 1.f);
        float ny = clamp(dy * SQRT_2 / r, -1.f, 1.f);

        switch (this.inputType) {
            case MNK:
                handleMNKBinding(getBindingUp(), ny < -STICK_DEAD_ZONE);
                handleMNKBinding(getBindingRight(), nx > STICK_DEAD_ZONE);
                handleMNKBinding(getBindingDown(), ny > STICK_DEAD_ZONE);
                handleMNKBinding(getBindingLeft(), nx < -STICK_DEAD_ZONE);
                break;
            case GAMEPAD:
                float gain = sensitivity / ControlElementDescription.DEFAULT_SENSITIVITY;
                nx = clamp(nx * gain, -1.f, 1.f);
                ny = clamp(ny * gain, -1.f, 1.f);
                switch (getBindingStick()) {
                    case LEFT_JOYSTICK: {
                        InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LX.code, nx);
                        InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LY.code, ny);
                        break;
                    }
                    case RIGHT_JOYSTICK: {
                        InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RX.code, nx);
                        InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RY.code, ny);
                        break;
                    }
                }
                break;
        }

    }

    @Override
    public boolean handleMotionEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int actionIndex = e.getActionIndex();
        int pointerId = e.getPointerId(actionIndex);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float x = e.getX(actionIndex);
                float y = e.getY(actionIndex);
                // A swipe-look stick is invisible in the game; a finger on its spot is a swipe.
                if (swipeActive()) {
                    if (this.pointerId != -1 || !this.drawable.isPointOver(x, y)) return false;
                    startSwipe(x, y, pointerId, e.getEventTime());
                    return true;
                }
                // A floating stick travels, and may sit on top of a button while a finger holds
                // it: a second finger there is meant for that button, not for the stick (a fixed
                // stick keeps Zomdroid's behaviour of following the newest finger).
                if (isFloating() && this.pointerId != -1) return false;
                if (!this.drawable.isPointOver(x, y)) return false;
                this.pointerId = pointerId;
                // A floating stick re-centres under the thumb even when the thumb lands on the
                // circle itself, so every touch starts neutral wherever it lands. In menus (zone
                // inactive) it is a plain fixed stick.
                if (isFloating() && this.parentView.isFloatZoneActive(this)) floatTo(x, y);
                else this.drawable.setInnerPosition(x, y);
                this.parentView.invalidate();
                this.dispatchEvent();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (this.pointerId < 0) return false;
                int pointerIndex = e.findPointerIndex(this.pointerId);
                if (pointerIndex < 0) {
                    // Our finger is gone without an UP. A floating stick must not stay parked
                    // where that finger left it.
                    if (displaced) releasePointer();
                    else this.pointerId = -1;
                    return false;
                }
                float x = e.getX(pointerIndex);
                float y = e.getY(pointerIndex);
                if (swiping) {
                    moveSwipe(x, y, e.getEventTime());
                    return false;
                }
                this.drawable.setInnerPosition(x, y);
                this.parentView.invalidate();
                this.dispatchEvent();
                return false;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if (pointerId != this.pointerId) return false;
                if (swiping) {
                    stopSwipe();
                    return true;
                }
                this.pointerId = -1;
                returnHome();
                drawable.resetInnerPosition();
                this.parentView.invalidate();
                this.dispatchEvent();
                return true;
            case MotionEvent.ACTION_CANCEL:
                // Zomdroid ignored CANCEL, so a system-cancelled touch (notification shade,
                // gesture nav) left the stick deflected and the character walking.
                if (this.pointerId == -1) return false;
                releasePointer();
                return true;
        }
        return false;
    }

    @Override
    public void releasePointer() {
        if (this.pointerId == -1) return;
        if (swiping) {
            stopSwipe();
            return;
        }
        this.pointerId = -1;
        returnHome();
        drawable.resetInnerPosition();
        this.parentView.invalidate();
        this.dispatchEvent();
    }

    /** Both gamepad sticks and the key-bound (MNK) stick: the right stick is allowed too, a
     *  floating camera stick is as usual in mobile games as a floating movement stick. */
    @Override
    public boolean supportsFloating() {
        return true;
    }

    @Override
    float getFloatZoneHalfSize() {
        return this.drawable.outerRadius * floatZone;
    }

    @Override
    boolean startFloating(float x, float y, int pointerId) {
        if (this.pointerId != -1) return false;
        if (isSwipeLook()) {
            startSwipe(x, y, pointerId, android.os.SystemClock.uptimeMillis());
            return true;
        }
        this.pointerId = pointerId;
        floatTo(x, y);
        this.parentView.invalidate();
        this.dispatchEvent();
        return true;
    }

    /** Gamepad sticks: a keyboard (MNK) stick has no axis to deflect. */
    @Override
    public boolean supportsSwipeLook() {
        return this.inputType == InputType.GAMEPAD;
    }

    @Override
    public boolean isSwipeLook() {
        return swipeLook && supportsSwipeLook();
    }

    @Override
    public void setSwipeLook(boolean on) {
        this.swipeLook = on;
        this.parentView.invalidate();   // the editor draws the zone
    }

    /** Swipe look applies now: in the game, outside menus (in menus it is a plain stick). */
    private boolean swipeActive() {
        return isSwipeLook() && this.parentView.isFloatZoneActive(this);
    }

    private void startSwipe(float x, float y, int pointerId, long time) {
        this.pointerId = pointerId;
        swiping = true;
        swipeLastX = x;
        swipeLastY = y;
        swipeLastTime = time;
        sendAxes(0f, 0f);
    }

    /** Finger speed to stick deflection (XDroid360's mapping), times the element's sensitivity. */
    private void moveSwipe(float x, float y, long time) {
        float dx = x - swipeLastX, dy = y - swipeLastY;
        long dt = Math.max(1, time - swipeLastTime);
        swipeLastX = x;
        swipeLastY = y;
        swipeLastTime = time;
        if (dx == 0f && dy == 0f) return;
        float fullSpeed = Math.max(240f, this.parentView.getWidth() * 0.32f);   // px per second
        float gain = SWIPE_BOOST * 1000f / (dt * fullSpeed)
                * sensitivity / ControlElementDescription.DEFAULT_SENSITIVITY;
        sendAxes(clamp(dx * gain, -1.f, 1.f), clamp(dy * gain, -1.f, 1.f));
        this.parentView.removeCallbacks(swipeIdle);
        this.parentView.postDelayed(swipeIdle, SWIPE_IDLE_MS);
    }

    private void stopSwipe() {
        this.parentView.removeCallbacks(swipeIdle);
        sendAxes(0f, 0f);
        swiping = false;
        this.pointerId = -1;
    }

    private void sendAxes(float nx, float ny) {
        if (this.inputType != InputType.GAMEPAD) return;
        if (getBindingStick() == GLFWBinding.RIGHT_JOYSTICK) {
            InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RX.code, nx);
            InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_RY.code, ny);
        } else {
            InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LX.code, nx);
            InputSink.sendJoystickAxis(GLFWBinding.GAMEPAD_AXIS_LY.code, ny);
        }
    }

    /** Put the stick's centre under the finger: the touch starts with no deflection. */
    private void floatTo(float x, float y) {
        if (!displaced) {
            homeX = this.drawable.outerCenterX;
            homeY = this.drawable.outerCenterY;
            displaced = true;
        }
        this.drawable.setCenterPosition(x, y);
    }

    private void returnHome() {
        if (!displaced) return;
        displaced = false;
        this.drawable.setCenterPosition(homeX, homeY);
    }

    @Override
    public float getCenterY() {
        return displaced ? homeY : this.drawable.outerCenterY;
    }

    @Override
    public float getCenterX() {
        return displaced ? homeX : this.drawable.outerCenterX;
    }

    @Override
    public void draw(Canvas canvas) {
        // Swipe look: nothing to show in the game; the editor and menus draw the stick.
        if (!this.parentView.isEditMode() && swipeActive()) return;
        drawable.draw(canvas);
    }

    @Override
    public boolean isPointOver(float x, float y) {
        return this.drawable.isPointOver(x, y);
    }

    @Override
    public void setAlpha(int alpha) {
        this.drawable.setAlpha(alpha);
        this.parentView.invalidate();
    }

    @Override
    public int getAlpha() {
        return this.drawable.alpha;
    }

    @Override
    public void setScale(float scale) {
        scale = clamp(scale, MIN_SCALE, MAX_SCALE);
        this.drawable.setScale(scale);
        this.parentView.invalidate();
    }

    @Override
    public float getScale() {
        return this.drawable.scale;
    }

    @Override
    public void setCenterPosition(float x, float y) {
        this.drawable.setCenterPosition(x, y);
        this.parentView.invalidate();
    }

    @Override
    public void moveCenterPosition(float dx, float dy) {
        this.drawable.moveCenterPosition(dx, dy);
        this.parentView.invalidate();
    }

    @Override
    public void setBindingLeft(GLFWBinding binding) {
        this.bindings.set(0, binding);
    }

    @Override
    public GLFWBinding getBindingLeft() {
        return this.bindings.get(0);
    }

    @Override
    public void setBindingUp(GLFWBinding binding) {
        this.bindings.set(1, binding);
    }

    @Override
    public GLFWBinding getBindingUp() {
        return this.bindings.get(1);
    }

    @Override
    public void setBindingRight(GLFWBinding binding) {
        this.bindings.set(2, binding);
    }

    @Override
    public GLFWBinding getBindingRight() {
        return this.bindings.get(2);
    }

    @Override
    public void setBindingDown(GLFWBinding binding) {
        this.bindings.set(3, binding);
    }

    @Override
    public GLFWBinding getBindingDown() {
        return this.bindings.get(3);
    }

    @Override
    public void setBindingStick(GLFWBinding binding) {
        this.bindings.set(0, binding);
    }

    @Override
    public GLFWBinding getBindingStick() {
        return this.bindings.get(0);
    }

    @Override
    public void setHighlighted(boolean highlighted) {
        if (highlighted) {
            this.drawable.setColorFilter(HIGHLIGHT_COLOR_FILTER);
        } else {
            this.drawable.setColorFilter(null);
        }
        this.parentView.invalidate();
    }

    public ControlElementDescription describe() {
        // getCenterX/Y, not the drawable: a floating stick may be away from home right now.
        return new ControlElementDescription(
                getCenterX() / this.parentView.layoutWidth(),
                getCenterY() / this.parentView.layoutHeight(),
                this.drawable.scale, Type.STICK,
                this.bindings.toArray(new GLFWBinding[0]), null, this.drawable.color,
                this.drawable.alpha,
                this.inputType, ControlElementDescription.Icon.NO_ICON,
                false, sensitivity,
                style,
                null, false, false, false,
                floating, floatZone, false, swipeLook);
    }

    public void setSensitivity(float s) {
        this.sensitivity = clamp(s, ControlElementDescription.MIN_SENSITIVITY, ControlElementDescription.MAX_SENSITIVITY);
    }

    public float getSensitivity() {
        return sensitivity;
    }

    @Override
    public ControlElementDescription.Style[] getStyleChoices() {
        return ControlElementDescription.STICK_STYLES;
    }

    @Override
    public ControlElementDescription.Style getStyle() {
        return style;
    }

    @Override
    public void setStyle(ControlElementDescription.Style style) {
        this.style = ControlElementDescription.stickStyle(style);
        this.parentView.invalidate();
    }

    public class StickControlDrawable {
        private static final int PAINT_STROKE_WIDTH = 3;
        private static final float OUTER_CIRCLE_RADIUS = 160.f;
        private static final float INNER_CIRCLE_RADIUS = 90.f;

        int color;
        int alpha;
        private float scale;
        private float outerRadius;
        private float outerCenterX;
        private float outerCenterY;
        private final ShapeDrawable outerShapeDrawable = new ShapeDrawable(new OvalShape());
        private float innerRadius;
        private float innerCenterX;
        private float innerCenterY;
        private final ShapeDrawable innerShapeDrawable = new ShapeDrawable(new OvalShape());
        private final ConsolePainter console = new ConsolePainter();
        private float consoleRingWidth;

        public StickControlDrawable(InputControlsView parentView, ControlElementDescription description) {
            setColor(description.color);
            setAlpha(description.alpha);

            setScale(description.scale);
            setCenterPosition(description.centerXRelative * parentView.getWidth(), description.centerYRelative * parentView.getHeight());

            this.outerShapeDrawable.getPaint().setStyle(Paint.Style.STROKE);

            this.innerShapeDrawable.getPaint().setStyle(Paint.Style.FILL);
        }

        public void draw(@NonNull Canvas canvas) {
            if (style == ControlElementDescription.Style.CONSOLE) {
                drawConsole(canvas);
                return;
            }
            // --- Outer outline ---
            Paint op = outerShapeDrawable.getPaint();
            int oc = op.getColor();
            int oa = op.getAlpha();
            float os = op.getStrokeWidth();
        
            //op.setColor(android.graphics.Color.BLACK);
            op.setColor(android.graphics.Color.rgb(40, 40, 40));
            op.setAlpha(70);
            op.setStrokeWidth(os + 5f * parentView.pixelScale);
            outerShapeDrawable.draw(canvas);
        
            op.setColor(oc);
            op.setAlpha(oa);
            op.setStrokeWidth(os);
            outerShapeDrawable.draw(canvas);
        
            // --- Inner: outline + fill ---
            // 1) inner outline (stroke around fill)
            Paint ip = innerShapeDrawable.getPaint();
            int ic = ip.getColor();
            int ia = ip.getAlpha();
            Paint.Style istyle = ip.getStyle();
            float iStroke = ip.getStrokeWidth();
        
            ip.setStyle(Paint.Style.STROKE);
            //ip.setColor(android.graphics.Color.BLACK);
            ip.setColor(android.graphics.Color.rgb(40, 40, 40));
            ip.setAlpha(70);
            ip.setStrokeWidth(2f * parentView.pixelScale);
            innerShapeDrawable.draw(canvas);
        
            // 2) inner fill (restore)
            ip.setStyle(istyle); // should be FILL in your ctor
            ip.setColor(ic);
            ip.setAlpha(ia);
            ip.setStrokeWidth(iStroke);
            innerShapeDrawable.draw(canvas);
        }

        /**
         * CONSOLE style: the base is a disc of the stick colour with a light rim, the knob a solid
         * disc with a white rim and the stick's letter (L / R for gamepad sticks) on it.
         */
        private void drawConsole(@NonNull Canvas canvas) {
            boolean pressed = pointerId != -1 && !parentView.isEditMode();
            console.circle(outerCenterX, outerCenterY, outerRadius);
            console.drawStickBase(canvas, color, alpha, pressed, consoleRingWidth);
            console.circle(innerCenterX, innerCenterY, innerRadius);
            console.drawStickKnob(canvas, color, alpha, consoleRingWidth);
            console.drawLabel(canvas, consoleLabel(), innerCenterX, innerCenterY,
                    ConsolePainter.labelColorOn(color),
                    ConsolePainter.scaleAlpha(alpha, ConsolePainter.LABEL_K));
        }

        private String consoleLabel() {
            if (inputType != InputType.GAMEPAD || bindings.isEmpty()) return null;
            GLFWBinding b = bindings.get(0);
            if (b == GLFWBinding.LEFT_JOYSTICK) return "L";
            if (b == GLFWBinding.RIGHT_JOYSTICK) return "R";
            return null;
        }

        public void setColor(int color) {
            this.color = color;
            this.outerShapeDrawable.getPaint().setColor(this.color);
            this.innerShapeDrawable.getPaint().setColor(this.color);
        }

        public void setAlpha(int alpha) {
            this.alpha = alpha;
            this.outerShapeDrawable.getPaint().setAlpha(this.alpha);
            this.innerShapeDrawable.getPaint().setAlpha(this.alpha);
        }

        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            this.outerShapeDrawable.getPaint().setColorFilter(colorFilter);
            this.innerShapeDrawable.getPaint().setColorFilter(colorFilter);
            this.console.setColorFilter(colorFilter);
        }

        public boolean isPointOver(float x, float y) {
            return Math.pow(x - this.outerCenterX, 2) + Math.pow(y - this.outerCenterY, 2) <= Math.pow(this.outerRadius, 2);
        }

        public void setScale(float scale) {
            this.scale = scale;
            this.outerShapeDrawable.getPaint().setStrokeWidth(PAINT_STROKE_WIDTH * (float) Math.sqrt(this.scale));
            this.innerShapeDrawable.getPaint().setStrokeWidth(PAINT_STROKE_WIDTH * (float) Math.sqrt(this.scale));
            updateDimensions();
        }

        public void setCenterPosition(float x, float y) {
            this.outerCenterX = x;
            this.outerCenterY = y;
            this.innerCenterX = this.outerCenterX;
            this.innerCenterY = this.outerCenterY;
            updateBounds();
        }

        public void moveCenterPosition(float dx, float dy) {
            setCenterPosition(this.outerCenterX + dx, this.outerCenterY + dy);
        }

        private void updateDimensions() {
            this.outerRadius = OUTER_CIRCLE_RADIUS * parentView.pixelScale * this.scale;
            this.innerRadius = INNER_CIRCLE_RADIUS * parentView.pixelScale * this.scale;
            this.consoleRingWidth = ConsolePainter.ringWidth(parentView.pixelScale, this.scale);
            this.console.setLabelSize(this.innerRadius * 0.8f);
            updateBounds();
        }

        private void updateBounds() {
            this.outerShapeDrawable.setBounds(Math.round(this.outerCenterX - this.outerRadius),
                    Math.round(this.outerCenterY - this.outerRadius),
                    Math.round(this.outerCenterX + this.outerRadius),
                    Math.round(this.outerCenterY + this.outerRadius));

            this.innerShapeDrawable.setBounds(Math.round(this.innerCenterX - this.innerRadius),
                    Math.round(this.innerCenterY - this.innerRadius),
                    Math.round(this.innerCenterX + this.innerRadius),
                    Math.round(this.innerCenterY + this.innerRadius));
        }

        public void setInnerPosition(float x, float y) {
            float dx = x - this.outerCenterX;
            float dy = y - this.outerCenterY;
            float distance = (float) Math.sqrt(Math.pow(dx, 2) + Math.pow(dy, 2));
            if (distance <= this.outerRadius) {
                this.innerCenterX = x;
                this.innerCenterY = y;
            } else {
                float scale = this.outerRadius / distance;
                this.innerCenterX = this.outerCenterX + dx * scale;
                this.innerCenterY = this.outerCenterY + dy * scale;
            }

            updateBounds();
        }

        public void resetInnerPosition() {
            this.innerCenterX = this.outerCenterX;
            this.innerCenterY = this.outerCenterY;

            updateBounds();
        }
    }
}
