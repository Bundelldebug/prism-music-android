package com.oneuibook.prism;

import android.content.Context;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The watch's lists: each is pushed over the now-playing page. */
final class WatchPages {
    private WatchPages() {}

    /** Redrawn when the song or its state changes. */
    interface Live { void sync(); }

    abstract static class Page extends FrameLayout implements WatchUi.Turns {
        final WatchActivity w;
        final WatchUi.ListPage list;

        Page(WatchActivity w, String title) {
            super(w);
            this.w = w;
            list = new WatchUi.ListPage(w, title);
            addView(list, new LayoutParams(-1, -1));
        }

        @Override public void turn(float clicks) { list.turn(clicks); }
        String s(int id) { return w.getString(id); }
    }

    /** Asks the phone when there is one, and answers from the watch itself otherwise. */
    private static void catalog(Context c, String cmd, JSONObject more, Consumer<JSONObject> cb) {
        if (WatchRemote.connected()) { WatchRemote.ask(cmd, more, cb); return; }
        try { more.put("cmd", cmd); } catch (JSONException ignored) {}
        WatchCatalog.answer(c, more, cb);
    }

    // ------------------------------------------------------------------ more
    static final class More extends Page implements Live {
        private WatchUi.Row shuffle, repeat, output;

        More(WatchActivity w) {
            super(w, w.getString(R.string.more));
            if (WatchRemote.track() != null) {
                output = list.row(Icons.OUTPUT, s(R.string.output_title), WatchRemote.output(), () -> w.open(new Output(w)));
                list.row(Icons.LYRICS, s(R.string.lyrics), null, () -> w.open(new Words(w)));
                shuffle = list.row(Icons.SHUFFLE, s(R.string.shuffle), null, WatchRemote::toggleShuffle);
                repeat = list.row(Icons.REPEAT, s(R.string.tv_repeat), null, WatchRemote::cycleRepeat);
            }
            list.row(Icons.LIBRARY, s(R.string.tab_library), null, () -> w.open(new Browse(w)));
            list.row(Icons.OVERRIDE, s(R.string.override_title), null, () -> w.open(new Devices(w)));
            list.row(Icons.DEVICE_PHONE, s(R.string.link_from_phone), null, () -> w.open(new Link(w)));
            list.row(Icons.SETTINGS, s(R.string.tab_settings), null, () -> w.open(new Options(w)));
            sync();
        }

        @Override public void sync() {
            if (output == null) return;
            output.sub(WatchRemote.output());
            shuffle.on(WatchRemote.shuffle());
            repeat.on(!"off".equals(WatchRemote.repeat()));
            repeat.icon.setIcon("track".equals(WatchRemote.repeat()) ? Icons.REPEAT_ONE : Icons.REPEAT);
        }
    }

    // ------------------------------------------------------------------ up next
    static final class Queue extends Page implements Live {
        private String shown = "";

        Queue(WatchActivity w) { super(w, w.getString(R.string.up_next)); sync(); }

        @Override public void sync() {
            Player.Track t = WatchRemote.track();
            String key = t == null ? "-" : t.id + t.uri;
            if (key.equals(shown)) return;
            shown = key;
            if (WatchRemote.here()) SongList.queue(q -> { if (key.equals(shown)) fill(q); });
            else WatchRemote.ask("queue", null, r -> { if (key.equals(shown) && r != null) fill(r); });
        }

        private void fill(SongList.Queue q) {
            list.clear();
            int from = Math.max(0, q.index - 2), to = Math.min(q.tracks.size(), from + 60);
            for (int i = from; i < to; i++) {
                final int at = i;
                add(q.tracks.get(i).name, q.tracks.get(i).artist, i == q.index, () -> SongList.jumpTo(q, at));
            }
        }

        private void fill(JSONObject r) {
            list.clear();
            JSONArray l = r.optJSONArray("songs");
            if (l == null || l.length() == 0) { list.text(s(R.string.queue_empty)); return; }
            for (int i = 0; i < l.length(); i++) {
                JSONObject o = l.optJSONObject(i);
                final int at = o.optInt("i");
                add(o.optString("t"), o.optString("s"), at == r.optInt("now"), () -> WatchRemote.ask("jump", WatchRemote.with("i", at), x -> {}));
            }
        }

