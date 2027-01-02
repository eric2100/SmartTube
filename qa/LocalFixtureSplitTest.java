package com.liskovsoft.smartyoutubetv2.tv.qa;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import java.util.concurrent.atomic.AtomicInteger;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.decoder.DecoderCounters;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.BrowseActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.search.tags.SearchTagsActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.PlaybackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.PlaybackFragment;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LocalFixtureSplitTest {
    private static final String TAG = "QA6733_FIXTURE";
    private final Instrumentation instr = InstrumentationRegistry.getInstrumentation();
    private final Context ctx = instr.getTargetContext();

    private String shell(String cmd) throws Exception {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(instr.getUiAutomation().executeShellCommand(cmd));
             ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) != -1) buf.write(b, 0, n);
            return buf.toString("UTF-8");
        }
    }
    private <T> T ui(java.util.concurrent.Callable<T> f) throws Exception {
        AtomicReference<T> ref = new AtomicReference<>();
        AtomicReference<Exception> err = new AtomicReference<>();
        instr.runOnMainSync(() -> {
            try { ref.set(f.call()); } catch (Exception e) { err.set(e); }
        });
        if (err.get() != null) throw err.get();
        return ref.get();
    }
    private void screenshot(String name) throws Exception {
        Bitmap b = instr.getUiAutomation().takeScreenshot();
        assertNotNull("screenshot", b);
        try (OutputStream out = new FileOutputStream(new File(ctx.getCacheDir(), "qa6733-" + name + ".png"))) {
            assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally { b.recycle(); }
    }
    private File fixture() throws Exception {
        File file = new File(ctx.getCacheDir(), "qa6733-local-fixture.mp4");
        try (InputStream in = instr.getContext().getAssets().open("qa6733-local-fixture.mp4");
             OutputStream out = new FileOutputStream(file)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
        assertTrue("fixture is nonempty", file.length() > 10000);
        return file;
    }
    private Activity awaitActivity(Instrumentation.ActivityMonitor mon, String name) {
        Activity a = mon.waitForActivityWithTimeout(30000);
        instr.removeMonitor(mon);
        assertNotNull(name, a);
        return a;
    }
    private int[] bounds(Activity a) throws Exception {
        return ui(() -> {
            View decor = a.getWindow().getDecorView();
            int[] xy = new int[2];
            decor.getLocationOnScreen(xy);
            return new int[]{xy[0], xy[1], decor.getWidth(), decor.getHeight()};
        });
    }
    private void split(Activity a, int expectedTask) throws Exception {
        assertTrue("activity alive", ui(() -> !a.isFinishing() && !a.isDestroyed()));
        assertTrue("split", ui(a::isInMultiWindowMode));
        assertFalse("not PiP", ui(a::isInPictureInPictureMode));
        assertEquals("same task", expectedTask, (int) ui(a::getTaskId));
    }
    private long[] samples(PlaybackActivity a) throws Exception {
        return ui(() -> {
            PlaybackView v = a.getPlaybackView();
            if (v == null || !v.isEngineInitialized()) return new long[]{-1,-1,-1,0};
            Field f = PlaybackFragment.class.getDeclaredField("mPlayer");
            f.setAccessible(true);
            SimpleExoPlayer player = (SimpleExoPlayer) f.get(v);
            DecoderCounters counters = player != null ? player.getVideoDecoderCounters() : null;
            if (counters != null) counters.ensureUpdated();
            return new long[]{v.getPositionMs(), counters == null ? -1 : counters.renderedOutputBufferCount,
                    v.getDurationMs(), v.isPlaying() ? 1 : 0};
        });
    }
    private void growth(long[] previous, long[] current, String label) {
        Log.i(TAG, label + " " + java.util.Arrays.toString(previous) + " -> " + java.util.Arrays.toString(current));
        assertTrue(label + " playing", current[3] == 1);
        assertTrue(label + " real position advance", current[0] > previous[0] + 500);
        assertTrue(label + " decoded/rendered frame advance", current[1] > previous[1] + 5);
    }

    @Test public void testLocalVideoWithSplitFocusResizeAndBack() throws Exception {
        File file = fixture();
        shell("wm size 1280x800");
        shell("wm density 160");
        shell("settings put system accelerometer_rotation 0");
        shell("settings put system user_rotation 1");
        shell("input keyevent KEYCODE_WAKEUP");
        shell("wm dismiss-keyguard");
        // Both apps use the stock API 30 split system. No forced resize toggle.
        Log.i(TAG, "force_resizable_activities=" + shell("settings get global force_resizable_activities"));
        Log.i(TAG, shell("am start -W --windowingMode 3 -n com.android.settings/.Settings"));
        SystemClock.sleep(3000);
        Instrumentation.ActivityMonitor browseMon = instr.addMonitor(BrowseActivity.class.getName(), null, false);
        // Test shell can start the normal, exported launcher entry.
        Log.i(TAG, shell("am start -W --windowingMode 4 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "
                + ctx.getPackageName() + "/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity"));
        Activity browse = awaitActivity(browseMon, "browse");
        SystemClock.sleep(5000);
        int task = ui(browse::getTaskId);
        split(browse, task);
        screenshot("01-browse");

        Instrumentation.ActivityMonitor searchMon = instr.addMonitor(SearchTagsActivity.class.getName(), null, false);
        ui(() -> { SearchPresenter.instance(ctx).startSearch("offline QA fixture"); return null; });
        Activity search = awaitActivity(searchMon, "search");
        SystemClock.sleep(3000);
        split(search, task);
        screenshot("02-search");
        final AtomicInteger replacementSearch = new AtomicInteger();
        final Application.ActivityLifecycleCallbacks watcher = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle state) {
                if (a instanceof SearchTagsActivity && a != search) {
                    replacementSearch.incrementAndGet();
                    Log.i(TAG, "BACK_PARENT_INSTANCE_RECREATED task=" + a.getTaskId());
                }
            }
            @Override public void onActivityResumed(Activity a) {
                if (a instanceof SearchTagsActivity)
                    Log.i(TAG, "Search resumed sameInstance=" + (a == search) + " task=" + a.getTaskId());
            }
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
            @Override public void onActivityDestroyed(Activity a) {}
        };
        ui(() -> { ((Application) ctx.getApplicationContext()).registerActivityLifecycleCallbacks(watcher); return null; });
        shell("svc wifi disable");
        shell("svc data disable");
        Instrumentation.ActivityMonitor playMon = instr.addMonitor(PlaybackActivity.class.getName(), null, false);
        ui(() -> { ViewManager.instance(ctx).startView(PlaybackView.class); return null; });
        PlaybackActivity play = (PlaybackActivity) awaitActivity(playMon, "playback");
        SystemClock.sleep(3000);
        split(play, task);
        // This is a fixture-source injection, not an attempt to access YouTube.
        // App under test still uses its real PlaybackView/ExoPlayer and decoder.
        // Avoid any invented video ID, credentials or external media URL.
        ui(() -> {
            PlaybackView view = play.getPlaybackView();
            assertNotNull("PlaybackView", view);
            assertTrue("engine initialized", view.isEngineInitialized());
            Video v = new Video();
            v.title = "Offline QA fixture";
            v.incognito = true;
            view.setVideo(v);
            view.openUrlList(Collections.singletonList(Uri.fromFile(file).toString()));
            view.setPlayWhenReady(true);
            return null;
        });
        long[] p0 = null;
        for (int i=0; i<30; ++i) {
            SystemClock.sleep(1000);
            p0 = samples(play);
            if (p0[0] >= 1000 && p0[1] >= 10 && p0[2] >= 60000 && p0[3] == 1) break;
        }
        assertNotNull(p0);
        Log.i(TAG, "first real samples " + java.util.Arrays.toString(p0));
        assertTrue("local MP4 started and rendered", p0[0] >= 1000 && p0[1] >= 10 && p0[2] >= 60000 && p0[3] == 1);
        screenshot("03-playing");
        SystemClock.sleep(3000);
        long[] p1 = samples(play);
        growth(p0,p1,"uninterrupted");
        int[] b = bounds(play);
        Log.i(TAG, "split bounds " + java.util.Arrays.toString(b));
        boolean right = b[0] > 300 && b[2] > 300;
        boolean bottom = b[1] > 300 && b[3] > 300;
        assertTrue("player located in a secondary pane", right || bottom);
        Log.i(TAG, "orientation " + (right ? "left-right" : "top-bottom"));
        // Enable legitimate background PiP option to exercise the PR guard.
        ui(() -> { PlayerData.instance(ctx).setBackgroundMode(PlayerData.BACKGROUND_MODE_PIP); return null; });
        if (right) shell("input tap " + (b[0]/2) + " " + (b[1]+b[3]/3));
        else shell("input tap " + (b[0]+b[2]/3) + " " + (b[1]/2));
        SystemClock.sleep(3500);
        split(play, task);
        assertFalse("companion really has focus", ui(play::hasWindowFocus));
        long[] p2 = samples(play);
        growth(p1,p2,"companion focus");
        screenshot("04-companion-focus");

        if (right) {
            int middle = b[1]+b[3]/2;
            shell("input swipe " + (b[0]-8) + " " + middle + " " + (b[0]+120) + " " + middle + " 700");
        } else {
            int middle = b[0]+b[2]/2;
            shell("input swipe " + middle + " " + (b[1]-8) + " " + middle + " " + (b[1]+120) + " 700");
        }
        SystemClock.sleep(3500);
        split(play,task);
        int[] resized = bounds(play);
        Log.i(TAG, "resized bounds " + java.util.Arrays.toString(resized));
        assertTrue("real pane resize occurred", Math.abs(resized[right ? 2 : 3]-b[right ? 2 : 3]) >= 20);
        long[] p3 = samples(play);
        growth(p2,p3,"divider resize");
        screenshot("05-resize");

        ui(() -> { PlayerData.instance(ctx).setBackgroundMode(PlayerData.BACKGROUND_MODE_DEFAULT); return null; });
        shell("input tap " + (resized[0]+resized[2]/2) + " " + (resized[1]+resized[3]/2));
        SystemClock.sleep(1000);
        assertTrue("player regained focus before Back", ui(play::hasWindowFocus));
        // A touch tickles player controls. Back must first dismiss any overlay,
        // then navigate normally; never execute unbounded repeated key presses.
        for (int attempt = 1; attempt <= 3; attempt++) {
            boolean searchFocused = ui(search::hasWindowFocus);
            if (searchFocused) break;
            assertTrue("focus still in player before Back " + attempt, ui(play::hasWindowFocus));
            boolean overlay = ui(() -> ((PlaybackFragment) play.getPlaybackView()).isOverlayShown());
            Log.i(TAG, "Back " + attempt + " controls visible=" + overlay);
            shell("input keyevent KEYCODE_BACK");
            SystemClock.sleep(2500);
            screenshot("back-attempt-" + attempt);
            assertEquals("BACK_PARENT_INSTANCE_RECREATED", 0, replacementSearch.get());
        }
        split(search,task);
        assertTrue("back returned to original search", ui(search::hasWindowFocus));
        assertEquals("BACK_PARENT_INSTANCE_RECREATED", 0, replacementSearch.get());
        ui(() -> { ((Application) ctx.getApplicationContext()).unregisterActivityLifecycleCallbacks(watcher); return null; });
        screenshot("06-back");
        Log.i(TAG,"LOCAL_FIXTURE_SPLIT_PASS (not YouTube/JHY verification)");
    }
}
