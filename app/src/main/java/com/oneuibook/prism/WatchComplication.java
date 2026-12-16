package com.oneuibook.prism;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Icon;

import androidx.wear.watchface.complications.data.ComplicationData;
import androidx.wear.watchface.complications.data.ComplicationText;
import androidx.wear.watchface.complications.data.ComplicationType;
import androidx.wear.watchface.complications.data.LongTextComplicationData;
import androidx.wear.watchface.complications.data.MonochromaticImage;
import androidx.wear.watchface.complications.data.PlainComplicationText;
import androidx.wear.watchface.complications.data.ShortTextComplicationData;
import androidx.wear.watchface.complications.data.SmallImage;
import androidx.wear.watchface.complications.data.SmallImageComplicationData;
import androidx.wear.watchface.complications.data.SmallImageType;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;
import androidx.wear.watchface.complications.datasource.ComplicationRequest;

/**
 * B1B4: a watch-face complication — the song playing with a play / pause mark (short and long text), or its cover
 * (small image). A tap opens Prism. {@link WatchTile} asks for new data when the song or play state changes.
 */
public final class WatchComplication extends ComplicationDataSourceService {

    static void refresh(Context c) {
        try {
            ComplicationDataSourceUpdateRequester.create(c, new ComponentName(c, WatchComplication.class)).requestUpdateAll();
        } catch (Throwable ignored) {}
    }

    @Override public void onComplicationRequest(ComplicationRequest request, ComplicationRequestListener listener) {
        Context app = getApplicationContext();
        WatchTile.Shown s = WatchTile.onMain(() -> WatchTile.read(app));
        try { listener.onComplicationData(data(app, request.getComplicationType(), s)); }
        catch (android.os.RemoteException ignored) {}
    }

    @Override public ComplicationData getPreviewData(ComplicationType type) {
        WatchTile.Shown s = new WatchTile.Shown();
        s.any = true;
        s.playing = true;
        s.title = getString(R.string.app_name);
        s.artist = getString(R.string.nothing_playing);
        return data(this, type, s);
    }

    static ComplicationData data(Context c, ComplicationType type, WatchTile.Shown s) {
        String title = s.title == null ? "" : s.title;
        ComplicationText text = new PlainComplicationText.Builder(title).build();
        ComplicationText desc = new PlainComplicationText.Builder(title + (s.artist == null || s.artist.isEmpty() ? "" : " · " + s.artist)).build();
        MonochromaticImage mark = new MonochromaticImage.Builder(glyph(c, !s.any ? Icons.NOTE : s.playing ? Icons.PAUSE : Icons.PLAY)).build();
        PendingIntent tap = PendingIntent.getActivity(c, 71, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (type == ComplicationType.LONG_TEXT) {
            LongTextComplicationData.Builder b = new LongTextComplicationData.Builder(text, desc).setMonochromaticImage(mark).setTapAction(tap);
            if (s.artist != null && !s.artist.isEmpty()) b.setTitle(new PlainComplicationText.Builder(s.artist).build());
            return b.build();
        }
        if (type == ComplicationType.SMALL_IMAGE) {
            Icon art = s.art != null ? Icon.createWithBitmap(Bitmap.createScaledBitmap(s.art, 96, 96, true)) : glyph(c, Icons.PRISM);
            return new SmallImageComplicationData.Builder(new SmallImage.Builder(art, s.art != null ? SmallImageType.PHOTO : SmallImageType.ICON).build(), desc)
                    .setTapAction(tap).build();
        }
        return new ShortTextComplicationData.Builder(text, desc).setMonochromaticImage(mark).setTapAction(tap).build();
    }

    private static Icon glyph(Context c, int icon) {
        Bitmap b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Icons.draw(new Canvas(b), icon, 32f, 32f, 52f, 0xFFFFFFFF);
        return Icon.createWithBitmap(b);
    }
}
