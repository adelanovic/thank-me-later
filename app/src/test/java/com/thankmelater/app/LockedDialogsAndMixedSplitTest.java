package com.thankmelater.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import com.thankmelater.app.Finance.Entry;
import java.io.*;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.Executor;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

/**
 * Dialogs are windows of their own: the app lock and release screenshot blocking must cover them
 * too, not only the screen behind. And a split with both money in and money out lines (as a backup
 * or master CSV can hold) must never have its total changed by the split editor.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LockedDialogsAndMixedSplitTest {
  private final android.app.Application app = RuntimeEnvironment.getApplication();
  private Executor original;
  private final List<Runnable> queued = new ArrayList<>();
  private int flags;

  @Before
  public void setup() {
    flags = app.getApplicationInfo().flags;
    original = MasterSave.executor;
    MasterSave.executor = queued::add;
    MasterSave.resetProcessForTest();
    app.deleteDatabase("pocket-budget.db");
    ShadowToast.reset();
  }

  @After
  public void cleanup() {
    app.getApplicationInfo().flags = flags;
    MasterSave.executor = original;
    MasterSave.resetProcessForTest();
    AppLock.enabled(app, false);
    AppLock.unlocked();
  }

  private static void idle() {
    Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
  }

  private void release(boolean on) {
    if (on) app.getApplicationInfo().flags &= ~ApplicationInfo.FLAG_DEBUGGABLE;
    else app.getApplicationInfo().flags |= ApplicationInfo.FLAG_DEBUGGABLE;
  }

  private void lockOn() {
    Shadows.shadowOf(app.getSystemService(KeyguardManager.class)).setIsDeviceSecure(true);
    AppLock.enabled(app, true);
  }

  private static boolean secure(Dialog d) {
    return (d.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
  }

  private static <T extends View> List<T> all(View view, Class<T> type, List<T> into) {
    if (type.isInstance(view)) into.add(type.cast(view));
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
        all(((ViewGroup) view).getChildAt(i), type, into);
    return into;
  }

  private static Object call(Object target, String name, Class<?>[] types, Object... args)
      throws Exception {
    Method m = target.getClass().getDeclaredMethod(name, types);
    m.setAccessible(true);
    Object result = m.invoke(target, args);
    idle();
    return result;
  }

  private void seedAccount() {
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
    }
  }

  // ───────────── Screenshot blocking ─────────────

  @Test
  public void releaseBuildsBlockScreenshotsOfDialogsToo() throws Exception {
    release(true);
    seedAccount();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = controller.get();
      int windowFlags = a.getWindow().getAttributes().flags;
      assertTrue(
          "Release simulation: the screen itself is secure",
          (windowFlags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
      // A form with financial input.
      call(a, "addAccount", new Class<?>[0]);
      AlertDialog form = ShadowAlertDialog.getLatestAlertDialog();
      assertTrue(form.isShowing());
      assertTrue("The form's own window is secure", secure(form));
      // An error message.
      call(a, "error", new Class<?>[] {Exception.class}, new IllegalStateException("Balance $12"));
      assertTrue("The error's own window is secure", secure(ShadowAlertDialog.getLatestAlertDialog()));
      // The date picker.
      EditText date =
          (EditText)
              call(
                  a,
                  "dateField",
                  new Class<?>[] {LinearLayout.class, String.class, String.class},
                  new LinearLayout(a),
                  "Date",
                  "2026-03-04");
      date.performClick();
      idle();
      Dialog picker = ShadowDialog.getLatestDialog();
      assertTrue(picker instanceof DatePickerDialog);
      assertTrue("The date picker's window is secure", secure(picker));
    }
  }

  @Test
  public void debugBuildsKeepDialogsScreenshotable() throws Exception {
    release(false);
    seedAccount();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      call(controller.get(), "addAccount", new Class<?>[0]);
      assertFalse(secure(ShadowAlertDialog.getLatestAlertDialog()));
    }
  }

  // ───────────── App lock ─────────────

  @Test
  public void lockingHidesAnOpenFormAndUnlockingRestoresItWithTheInput() throws Exception {
    seedAccount();
    lockOn();
    AppLock.unlocked();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = controller.get();
      call(a, "addAccount", new Class<?>[0]);
      AlertDialog form = ShadowAlertDialog.getLatestAlertDialog();
      View decor = form.getWindow().getDecorView();
      EditText name = all(decor, EditText.class, new ArrayList<>()).get(0);
      name.setText("Secret savings");
      // The owner leaves for longer than the grace period.
      controller.pause().stop();
      AppLock.lockNow();
      Shadows.shadowOf(a).clearNextStartedActivities();
      controller.start();
      assertEquals(
          "The form must not show before the lock screen",
          View.INVISIBLE,
          decor.getVisibility());
      controller.resume();
      idle();
      assertEquals(
          LockActivity.class.getName(),
          Shadows.shadowOf(a).getNextStartedActivity().getComponent().getClassName());
      assertEquals(View.INVISIBLE, decor.getVisibility());
      assertTrue("The form is kept, only hidden", form.isShowing());
      AppLock.unlocked();
      controller.pause().resume();
      idle();
      assertEquals(View.VISIBLE, decor.getVisibility());
      assertEquals("Secret savings", name.getText().toString());
    }
  }

  /** A save that fails while the app is locked shows its error only after unlocking. */
  @Test
  public void saveFailureArrivingWhileLockedIsHiddenAndSecure() throws Exception {
    release(true);
    seedAccount();
    Uri uri = Uri.parse("content://drive/master.csv");
    ShadowContentResolver resolver = Shadows.shadowOf(app.getContentResolver());
    resolver.registerOutputStreamSupplier(
        uri,
        () ->
            new OutputStream() {
              @Override
              public void write(int b) throws IOException {
                throw new IOException("Drive is full");
              }
            });
    lockOn();
    AppLock.unlocked();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = controller.get();
      a.onActivityResult(12, Activity.RESULT_OK, new Intent().setData(uri));
      idle();
      assertEquals(1, queued.size());
      AppLock.lockNow();
      controller.pause().stop();
      controller.start().resume();
      idle();
      ShadowAlertDialog.reset();
      queued.remove(0).run();
      idle();
      AlertDialog error = ShadowAlertDialog.getLatestAlertDialog();
      assertNotNull("The failure is reported, not lost", error);
      assertTrue(error.isShowing());
      assertEquals(View.INVISIBLE, error.getWindow().getDecorView().getVisibility());
      assertTrue(secure(error));
      AppLock.unlocked();
      controller.pause().resume();
      idle();
      assertEquals(View.VISIBLE, error.getWindow().getDecorView().getVisibility());
    }
  }

  /**
   * A message from a screen that closes while locked (like "YNAB import saved") waits for the
   * unlock, then shows on whichever screen is open.
   */
  @Test
  public void messagesWaitForUnlockEvenAfterTheirScreenCloses() {
    seedAccount();
    lockOn();
    AppLock.lockNow();
    try (var importer = Robolectric.buildActivity(YnabImportActivity.class).setup()) {
      AppLock.notice(importer.get(), "YNAB import saved");
      idle();
      assertNull("Nothing may show over the lock screen", ShadowToast.getTextOfLatestToast());
      importer.get().finish();
    }
    AppLock.unlocked();
    try (var main = Robolectric.buildActivity(MainActivity.class).setup()) {
      idle();
      assertEquals("YNAB import saved", ShadowToast.getTextOfLatestToast());
      ShadowToast.reset();
      main.pause().resume();
      idle();
      assertNull("Shown once", ShadowToast.getTextOfLatestToast());
    }
  }

  // ───────────── Mixed-sign splits ─────────────

  private static Entry part(String category, long amount) {
    Entry e = new Entry();
    e.account = "Checking";
    e.date = "2026-03-04";
    e.payee = "Store";
    e.category = category;
    e.amount = amount;
    return e;
  }

  private static List<String> snapshot(BudgetDb db) {
    List<String> rows = new ArrayList<>();
    for (Entry e : db.entries())
      rows.add(String.join("|", e.id, e.category, Long.toString(e.amount), e.split));
    Collections.sort(rows);
    return rows;
  }

  private static long net(BudgetDb db) {
    long sum = 0;
    for (Entry e : db.entries()) sum += e.amount;
    return sum;
  }

  /**
   * A purchase of 100.00 with a 20.00 refund on the same receipt nets -80.00. Opening it with "Edit
   * split" and pressing Save without changing anything turned it into -120.00.
   */
  @Test
  public void editingAMixedSignSplitNeverChangesItsMoney() throws Exception {
    List<String> before;
    String split;
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
      for (String c : List.of("Groceries", "Household"))
        if (!db.names("categories").contains(c)) db.addName("categories", c);
      db.saveSplit(null, new ArrayList<>(List.of(part("Groceries", -10_000), part("Household", 2_000))));
      split = db.entries().get(0).split;
      before = snapshot(db);
      assertEquals(-8_000, net(db));
    }
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = controller.get();
      Entry row;
      try (BudgetDb db = new BudgetDb(app)) {
        row = db.splitParts(split).get(0);
      }
      call(a, "entryActions", new Class<?>[] {Entry.class}, row);
      Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(0); // Edit split
      idle();
      AlertDialog shown = ShadowAlertDialog.getLatestAlertDialog();
      Button positive = shown.getButton(AlertDialog.BUTTON_POSITIVE);
      if (positive != null) positive.performClick(); // "Save" with nothing changed
      idle();
      try (BudgetDb db = new BudgetDb(app)) {
        assertEquals("Viewing and saving changes nothing", before, snapshot(db));
        assertEquals(-8_000, net(db));
      }
      String message =
          String.valueOf(Shadows.shadowOf(shown).getMessage());
      assertTrue(message, message.contains("money in and money out"));
    }
  }
}
