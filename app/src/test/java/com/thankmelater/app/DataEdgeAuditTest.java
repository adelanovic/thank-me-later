package com.thankmelater.app;

import static org.junit.Assert.*;

import com.thankmelater.app.Finance.Entry;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Regression tests for malformed backups, out-of-range values and silently dropped rows. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class DataEdgeAuditTest {
  private BudgetDb db;

  @Before
  public void setup() {
    RuntimeEnvironment.getApplication().deleteDatabase("pocket-budget.db");
    db = new BudgetDb(RuntimeEnvironment.getApplication());
    db.addName("accounts", "Checking");
  }

  @After
  public void cleanup() {
    db.close();
  }

  private String backupWithRule(String every) throws Exception {
    Entry e = new Entry();
    e.id = "keep";
    e.account = "Checking";
    e.date = "2026-01-01";
    e.payee = "Opening balance";
    e.amount = 12345;
    db.save(e, false);
    Recurring r = new Recurring();
    r.id = "rule";
    r.account = "Checking";
    r.payee = "Rent";
    r.amount = -1000;
    r.every = every;
    r.start = "2026-01-01";
    db.saveRecurring(r);
    return db.backup();
  }

  private static String withRule(String backup, String field, long value) throws Exception {
    JSONObject root = new JSONObject(backup);
    root.getJSONArray("recurring").getJSONObject(0).put(field, value);
    return root.toString();
  }

  private void assertRefusedAndUnchanged(String bad) throws Exception {
    String before = db.backup();
    try {
      db.restore(bad);
      fail("A damaged backup was restored.");
    } catch (IllegalArgumentException | ArithmeticException | JSONException expected) {
      // Refused.
    }
    assertEquals(before, db.backup());
    assertEquals(1, db.recurring().size());
  }

  /** A count beyond int range used to wrap silently (4294967297 became 1). */
  @Test
  public void restoreRefusesRecurringCountsBeyondIntRange() throws Exception {
    String backup = backupWithRule("month");
    assertRefusedAndUnchanged(withRule(backup, "posted", 4294967297L));
    assertRefusedAndUnchanged(withRule(backup, "base", 4294967296L));
  }

  /**
   * A rule whose next date can't exist used to restore, then make every later recurring list,
   * backup and posting throw, so the budget could no longer even be backed up.
   */
  @Test
  public void restoreRefusesRecurringScheduleThatCannotBeDated() throws Exception {
    String backup = backupWithRule("year");
    assertRefusedAndUnchanged(withRule(backup, "posted", 1_500_000_000L));
    db.backup();
    db.postDueRecurring("2026-01-15");
  }

  /** base + posted past int range used to break posting for every rule. */
  @Test
  public void restoreRefusesRecurringNumbersThatOverflow() throws Exception {
    String backup = backupWithRule("month");
    JSONObject root = new JSONObject(withRule(backup, "base", Integer.MAX_VALUE));
    root.getJSONArray("recurring").getJSONObject(0).put("posted", 1);
    assertRefusedAndUnchanged(root.toString());
  }

  /** Dates with more than four year digits compare wrongly as text, so they must be refused. */
  @Test
  public void datesNeedFourDigitYears() {
    for (String bad : new String[] {"20266-01-05", "+20266-01-05", "-0001-01-05"})
      try {
        Finance.date(bad, "uuuu-MM-dd");
        fail("Accepted " + bad);
      } catch (IllegalArgumentException expected) {
        // Refused.
      }
    try {
      Finance.date("1/5/20266", "M/d/uuuu");
      fail("Accepted a five-digit year");
    } catch (IllegalArgumentException expected) {
      // Refused.
    }
    assertEquals("2026-01-05", Finance.date("1/5/2026", "M/d/uuuu"));
  }

  @Test
  public void allocationMonthsNeedFourDigitYears() {
    db.addName("categories", "Food");
    for (String bad : new String[] {"+10000-01", "-0001-01", "20266-01"})
      try {
        db.allocate(bad, "Food", 100);
        fail("Accepted month " + bad);
      } catch (RuntimeException expected) {
        // Refused.
      }
    assertEquals(0, db.assigned("2026-01", "Food"));
  }

  /**
   * In a file without a header row, the first row is a transaction. If it can't be read it must be
   * reported like any other row, not silently left out.
   */
  @Test
  public void unreadableFirstRowOfHeaderlessFileIsReported() {
    List<List<String>> rows =
        Arrays.asList(
            Arrays.asList("01/05/2026", "Coffee", "4.5.0"),
            Arrays.asList("01/06/2026", "Tea", "-3.00"));
    CsvImport.Mapping m = new CsvImport.Mapping();
    m.date = 0;
    m.payee = 1;
    m.amount = 2;
    m.account = "Checking";
    CsvImport.Preview p = CsvImport.preview(rows, m, Collections.emptyList());
    assertTrue(p.headerLooksLikeData);
    assertEquals(1, p.entries.size());
    assertEquals(p.errors.toString(), 1, p.errors.size());
    assertTrue(p.errors.get(0), p.errors.get(0).startsWith("Row 1:"));
  }
}
