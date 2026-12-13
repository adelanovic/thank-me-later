package com.thankmelater.app;

import static org.junit.Assert.*;

import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import com.thankmelater.app.Finance.Entry;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.Executor;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

/**
 * Collapsing an edited split to one line never loses the original split, and a YNAB category that
 * shares a credit card's name never takes over the card's payoff envelope.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SplitCollapseAndYnabCardCollisionTest {
  private final android.app.Application app = RuntimeEnvironment.getApplication();
  private Executor original;

  @Before
  public void setup() {
    original = MasterSave.executor;
    MasterSave.executor = r -> {};
    MasterSave.resetProcessForTest();
    app.deleteDatabase("pocket-budget.db");
  }

  @After
  public void cleanup() {
    MasterSave.executor = original;
    MasterSave.resetProcessForTest();
  }

  // ───────────── A: split editor collapse ─────────────

  private static Entry part(String category, long amount) {
    Entry e = new Entry();
    e.account = "Checking";
    e.date = "2026-03-04";
    e.payee = "Costco";
    e.category = category;
    e.amount = amount;
    e.memo = category + " memo";
    return e;
  }

  private String seedSplit() {
    try (BudgetDb db = new BudgetDb(app)) {
      db.addName("accounts", "Checking");
      for (String c : List.of("Groceries", "Personal"))
        if (!db.names("categories").contains(c)) db.addName("categories", c);
      Entry pay = part("", 50000);
      pay.payee = "Paycheck";
      pay.date = "2026-03-01";
      db.save(pay, false);
      db.saveSplit(
          null, new ArrayList<>(List.of(part("Groceries", -8000), part("Personal", -2000))));
      return db.entries().stream().filter(e -> !e.split.isEmpty()).findFirst().get().split;
    }
  }

  private static <T extends View> List<T> all(View view, Class<T> type, List<T> out) {
    if (type.isInstance(view)) out.add(type.cast(view));
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
        all(((ViewGroup) view).getChildAt(i), type, out);
    return out;
  }

  private static EditText described(View root, String description) {
    for (EditText t : all(root, EditText.class, new ArrayList<>()))
      if (description.contentEquals(String.valueOf(t.getContentDescription()))) return t;
    throw new AssertionError("No field " + description);
  }

  /** Opens the real split editor on the saved split, as "Edit split" does. */
  private AlertDialog openSplitEditor(MainActivity activity, String split) throws Exception {
    Field dbField = MainActivity.class.getDeclaredField("db");
    dbField.setAccessible(true);
    BudgetDb db = (BudgetDb) dbField.get(activity);
    Method editor = MainActivity.class.getDeclaredMethod("splitEditor", List.class, String.class);
    editor.setAccessible(true);
    editor.invoke(activity, db.splitParts(split), null);
    Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    return ShadowAlertDialog.getLatestAlertDialog();
  }

  private static List<String> snapshot(BudgetDb db) {
    List<String> rows = new ArrayList<>();
    for (Entry e : db.entries())
      rows.add(
          String.join(
              "|",
              e.id,
              e.date,
              e.account,
              e.category,
              e.payee,
              e.memo,
              Long.toString(e.amount),
              e.split));
    Collections.sort(rows);
    return rows;
  }

  @Test
  public void failedCollapseOfEditedSplitKeepsTheOriginalSplit() throws Exception {
    String split = seedSplit();
    List<String> before;
    try (BudgetDb db = new BudgetDb(app)) {
      before = snapshot(db);
    }
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      AlertDialog dialog = openSplitEditor(controller.get(), split);
      View root = dialog.getWindow().getDecorView();
      described(root, "Amount for line 2").setText("");
      all(root, AutoCompleteTextView.class, new ArrayList<>()).get(0).setText("");
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      assertTrue("A rejected save keeps the editor open", dialog.isShowing());
    }
    try (BudgetDb db = new BudgetDb(app)) {
      assertEquals(before, snapshot(db));
      assertEquals(2, db.splitParts(split).size());
      assertEquals(40000, db.scalar("SELECT SUM(amount) FROM entries WHERE account=?", "Checking"));
    }
  }

  @Test
  public void successfulCollapseKeepsAmountDateAndAccountAndRemovesOldParts() throws Exception {
    String split = seedSplit();
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      AlertDialog dialog = openSplitEditor(controller.get(), split);
      View root = dialog.getWindow().getDecorView();
      described(root, "Amount for line 2").setText("");
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      assertFalse(dialog.isShowing());
    }
    try (BudgetDb db = new BudgetDb(app)) {
      assertTrue(db.splitParts(split).isEmpty());
      assertEquals(0, db.scalar("SELECT COUNT(*) FROM entries WHERE split<>''"));
      Entry only = null;
      for (Entry e : db.entries()) if (e.payee.equals("Costco")) only = e;
      assertNotNull(only);
      assertEquals(2, db.entries().size());
      assertEquals(-8000, only.amount);
      assertEquals("2026-03-04", only.date);
      assertEquals("Checking", only.account);
      assertEquals("Groceries", only.category);
      assertEquals("", only.split);
      assertEquals(42000, db.scalar("SELECT SUM(amount) FROM entries WHERE account=?", "Checking"));
    }
  }

  // ───────────── B: YNAB card / category name collision ─────────────

  private static final String HEADER =
      "Account,Flag,Date,Payee,Category Group,Category,Memo,Outflow,Inflow,Cleared\n";
  private static final String REGISTER =
      HEADER
          + "Checking,,01/01/2025,Starting Balance,Inflow,Ready to Assign,,0,1000,Cleared\n"
          + "Visa,,01/01/2025,Starting Balance,,,,300,0,Cleared\n"
          + "Visa,,01/02/2025,Shop,Living,Food,,40,0,Cleared\n";

  private YnabImport.Preview preview(String register, String plan) {
    Map<String, String> kinds = new LinkedHashMap<>();
    kinds.put("Checking", "budget/checking");
    kinds.put("Visa", "budget/credit_card");
    YnabImport.Sources s = new YnabImport.Sources();
    s.addText(register);
    s.addText(plan);
    return YnabImport.preview(s, "M/d/uuuu", false, kinds, true);
  }

  @Test
  public void ordinaryCategoryNamedLikeACardKeepsItsOwnAssignment() {
    // "Visa" is also an ordinary category (no transactions) with its own assignments.
    String plan =
        "Month,Category Group,Category,Assigned,Activity,Available\n"
            + "Jan 2025,Living,Food,100,-40,60\n"
            + "Jan 2025,Credit Card Payments,Visa,50,0,50\n"
            + "Jan 2025,Other,Visa,70,0,70\n"
            + "Feb 2025,Other,Visa,25,0,95\n";
    YnabImport.Preview p = preview(REGISTER, plan);
    assertEquals(Collections.emptyList(), p.errors);
    try (BudgetDb db = new BudgetDb(app)) {
      YnabImport.commit(db, p);
      String envelope = db.envelope("Visa");
      assertNotEquals("Visa", envelope);
      assertTrue(db.names("categories").contains("Visa"));
      assertEquals("Credit Card Payments", db.categoryGroups().get(envelope));
      assertEquals("Other", db.categoryGroups().get("Visa"));
      // Card payoff assignment stays in the envelope; the ordinary category keeps its own.
      assertEquals(
          5000,
          db.scalar(
              "SELECT amount FROM allocations WHERE month='2025-01' AND category=?", envelope));
      assertEquals(
          7000,
          db.scalar("SELECT amount FROM allocations WHERE month='2025-01' AND category='Visa'"));
      assertEquals(
          2500,
          db.scalar("SELECT amount FROM allocations WHERE month='2025-02' AND category='Visa'"));
      assertEquals(
          0,
          db.scalar(
              "SELECT COUNT(*) FROM allocations WHERE month='2025-02' AND category=?", envelope));
      assertEquals(9500, db.available("2025-02", "Visa"));
      // Opening card debt still moves into the envelope, not the ordinary category.
      assertEquals(-30000, db.scalar("SELECT SUM(amount) FROM entries WHERE category=?", envelope));
      assertEquals(0, db.scalar("SELECT COUNT(*) FROM entries WHERE category='Visa'"));
      assertEquals(66000, db.scalar("SELECT SUM(amount) FROM entries"));
    }
  }

  @Test
  public void cardWithoutACollidingCategoryKeepsItsPlainEnvelopeName() {
    String plan =
        "Month,Category Group,Category,Assigned,Activity,Available\n"
            + "Jan 2025,Living,Food,100,-40,60\n"
            + "Jan 2025,Credit Card Payments,Visa,50,0,50\n";
    YnabImport.Preview p = preview(REGISTER, plan);
    assertEquals(Collections.emptyList(), p.errors);
    try (BudgetDb db = new BudgetDb(app)) {
      YnabImport.commit(db, p);
      assertEquals("Visa", db.envelope("Visa"));
      assertEquals(
          5000,
          db.scalar("SELECT amount FROM allocations WHERE month='2025-01' AND category='Visa'"));
      assertEquals(
          10000,
          db.scalar("SELECT amount FROM allocations WHERE month='2025-01' AND category='Food'"));
      assertEquals("Living", db.categoryGroups().get("Food"));
      assertEquals("Credit Card Payments", db.categoryGroups().get("Visa"));
    }
  }
}
