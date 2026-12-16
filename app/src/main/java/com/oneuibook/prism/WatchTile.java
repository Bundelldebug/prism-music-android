package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import androidx.wear.tiles.ActionBuilders;
import androidx.wear.tiles.ColorBuilders;
import androidx.wear.tiles.DimensionBuilders;
import androidx.wear.tiles.LayoutElementBuilders;
import androidx.wear.tiles.ModifiersBuilders;
import androidx.wear.tiles.RequestBuilders;
import androidx.wear.tiles.ResourceBuilders;
import androidx.wear.tiles.TileBuilders;
import androidx.wear.tiles.TileService;
import androidx.wear.tiles.TimelineBuilders;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * B1B4: Wear OS tile — the song playing (on the watch or on the phone), its cover, and previous / play / next.
 * The buttons come back here as a new tile request carrying the button's id ({@link #onTileRequest}); tapping the
 * song opens the app. State is {@link WatchRemote}'s, read on the main thread.
 */
public final class WatchTile extends TileService {
    static final String ID_TOGGLE = "toggle", ID_NEXT = "next", ID_PREV = "prev";
    private static final String IMG_PLAY = "play", IMG_PAUSE = "pause", IMG_NEXT = "next", IMG_PREV = "prev", IMG_ART = "art";
    private static final int BG = 0xFF1C1B1F, FG = 0xFFFFFFFF, FG2 = 0xB3FFFFFF, ACCENT = 0xFF7C5CFF;
    private static boolean watching;

    /** Asks the system for a new tile (after the song or play state changed). Any thread. */
    static void refresh(Context c) {
        try { getUpdater(c).requestUpdate(WatchTile.class); } catch (Throwable ignored) {}
    }

    /** What the tile shows, read once on the main thread. */
    static final class Shown {
        String title, artist;
        boolean playing, any;
        Bitmap art;
        String artKey = "";
    }

    @Override protected ListenableFuture<TileBuilders.Tile> onTileRequest(RequestBuilders.TileRequest request) {
        String clicked = request.getState() == null ? "" : request.getState().getLastClickableId();
        Context app = getApplicationContext();
        Shown s = onMain(() -> {
            watchState(app);
            if (ID_TOGGLE.equals(clicked)) WatchRemote.toggle();
            else if (ID_NEXT.equals(clicked)) WatchRemote.next();
            else if (ID_PREV.equals(clicked)) WatchRemote.prev();
            if (!WatchRemote.here() && !WatchRemote.connected()) WatchRemote.refresh(app);
            return read(app);
        });
        return Done.of(tile(this, s));
    }

    @Override protected ListenableFuture<ResourceBuilders.Resources> onResourcesRequest(RequestBuilders.ResourcesRequest request) {
        Context app = getApplicationContext();
        Shown s = onMain(() -> read(app));
        ResourceBuilders.Resources.Builder r = new ResourceBuilders.Resources.Builder().setVersion(version(s));
        r.addIdToImageMapping(IMG_PLAY, glyph(Icons.PLAY, 0xFF000000));
        r.addIdToImageMapping(IMG_PAUSE, glyph(Icons.PAUSE, 0xFF000000));
        r.addIdToImageMapping(IMG_NEXT, glyph(Icons.NEXT, FG));
        r.addIdToImageMapping(IMG_PREV, glyph(Icons.PREV, FG));
        if (s.art != null) r.addIdToImageMapping(IMG_ART, png(Bitmap.createScaledBitmap(s.art, 120, 120, true)));
        return Done.of(r.build());
    }

    /** Once per process (tile request, watch app, phone link): a changed song or play state asks for a new tile. Main thread. */
    static void watchState(Context app) {
        if (watching) return;
        watching = true;
        WatchRemote.listeners.add(new Runnable() {
            String last = "";
            @Override public void run() {
                Shown s = read(app);
                String now = version(s) + s.playing;
                if (now.equals(last)) return;
                last = now;
                refresh(app);
                WatchComplication.refresh(app);
            }
        });
    }

    static Shown read(Context c) {
        Shown s = new Shown();
        Player.Track t = WatchRemote.track();
        s.any = t != null;
        s.title = t == null ? c.getString(R.string.nothing_playing) : t.name;
        s.artist = t == null ? (WatchRemote.connected() || WatchRemote.here() ? "" : c.getString(R.string.watch_no_phone)) : t.artist;
        s.playing = WatchRemote.playing();
        s.art = WatchRemote.here() ? Img.cached(t == null ? null : t.artSmall) : WatchRemote.art;
        s.artKey = t == null ? "" : String.valueOf((t.id + t.uri).hashCode()) + (s.art == null ? "" : "a");
        return s;
    }

    private static String version(Shown s) { return "v1-" + s.artKey; }