        private void add(String name, String artist, boolean now, Runnable click) {
            WatchUi.Row r = list.row(0, name, artist, click).on(now);
            if (now) list.show(r);
        }
    }

    // ------------------------------------------------------------------ output
    static final class Output extends Page {
        Output(WatchActivity w) { super(w, w.getString(R.string.output_title)); build(); }

        private void build() {
            list.clear();
            boolean here = WatchRemote.here();
            list.row(Icons.DEVICE_WATCH, s(R.string.watch_this), s(here ? R.string.watch_playing_here : R.string.watch_play_here), here ? null : this::bring).on(here);
            if (here) {
                if (WatchRemote.connected()) list.row(Icons.DEVICE_PHONE, WatchRemote.phoneName, s(R.string.watch_move_phone),
                        () -> WatchRemote.sendToPhone(w, ok -> { if (ok) w.home(); else w.toast(R.string.override_failed); }));
                list.row(Icons.HEADPHONES, s(R.string.watch_earphones), null, () -> OutputSheet.openSystemSwitcher(w));
                return;
            }
            list.row(Icons.OVERRIDE, s(R.string.override_title), null, () -> w.open(new Devices(w)));
            WatchRemote.ask("outputs", null, this::addPhoneOutputs);
        }

        private void addPhoneOutputs(JSONObject r) {
            JSONArray l = r == null ? null : r.optJSONArray("list");
            if (l == null) return;
            boolean can = r.optBoolean("can");
            list.head(WatchRemote.phoneName);
            for (int i = 0; i < l.length(); i++) {
                JSONObject o = l.optJSONObject(i);
                final int id = o.optInt("id");
                list.row(o.optBoolean("speaker") ? Icons.DEVICE_PHONE : Icons.HEADPHONES, o.optString("name"), null, () -> {
                    if (can) WatchRemote.ask("output", WatchRemote.with("id", id), x -> build());
                    else w.toast(R.string.watch_output_on_phone);
                }).on(o.optBoolean("on"));
            }
        }

        private void bring() {
            WatchRemote.bringHere(w, why -> { if (why == null) w.home(); else w.toast(why); });
        }
    }

    // ------------------------------------------------------------------ lyrics
    static final class Words extends FrameLayout implements Live, WatchUi.Turns {
        private final TvLyrics lyrics;

        Words(WatchActivity w) {
            super(w);
            setBackgroundColor(0xFF000000);
            lyrics = new TvLyrics(w, 17f, true);
            lyrics.source = new TvLyrics.Source() {
                @Override public Player.Track track() { return WatchRemote.track(); }
                @Override public long position() { return WatchRemote.position(); }
                @Override public boolean playing() { return WatchRemote.playing(); }
            };
            int side = Math.round(Ui.screenW * 0.1f);
            lyrics.setPadding(side, 0, side, 0);
            addView(lyrics, new LayoutParams(-1, -1));
            lyrics.follow();
        }

        @Override public void sync() { lyrics.follow(); lyrics.invalidate(); }
        @Override public void turn(float clicks) { WatchRemote.setVolume(WatchRemote.volume() + clicks * 0.045f); WatchUi.tick(this); }
    }

    // ------------------------------------------------------------------ library
    static final class Browse extends Page {
        Browse(WatchActivity w) { super(w, w.getString(R.string.tab_library)); load("library"); }

        private void load(String what) {
            list.clear();
            list.text(s(R.string.loading));
            catalog(w, "browse", WatchRemote.with("what", what), r -> {
                list.clear();
                JSONArray l = r == null ? null : r.optJSONArray("shelves");
                for (int i = 0; l != null && i < l.length(); i++) {
                    JSONObject shelf = l.optJSONObject(i);
                    final int at = i;
                    JSONObject first = shelf.optJSONArray("items").optJSONObject(0);
                    list.row(0, shelf.optString("title"), first == null ? "" : first.optString("t"), () -> w.open(new Shelf(w, shelf, at)));
                }
                if (l == null || l.length() == 0) {
                    list.text(s(l == null ? R.string.load_failed : R.string.empty));
                    list.row(Icons.REPEAT, s(R.string.retry), null, () -> load(what));
                }
                if ("library".equals(what)) list.row(Icons.HOME, s(R.string.tab_home), null, () -> load("home"));
            });
        }
    }

