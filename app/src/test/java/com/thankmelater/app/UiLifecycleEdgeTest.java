package com.thankmelater.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import com.thankmelater.app.Finance.Entry;
import java.io.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.Executor;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowToast;

/** Screen state and messages stay right across locking, failed saves and renames. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class UiLifecycleEdgeTest {
  private final android.app.Application app = RuntimeEnvironment.getApplication();
  private Executor original;
  private final List<Runnable> queued = new ArrayList<>();

  @Before
  public void setup() {
    original = MasterSave.executor;
    MasterSave.executor = queued::add;
    MasterSave.resetProcessForTest();
    app.deleteDatabase("pocket-budget.db");
    ShadowToast.reset();
  }

  @After
  public void cleanup() {
    MasterSave.executor = original;
    MasterSave.resetProcessForTest();
    AppLock.enabled(app, false);
    AppLock.unlocked();
  }

  private static void idle() {
    Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
  }

  private TextView find(View view, String text) {
    if (view instanceof TextView && ((TextView) view).getText().toString().equals(text))
      return (TextView) view;
    if (view instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) view;
      for (int i = g.getChildCount() - 1; i >= 0; i--) {
        TextView found = find(g.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }

  private TextView findStarting(View view, String prefix) {
    if (view instanceof TextView && ((TextView) view).getText().toString().startsWith(prefix))
      return (TextView) view;
    if (view instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) view;
      for (int i = 0; i < g.getChildCount(); i++) {
        TextView found = findStarting(g.getChildAt(i), prefix);
        if (found != null) return found;
      }
    }
    return null;
  }

  private <T extends View> List<T> all(View view, Class<T> type, List<T> into) {
    if (type.isInstance(view)) into.add(type.cast(view));
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
        all(((ViewGroup) view).getChildAt(i), type, into);
    return into;
  }

  private void click(View root, String label) {
    View target = find(root, label);
    assertNotNull("Missing control: " + label, target);
    while (!target.isClickable() && target.getParent() instanceof View)
      target = (View) target.getParent();
    target.performClick();
    idle();
  }

  private void lockOn() {
    Shadows.shadowOf(app.getSystemService(KeyguardManager.class)).setIsDeviceSecure(true);
    AppLock.enabled(app, true);
  }

  /**
   * With the lock on, every cold start is locked, so the "entered recurring" message was dropped
   * on every launch. It must wait for the unlock instead of being lost (or shown over the lock).
   */
  @Test
  public void recurringMessageWaitsForUnlockInsteadOfBeingLost() {
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
      Recurring r = new Recurring();
      r.account = "Checking";
      r.payee = "Rent";
      r.amount = -50_000;
      r.start = LocalDate.now().toString();
      db.saveRecurring(r);
    }
    lockOn();
    AppLock.lockNow();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      idle();
      assertNull("Nothing may show over the lock screen", ShadowToast.getTextOfLatestToast());
      AppLock.unlocked();
      controller.pause().resume();
      idle();
      assertEquals("Entered 1 recurring transaction.", ShadowToast.getTextOfLatestToast());
      // Shown once, not again on the next resume.
      ShadowToast.reset();
      controller.pause().resume();
      idle();
      assertNull(ShadowToast.getTextOfLatestToast());
    }
  }

  /** A slow save that finishes while the app is locked must not announce itself over the lock. */
  @Test
  public void saveFinishingWhileLockedWaitsForUnlock() {
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
      Entry e = new Entry();
      e.account = "Checking";
      e.payee = "Market";
      e.amount = -1234;
      db.save(e, false);
    }
    Uri uri = Uri.parse("content://drive/master.csv");
    Map<Uri, byte[]> stored = new HashMap<>();
    ShadowContentResolver resolver = Shadows.shadowOf(app.getContentResolver());
    resolver.registerOutputStreamSupplier(
        uri,
        () ->
            new ByteArrayOutputStream() {
              @Override
              public void close() {
                stored.put(uri, toByteArray());
              }
            });
    resolver.registerInputStreamSupplier(
        uri, () -> new ByteArrayInputStream(stored.getOrDefault(uri, new byte[0])));
    lockOn();
    AppLock.unlocked();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = controller.get();
      a.onActivityResult(12, Activity.RESULT_OK, new Intent().setData(uri));
      idle();
      assertEquals(1, queued.size());
      // The owner leaves; the app locks before the cloud provider finishes.
      AppLock.lockNow();
      controller.pause();
      Shadows.shadowOf(a).clearNextStartedActivities();
      controller.resume();
      idle();
      assertEquals(View.INVISIBLE, a.findViewById(android.R.id.content).getVisibility());
      queued.remove(0).run();
      idle();
      assertNull("Nothing may show over the lock screen", ShadowToast.getTextOfLatestToast());
      AppLock.unlocked();
      controller.pause().resume();
      idle();
      assertEquals("Saved and checked.", ShadowToast.getTextOfLatestToast());
    }
  }

  /** Renaming a category keeps a report drill-down on it pointed at the same transactions. */
  @Test
  public void renamingACategoryKeepsTheReportFilter() {
    String day = LocalDate.now().withDayOfMonth(1).toString();
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
      Entry e = new Entry();
      e.account = "Checking";
      e.payee = "Lunch spot";
      e.category = "Groceries";
      e.date = day;
      e.amount = -2_000;
      db.save(e, false);
    }
    Bundle state = new Bundle();
    state.putInt("tab", 1);
    state.putString("month", java.time.YearMonth.now().toString());
    state.putString("reportFrom", day);
    state.putString("reportTo", LocalDate.now().toString());
    state.putString("reportCategory", "Groceries");
    state.putString("reportPart", ReportData.ALL);
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup(state)) {
      MainActivity a = controller.get();
      click(a.getWindow().getDecorView(), "Groceries");
      AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
      ListAdapter items = menu.getListView().getAdapter();
      int rename = -1;
      for (int i = 0; i < items.getCount(); i++)
        if ("Rename category".equals(items.getItem(i).toString())) rename = i;
      menu.getListView().performItemClick(null, rename, rename);
      idle();
      AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
      ((EditText) find(dialog.getWindow().getDecorView(), "Groceries")).setText("Food");
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      click(a.getWindow().getDecorView(), "Activity");
      View root = a.getWindow().getDecorView();
      assertNotNull("Report banner should follow the rename", findStarting(root, "Report: Food"));
      assertNotNull("The renamed category's spending is still listed", find(root, "Lunch spot"));
    }
  }

  /**
   * Coming back to the app on a later day (process still alive) must not show yesterday's date,
   * "Today" labels and balances. Moving the zone 26 hours forward stands in for the night passing.
   */
  @Test
  public void returningOnANewDayRedrawsTheScreen() {
    TimeZone zone = TimeZone.getDefault();
    try {
      TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT+12"));
      try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
        MainActivity a = controller.get();
        java.time.format.DateTimeFormatter header =
            java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault());
        String before = LocalDate.now().format(header).toUpperCase(Locale.getDefault());
        assertNotNull(find(a.getWindow().getDecorView(), before));
        controller.pause().stop();
        TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT-14"));
        String after = LocalDate.now().format(header).toUpperCase(Locale.getDefault());
        assertNotEquals(before, after);
        controller.restart().resume();
        idle();
        assertNotNull(
            "Header should show the new day", find(a.getWindow().getDecorView(), after));
      }
    } finally {
      TimeZone.setDefault(zone);
    }
  }

  /**
   * A failed save of a recurring edit must not half-apply the new schedule: changing the date,
   * hitting an error, then changing it back must leave the schedule exactly as it was.
   */
  @Test
  public void failedRecurringEditDoesNotMoveTheScheduleAnchor() {
    int year = LocalDate.now().getYear() + 1;
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
      Recurring r = new Recurring();
      r.account = "Checking";
      r.payee = "Rent";
      r.amount = -50_000;
      r.start = year + "-01-31";
      r.posted = 1; // next: Feb 28 (or 29)
      db.saveRecurring(r);
    }
    String next;
    try (BudgetDb db = new BudgetDb(app)) {
      next = db.recurring().get(0).next().toString();
    }
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = controller.get();
      // Reach the rule through Recurring (Overview → Coming up is only for the next 14 days).
      java.lang.reflect.Method list;
      try {
        list = MainActivity.class.getDeclaredMethod("recurringList");
        list.setAccessible(true);
        list.invoke(a);
      } catch (ReflectiveOperationException ex) {
        throw new AssertionError(ex);
      }
      idle();
      AlertDialog rules = ShadowAlertDialog.getLatestAlertDialog();
      click(rules.getWindow().getDecorView(), "Rent");
      AlertDialog actions = ShadowAlertDialog.getLatestAlertDialog();
      actions.getListView().performItemClick(null, 0, 0); // Edit
      idle();
      AlertDialog edit = ShadowAlertDialog.getLatestAlertDialog();
      View form = edit.getWindow().getDecorView();
      EditText date = (EditText) find(form, next);
      EditText amount = all(form, EditText.class, new ArrayList<>()).stream()
          .filter(t -> t.getText().toString().equals("500.00"))
          .findFirst()
          .orElseThrow();
      date.setText(year + "-03-05");
      amount.setText("");
      edit.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      assertTrue("The edit should fail and stay open", edit.isShowing());
      // Owner fixes the amount and puts the date back.
      date.setText(next);
      amount.setText("500.00");
      edit.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      assertFalse(edit.isShowing());
    }
    try (BudgetDb db = new BudgetDb(app)) {
      Recurring saved = db.recurring().get(0);
      assertEquals(next, saved.next().toString());
      assertEquals(
          "Rent after next stays on the last day of March",
          year + "-03-31",
          Recurring.occurrence(saved.start, saved.every, saved.posted + 1).toString());
    }
  }
}
