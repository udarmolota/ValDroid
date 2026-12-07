package com.valdroid.controls;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathEffect;
import android.graphics.RectF;
import android.graphics.Typeface;

import androidx.annotation.Nullable;

/**
 * Drawing for {@link ControlElementDescription.Style#CONSOLE}, shared by the buttons, the sticks
 * and the d-pad so they read as one set. The look is Zomdroid's Console style (2026-12): a pale
 * see-through fill whatever the element's colour, a thin contour in that colour over a faint dark
 * edge (so it stays visible on a bright picture), and a white label.
 *
 * Every alpha below is a fraction of the element's own alpha, so the opacity slider keeps working
 * and 0 still draws nothing (the editor then shows its dashed marker as for any style).
 *
 * One painter per element; paints are allocated once, so nothing is created while drawing.
 */
final class ConsolePainter {
    /** The pale fill of every Console element. */
    static final int FILL_COLOR = 0xFFCCCCCC;
    // Body: the pale fill at this share of the element alpha (more while pressed).
    private static final float FILL_K = 1f / 3f;
    private static final float FILL_PRESSED_K = 0.6f;
    // Pressed: a wash of the element colour over the body, so a tap is visible under the thumb.
    private static final float PRESS_TINT_K = 0.35f;
    // Contour: the element colour at its own alpha, over a faint dark edge a little wider.
    private static final float RING_K = 1f;
    private static final float RING_PRESSED_K = 1.6f;
    private static final int EDGE_COLOR = 0xFF282828;
    private static final int EDGE_MAX_ALPHA = 70;
    private static final float EDGE_EXTRA = 1.25f;   // extra width, at pixelScale 1
    // Labels and arrows: white, a little see-through (as Zomdroid's 0.66 of the element alpha,
    // brightened so the default 50% opacity still reads).
    static final float LABEL_K = 1.3f;
    // Contour width at pixelScale 1 and element scale 1 (the view is laid out for 2560 px wide).
    private static final float RING_WIDTH = 3f;

    private static final int SHAPE_CIRCLE = 0;
    private static final int SHAPE_ROUND_RECT = 1;
    private static final int SHAPE_PATH = 2;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float labelCenterOffset;   // baseline shift that centres the label vertically
    private PathEffect pathEffect;

    private int shape = SHAPE_CIRCLE;
    private float cx, cy, radius;
    private RectF rect;
    private float corner;
    private Path path;