    private static final class Shelf extends Page {
        Shelf(WatchActivity w, JSONObject shelf, int at) {
            super(w, shelf.optString("title"));
            JSONArray items = shelf.optJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                final int k = i;
                Runnable open = () -> w.open(new Songs(w, o.optString("t"), at, k));
                Runnable play = () -> catalog(w, "play_song", WatchRemote.with("shelf", at, "item", k), r -> started(w, r));
                list.row(0, o.optString("t"), o.optString("s"), o.optBoolean("open") ? open : play);
            }
        }
    }

    private static void started(WatchActivity w, JSONObject r) {
        if (r != null && r.optBoolean("ok")) w.home(); else w.toast(R.string.playback_failed);
    }

    private static final class Songs extends Page {
        Songs(WatchActivity w, String title, int shelf, int item) {
            super(w, title);
            list.text(s(R.string.loading));
            catalog(w, "open", WatchRemote.with("shelf", shelf, "item", item), r -> {
                list.clear();
                JSONArray l = r == null ? null : r.optJSONArray("songs");
                if (l == null || l.length() == 0) { list.text(s(l == null ? R.string.load_failed : R.string.empty)); return; }
                list.row(Icons.SHUFFLE, s(R.string.shuffle), null, () -> play(0, true));
                for (int i = 0; i < l.length(); i++) {
                    final int k = i;
                    list.row(0, l.optJSONObject(i).optString("t"), l.optJSONObject(i).optString("s"), () -> play(k, false));
                }
            });
        }

        private void play(int i, boolean shuffled) {
            catalog(w, "play_opened", WatchRemote.with("item", i, "shuffled", shuffled), r -> started(w, r));
        }
    }

    // ------------------------------------------------------------------ other devices
    /** Devices this watch reaches itself, then the ones only the phone reaches. */
    static final class Devices extends Page {
        private JSONArray viaPhone = new JSONArray();

        Devices(WatchActivity w) {
            super(w, w.getString(R.string.override_title));
            OverrideService.probe();
            peers();
            WatchRemote.ask("devices", null, r -> {
                if (r != null && r.optJSONArray("list") != null) viaPhone = r.optJSONArray("list");
                peers();
            });
        }

        void peers() {
            list.clear();
            List<String> seen = new ArrayList<>();
            for (OverrideService.Peer p : OverrideService.getPeers()) {
                // the paired phone is already what this watch controls
                if (!p.online || WatchRemote.connected() && OverridePull.nameOf(w, p).equals(WatchRemote.phoneName)) continue;
                try { add(WatchHost.describe(w, p), p); seen.add(p.id); } catch (JSONException ignored) {}
            }
            for (int i = 0; i < viaPhone.length(); i++) {
                JSONObject o = viaPhone.optJSONObject(i);
                String id = o.optString("id");
                if (seen.contains(id) || id.equals(OverrideService.myDeviceId())) continue;
                add(o, null);
                seen.add(id);
            }
            if (!seen.isEmpty()) return;
            boolean ready = OverrideKeepAliveService.wanted(w) || WatchRemote.connected() && WatchRemote.phoneOverride;
            list.text(s(ready ? R.string.tv_no_devices : R.string.tv_override_off));
            if (!ready) list.row(Icons.DEVICE_PHONE, s(R.string.link_from_phone), null, () -> w.open(new Link(w)));
        }

        private void add(JSONObject o, OverrideService.Peer direct) {
            list.row(o.optInt("icon"), o.optString("name"), o.optBoolean("playing") ? o.optString("title") : "", () -> w.open(new Device(w, o, direct)));
        }
    }

    private static final class Device extends Page {
        private final String id;

        Device(WatchActivity w, JSONObject o, OverrideService.Peer direct) {
            super(w, o.optString("name"));
            id = o.optString("id");
            String playing = o.optBoolean("playing") ? o.optString("title") : "", source = o.optString("source");
            if (!playing.isEmpty()) {
                list.text(playing);
                // a watch has no Spotify or TIDAL player, and another device's own files are only reachable directly
                if ("ytm".equals(source) || direct != null && "local".equals(source))
                    list.row(Icons.DEVICE_WATCH, s(R.string.watch_take_watch), null, () -> toWatch(direct));
                if (WatchRemote.connected()) list.row(Icons.DEVICE_PHONE, s(R.string.watch_take_phone), WatchRemote.phoneName, () -> viaPhone("pull"));
            }
            if (WatchRemote.track() != null) list.row(Icons.OVERRIDE, s(R.string.tv_send), WatchRemote.track().name, () -> send(direct));
            if (list.content.getChildCount() == 1) list.text(s(R.string.watch_nothing));
        }

        private void send(OverrideService.Peer direct) {
            if (!WatchRemote.here()) viaPhone("send");
            else if (direct != null) { Player.sendOverride(direct, null, null); w.home(); }
            else WatchRemote.sendToPhone(w, ok -> { if (ok) viaPhone("send"); else w.toast(R.string.override_failed); });
        }

        private void viaPhone(String what) {
            WatchRemote.ask("device", WatchRemote.with("id", id, "what", what), r -> {
                if (r != null && r.optBoolean("ok")) w.home(); else w.toast(R.string.override_failed);
            });
        }

        private void toWatch(OverrideService.Peer direct) {
            if (direct != null) {
                OverridePull.start(w, null, direct, ok -> { if (ok) w.home(); else w.toast(R.string.override_failed); });
                return;
            }
            WatchRemote.ask("device", WatchRemote.with("id", id, "what", "relay"), r -> {
                if (r == null || !r.optBoolean("ok")) { w.toast(R.string.override_failed); return; }
                WatchRemote.playHere(w, r.optJSONObject("song"), null);
                w.home();
            });
        }
    }

    // ------------------------------------------------------------------ passkey and sign-ins
    static final class Link extends Page {
        Link(WatchActivity w) { super(w, w.getString(R.string.link_from_phone)); start(); }

        private void start() {
            list.clear();
            if (!WatchRemote.connected()) {
                list.text(s(R.string.watch_no_phone));
                list.row(Icons.REPEAT, s(R.string.retry), null, () -> { WatchRemote.refresh(w); postDelayed(this::start, 1500); });
                return;
            }
            list.text(w.getString(R.string.watch_link_text, WatchRemote.phoneName));
            list.row(Icons.DEVICE_PHONE, s(R.string.watch_link_get), null, this::get);
        }

        private void get() {
            list.clear();
            list.text(s(R.string.loading));
            WatchRemote.pullBundle(w, got -> {
                list.clear();
                if (got == null) {
                    list.text(s(R.string.link_failed));
                    list.row(Icons.REPEAT, s(R.string.retry), null, this::start);
                    return;
                }
                w.listen();
                list.text(got.isEmpty() ? s(R.string.link_nothing) : w.getString(R.string.watch_link_got, android.text.TextUtils.join(", ", got)));
                list.text(s(R.string.watch_link_services));
                list.row(Icons.CHECK, s(R.string.link_finish), null, w::home);
            });
        }
    }

    // ------------------------------------------------------------------ settings
    static final class Options extends Page {
        Options(WatchActivity w) { super(w, w.getString(R.string.tab_settings)); build(); }

        private void build() {
            list.clear();
            android.content.SharedPreferences p = MainActivity.prefs(w);
            boolean on = OverrideService.enabled(w);
            list.row(Icons.OVERRIDE, s(R.string.override_title), s(on ? R.string.eq_state_on : R.string.eq_state_off), () -> {
                p.edit().putBoolean(OverrideService.PREF_ENABLED, !on).apply();
                applied();
            }).on(on);
            list.row(Icons.LINK, s(R.string.override_passkey_title), s(OverrideService.hasValidPasskey(w) ? R.string.override_passkey_set : R.string.override_passkey_unset),
                    () -> w.ask(R.string.override_passkey_title, v -> {
                        if (v.length() < OverrideService.MIN_PASSKEY_LEN) { w.toast(R.string.override_passkey_short); return; }
                        OverrideService.setPasskey(w, v);
                        applied();
                    }));
            list.row(Icons.DEVICE_WATCH, s(R.string.override_own_name), DeviceNames.localDeviceName(w), () -> w.ask(R.string.override_own_name, v -> {
                p.edit().putString(OverrideService.PREF_OWN_NAME, v).apply();
                applied();
            }));
            list.row(Icons.DOWNLOAD, s(R.string.tv_update), MainActivity.version(), () -> Updater.check((r, err) -> {
                if (r != null) Updater.install(w, r); else w.toast(err == null ? R.string.upd_latest : R.string.load_failed);
            }));
        }

        private void applied() { OverrideService.syncConfig(w); build(); }
    }
}