    // ------------------------------------------------------------------ layout
    static TileBuilders.Tile tile(Context c, Shown s) {
        LayoutElementBuilders.Column.Builder col = new LayoutElementBuilders.Column.Builder()
                .setWidth(DimensionBuilders.expand())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER);
        LayoutElementBuilders.Column.Builder song = new LayoutElementBuilders.Column.Builder()
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .setModifiers(new ModifiersBuilders.Modifiers.Builder().setClickable(open(c)).build());
        if (s.art != null) {
            song.addContent(new LayoutElementBuilders.Image.Builder().setResourceId(IMG_ART)
                    .setWidth(DimensionBuilders.dp(52)).setHeight(DimensionBuilders.dp(52))
                    .setModifiers(new ModifiersBuilders.Modifiers.Builder().setBackground(new ModifiersBuilders.Background.Builder()
                            .setCorner(new ModifiersBuilders.Corner.Builder().setRadius(DimensionBuilders.dp(14)).build()).build()).build())
                    .build());
            song.addContent(gap(6));
        }
        song.addContent(text(s.title, 15, FG, true));
        if (s.artist != null && !s.artist.isEmpty()) song.addContent(text(s.artist, 12, FG2, false));
        col.addContent(song.build());
        if (s.any) {
            col.addContent(gap(10));
            col.addContent(new LayoutElementBuilders.Row.Builder()
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .addContent(button(ID_PREV, IMG_PREV, 40, 0x33FFFFFF, 20))
                    .addContent(new LayoutElementBuilders.Spacer.Builder().setWidth(DimensionBuilders.dp(8)).build())
                    .addContent(button(ID_TOGGLE, s.playing ? IMG_PAUSE : IMG_PLAY, 52, FG, 26))
                    .addContent(new LayoutElementBuilders.Spacer.Builder().setWidth(DimensionBuilders.dp(8)).build())
                    .addContent(button(ID_NEXT, IMG_NEXT, 40, 0x33FFFFFF, 20))
                    .build());
        }
        LayoutElementBuilders.Box root = new LayoutElementBuilders.Box.Builder()
                .setWidth(DimensionBuilders.expand()).setHeight(DimensionBuilders.expand())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .setModifiers(new ModifiersBuilders.Modifiers.Builder()
                        .setBackground(new ModifiersBuilders.Background.Builder().setColor(ColorBuilders.argb(BG)).build()).build())
                .addContent(col.build())
                .build();
        return new TileBuilders.Tile.Builder()
                .setResourcesVersion(version(s))
                // the watch asks again when the state changes (watchState); this only catches a missed change
                .setFreshnessIntervalMillis(s.playing ? 60_000 : 15 * 60_000)
                .setTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build();
    }

    private static LayoutElementBuilders.LayoutElement text(String t, float sp, int color, boolean bold) {
        return new LayoutElementBuilders.Text.Builder().setText(t == null ? "" : t).setMaxLines(1)
                .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
                .setFontStyle(new LayoutElementBuilders.FontStyle.Builder().setSize(DimensionBuilders.sp(sp))
                        .setColor(ColorBuilders.argb(color))
                        .setWeight(bold ? LayoutElementBuilders.FONT_WEIGHT_BOLD : LayoutElementBuilders.FONT_WEIGHT_NORMAL).build())
                .build();
    }

    private static LayoutElementBuilders.LayoutElement gap(float dp) {
        return new LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(dp)).build();
    }

    private static LayoutElementBuilders.LayoutElement button(String id, String img, float size, int bg, float icon) {
        return new LayoutElementBuilders.Box.Builder()
                .setWidth(DimensionBuilders.dp(size)).setHeight(DimensionBuilders.dp(size))
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .setModifiers(new ModifiersBuilders.Modifiers.Builder()
                        .setBackground(new ModifiersBuilders.Background.Builder().setColor(ColorBuilders.argb(bg))
                                .setCorner(new ModifiersBuilders.Corner.Builder().setRadius(DimensionBuilders.dp(size / 2f)).build()).build())
                        .setClickable(new ModifiersBuilders.Clickable.Builder().setId(id)
                                .setOnClick(new ActionBuilders.LoadAction.Builder().build()).build())
                        .build())
                .addContent(new LayoutElementBuilders.Image.Builder().setResourceId(img)
                        .setWidth(DimensionBuilders.dp(icon)).setHeight(DimensionBuilders.dp(icon)).build())
                .build();
    }

    private static ModifiersBuilders.Clickable open(Context c) {
        return new ModifiersBuilders.Clickable.Builder().setId("open")
                .setOnClick(new ActionBuilders.LaunchAction.Builder().setAndroidActivity(new ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(c.getPackageName()).setClassName(MainActivity.class.getName()).build()).build())
                .build();
    }

    // ------------------------------------------------------------------ pictures
    private static ResourceBuilders.ImageResource glyph(int icon, int color) {
        Bitmap b = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888);
        Icons.draw(new Canvas(b), icon, 36f, 36f, 60f, color);
        return png(b);
    }

    private static ResourceBuilders.ImageResource png(Bitmap b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return new ResourceBuilders.ImageResource.Builder().setInlineResource(new ResourceBuilders.InlineImageResource.Builder()
                .setData(o.toByteArray()).setWidthPx(b.getWidth()).setHeightPx(b.getHeight())
                .setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED).build()).build();
    }

    // ------------------------------------------------------------------ threads
    interface Work<T> { T run(); }

    /** Runs on the main thread and waits (tile requests arrive on a binder thread). */
    static <T> T onMain(Work<T> w) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return w.run();
        final Object[] out = new Object[1];
        CountDownLatch done = new CountDownLatch(1);
        Spotify.MAIN.post(() -> { try { out[0] = w.run(); } finally { done.countDown(); } });
        try { done.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        @SuppressWarnings("unchecked") T t = (T) out[0];
        return t;
    }

    /** A result that is already there. */
    static final class Done<T> implements ListenableFuture<T> {
        private final T value;
        private Done(T v) { value = v; }
        static <T> Done<T> of(T v) { return new Done<>(v); }
        @Override public void addListener(Runnable r, Executor e) { e.execute(r); }
        @Override public boolean cancel(boolean b) { return false; }
        @Override public boolean isCancelled() { return false; }
        @Override public boolean isDone() { return true; }
        @Override public T get() { return value; }
        @Override public T get(long t, TimeUnit u) { return value; }
    }
}