    ConsolePainter() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        label.setStyle(Paint.Style.FILL);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.DEFAULT_BOLD);
    }

    /** Element alpha times a factor, kept in 0..255. */
    static int scaleAlpha(int alpha, float k) {
        int a = Math.round(alpha * k);
        return a < 0 ? 0 : (a > 255 ? 255 : a);
    }

    /** Thin ring width in px; follows the element's size the same way the other styles do. */
    static float ringWidth(float pixelScale, float scale) {
        return Math.max(1f, RING_WIDTH * pixelScale * (float) Math.sqrt(scale));
    }

    /** Dark text on a light fill, white otherwise, so a white stick knob keeps a readable label. */
    static int labelColorOn(int color) {
        float lum = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color);
        return lum > 160f ? Color.rgb(30, 30, 30) : Color.WHITE;
    }

    /** The editor's selection highlight: tints everything this painter draws. */
    void setColorFilter(@Nullable ColorFilter cf) {
        fill.setColorFilter(cf);
        stroke.setColorFilter(cf);
        label.setColorFilter(cf);
    }

    /** Rounded corners for path shapes (the composite d-pad), to match its stroked look. */
    void setPathEffect(@Nullable PathEffect effect) {
        pathEffect = effect;
        fill.setPathEffect(effect);
        stroke.setPathEffect(effect);
    }

    void setLabelSize(float px) {
        label.setTextSize(px);
        // ascent is negative: half of (ascent + descent) above the centre puts the glyphs in the middle.
        labelCenterOffset = -(label.ascent() + label.descent()) / 2f;
    }

    // ---- Shape of the next draw call ----

    void circle(float cx, float cy, float radius) {
        this.shape = SHAPE_CIRCLE;
        this.cx = cx;
        this.cy = cy;
        this.radius = radius;
    }

    void roundRect(RectF rect, float corner) {
        this.shape = SHAPE_ROUND_RECT;
        this.rect = rect;
        this.corner = corner;
    }

    void path(Path path) {
        this.shape = SHAPE_PATH;
        this.path = path;
    }

    private void drawShape(Canvas c, Paint p) {
        switch (shape) {
            case SHAPE_ROUND_RECT: c.drawRoundRect(rect, corner, corner, p); break;
            case SHAPE_PATH: c.drawPath(path, p); break;
            default: c.drawCircle(cx, cy, radius, p); break;
        }
    }

    private void strokeShape(Canvas c, int color, int alpha, float width) {
        if (alpha <= 0) return;
        stroke.setColor(color);
        stroke.setAlpha(alpha);
        stroke.setStrokeWidth(width);
        drawShape(c, stroke);
    }

    private void fillShape(Canvas c, int color, int alpha) {
        if (alpha <= 0) return;
        fill.setColor(color);
        fill.setAlpha(alpha);
        drawShape(c, fill);
    }

    /** Button / d-pad body: the pale see-through fill, a wash of the element colour while pressed. */
    void drawBody(Canvas c, int color, int alpha, boolean pressed) {
        fillShape(c, FILL_COLOR, scaleAlpha(alpha, pressed ? FILL_PRESSED_K : FILL_K));
        if (pressed) fillShape(c, color, scaleAlpha(alpha, PRESS_TINT_K));
    }

    /** Thin contour in the given colour over a faint dark edge (readable on a bright picture). */
    void drawRing(Canvas c, int color, int alpha, boolean pressed, float ringWidth) {
        strokeShape(c, EDGE_COLOR, Math.min(alpha, EDGE_MAX_ALPHA), ringWidth + EDGE_EXTRA * ringWidth / RING_WIDTH);
        strokeShape(c, color, scaleAlpha(alpha, pressed ? RING_PRESSED_K : RING_K), ringWidth);
    }

    /** Stick base: the pale fill and the contour, as a large round button. */
    void drawStickBase(Canvas c, int color, int alpha, boolean pressed, float ringWidth) {
        drawBody(c, color, alpha, pressed);
        drawRing(c, color, alpha, pressed, ringWidth);
    }

    /** Stick knob: the pale fill a little denser, the contour in the element colour. */
    void drawStickKnob(Canvas c, int color, int alpha, float ringWidth) {
        fillShape(c, FILL_COLOR, scaleAlpha(alpha, FILL_PRESSED_K));
        drawRing(c, color, alpha, true, ringWidth);
    }

    /**
     * Solid fill of an arbitrary path in one colour (the d-pad arrows). Drawn without the corner
     * effect: the d-pad's corner radius would round a small arrow into a blob.
     */
    void fillPath(Canvas c, Path p, int color, int alpha) {
        if (alpha <= 0) return;
        fill.setColor(color);
        fill.setAlpha(alpha);
        fill.setPathEffect(null);
        c.drawPath(p, fill);
        fill.setPathEffect(pathEffect);
    }

    /** Label centred on (x, y), in the size given to {@link #setLabelSize}. */
    void drawLabel(Canvas c, String text, float x, float y, int color, int alpha) {
        if (text == null || alpha <= 0) return;
        label.setColor(color);
        label.setAlpha(alpha);
        c.drawText(text, x, y + labelCenterOffset, label);
    }

    /**
     * A filled triangle pointing along (dirX, dirY) from the centre, added to {@code out}. Used for
     * the d-pad arrows; built when the element moves or resizes, never while drawing.
     */
    static void addArrow(Path out, float cx, float cy, float dirX, float dirY, float length, float width) {
        // Apex a bit past the centre, base a bit behind it, so the triangle looks centred by area.
        float ax = cx + dirX * length * 0.55f, ay = cy + dirY * length * 0.55f;
        float bx = cx - dirX * length * 0.45f, by = cy - dirY * length * 0.45f;
        float px = -dirY * width / 2f, py = dirX * width / 2f;
        out.moveTo(ax, ay);
        out.lineTo(bx + px, by + py);
        out.lineTo(bx - px, by - py);
        out.close();
    }
}
