package com.oneuibook.prism;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderNode;

/**
 * B1F5: a large soft picture (the player's drifting light) drawn small by the GPU and stretched over its place. Nothing in
 * such a picture is finer than a few dozen pixels, so it looks the same with a ninth of the pixels to colour - and
 * whatever reads the background again, such as the glass pills on it, reads the finished picture instead of repeating it.
 */
final class SoftLayer {
    interface Painter { void paint(Canvas c); }

    /** One drawn pixel stands for this many on the screen, each way. */
    private static final float SHRINK = 3f;

    private final RenderNode node;
    private Object shownFor;

    SoftLayer(String name) { node = new RenderNode(name); }

    /**
     * Draws {@code what} (in the canvas's own coordinates) inside {@code area}. With a {@code key} the picture is kept as
     * long as the key and the size stay the same; without one it is drawn again each time.
     */
    void draw(Canvas c, RectF area, float alpha, Object key, Painter what) {
        float w = area.width(), h = area.height();
        if (w < 1f || h < 1f || alpha <= 0f) return;
        int nw = Math.max(1, (int) Math.ceil(w / SHRINK)), nh = Math.max(1, (int) Math.ceil(h / SHRINK));
        boolean sized = node.setPosition(0, 0, nw, nh);
        if (sized || key == null || !key.equals(shownFor) || !node.hasDisplayList()) {
            shownFor = key;
            node.setUseCompositingLayer(true, null);
            RecordingCanvas rc = node.beginRecording(nw, nh);
            try {
                rc.scale(nw / w, nh / h);
                rc.translate(-area.left, -area.top);
                what.paint(rc);
            } finally {
                node.endRecording();
            }
        }
        node.setAlpha(Math.min(1f, alpha));
        int save = c.save();
        c.translate(area.left, area.top);
        c.scale(w / nw, h / nh);
        c.drawRenderNode(node);
        c.restoreToCount(save);
    }
}
