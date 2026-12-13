package com.thankmelater.app;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Optional app lock. When it is on, the app asks for a fingerprint, face or the phone's screen
 * lock on a cold start and after it has been in the background for more than a minute. The grace
 * period keeps the file picker and the unlock prompt itself from locking the app again.
 */
final class AppLock implements Application.ActivityLifecycleCallbacks {
  static final long GRACE_MS = 60_000;
  private static AppLock instance;
  private int started;
  private long backgroundSince;
  private boolean locked = true;
  /** Messages that came in while locked, shown on the first screen opened after unlocking. */
  private final List<String> held = new ArrayList<>();
  /**
   * Open dialogs and the screen each belongs to. A dialog is a window of its own, so hiding the
   * screen's content and the screen's FLAG_SECURE don't cover it.
   */
  private static final Map<Dialog, WeakReference<Activity>> dialogs = new WeakHashMap<>();

  private AppLock() {}

  private static Application installedOn;

  /** Called once per process from {@link App}; a new process always starts locked. */
  static void install(Application app) {
    if (installedOn == app) return;
    instance = new AppLock();
    installedOn = app;
    app.registerActivityLifecycleCallbacks(instance);
  }

  static boolean enabled(Context c) {
    return c.getSharedPreferences("security", Context.MODE_PRIVATE).getBoolean("lock", false);
  }

  static void enabled(Context c, boolean on) {
    c.getSharedPreferences("security", Context.MODE_PRIVATE).edit().putBoolean("lock", on).apply();
    // The person turning it on is already in the app.
    if (on) unlocked();
  }

  /** The lock needs a fingerprint, face or screen lock set up on the phone. */
  static boolean available(Context c) {
    KeyguardManager k = c.getSystemService(KeyguardManager.class);
    return k != null && k.isDeviceSecure();
  }

  static void unlocked() {
    if (instance != null) instance.locked = false;
  }

  /** Locks immediately, as after a cold start. Used by tests. */
  static void lockNow() {
    if (instance != null) instance.locked = true;
  }

  /** True while the lock screen must be shown before anything else. */
  static boolean showing(Context c) {
    return instance != null && instance.locked && enabled(c) && available(c);
  }

  /** Release builds block screenshots, screen recording and recents previews of the app. */
  static boolean secureBuild(Context c) {
    return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0;
  }

  /**
   * Covers a dialog like the screen it opens over: blocked from screenshots in release builds, and
   * hidden (without losing what was typed) while the lock screen is needed. Every dialog the app
   * shows goes through here; {@link Ui.Alert} does it for alert dialogs.
   */
  static <D extends Dialog> D guard(D d) {
    Activity a = activity(d.getContext());
    if (a == null) return d;
    if (secureBuild(a)) d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    synchronized (dialogs) {
      dialogs.put(d, new WeakReference<>(a));
    }
    // Shown while locked, such as a save that failed in the background: wait for the unlock.
    if (showing(a)) d.getWindow().getDecorView().setVisibility(View.INVISIBLE);
    return d;
  }

  private static Activity activity(Context c) {
    while (c instanceof ContextWrapper) {
      if (c instanceof Activity) return (Activity) c;
      c = ((ContextWrapper) c).getBaseContext();
    }
    return null;
  }

  /** A short message, held until the app is unlocked: a toast shows over the lock screen. */
  static void notice(Context c, String value) {
    if (showing(c)) instance.held.add(value);
    else Toast.makeText(c, value, Toast.LENGTH_LONG).show();
  }

  @Override
  public void onActivityStarted(Activity a) {
    if (started == 0
        && backgroundSince > 0
        && SystemClock.elapsedRealtime() - backgroundSince > GRACE_MS) locked = true;
    started++;
    // Hide the screen's contents until it is unlocked, so nothing shows before the lock screen.
    if (!(a instanceof LockActivity)) hide(a, showing(a));
  }

  @Override
  public void onActivityResumed(Activity a) {
    if (a instanceof LockActivity) return;
    if (showing(a)) {
      hide(a, true);
      a.startActivity(
          new Intent(a, LockActivity.class)
              .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    } else {
      hide(a, false);
      if (!held.isEmpty()) {
        String message = String.join("\n", held);
        held.clear();
        Toast.makeText(a, message, Toast.LENGTH_LONG).show();
      }
    }
  }

  /**
   * Hides the screen's content area. (Android makes the window itself visible again after every
   * resume, so the window can't be used for this.) Its dialogs are hidden whole: an invisible
   * dialog window takes no touches, and stays open with its input for after the unlock.
   */
  private static void hide(Activity a, boolean hidden) {
    View content = a.findViewById(android.R.id.content);
    if (content != null) content.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
    List<Dialog> open = new ArrayList<>();
    synchronized (dialogs) {
      for (Map.Entry<Dialog, WeakReference<Activity>> e : dialogs.entrySet())
        if (e.getValue().get() == a) open.add(e.getKey());
    }
    for (Dialog d : open)
      d.getWindow().getDecorView().setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
  }

  @Override
  public void onActivityStopped(Activity a) {
    started = Math.max(0, started - 1);
    if (started == 0) backgroundSince = SystemClock.elapsedRealtime();
  }

  @Override
  public void onActivityCreated(Activity a, Bundle b) {}

  @Override
  public void onActivityPaused(Activity a) {}

  @Override
  public void onActivitySaveInstanceState(Activity a, Bundle b) {}

  @Override
  public void onActivityDestroyed(Activity a) {
    synchronized (dialogs) {
      dialogs.values().removeIf(ref -> ref.get() == null || ref.get() == a);
    }
  }
}
