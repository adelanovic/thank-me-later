package com.thankmelater.app;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import com.thankmelater.app.Finance.Entry;
import java.time.YearMonth;
import java.util.*;
import org.json.*;

public final class BudgetDb extends SQLiteOpenHelper {
  private final Context context;

  public BudgetDb(Context context) {
    super(context, "pocket-budget.db", null, 9);
    this.context = context.getApplicationContext();
  }

  @Override
  public void onOpen(SQLiteDatabase db) {
    // Runs before anything reads the budget, so backups and snapshots taken first thing after
    // an upgrade already carry the savings selection.
    if (!db.isReadOnly()) moveLegacySavings(db);
  }

  /**
   * 0.15.0 and earlier kept which accounts are savings in app preferences. Move that choice into
   * the budget, once, unless the budget already has its own (for example from a restore), then
   * delete the old copy so it can never come back over a later choice or restore.
   */
  private void moveLegacySavings(SQLiteDatabase db) {
    SharedPreferences prefs = context.getSharedPreferences(CashFlowActivity.PREFS, 0);
    Set<String> legacy = prefs.getStringSet(CashFlowActivity.SAVINGS_KEY, null);
    if (legacy == null) return;
    boolean chosen;
    try (Cursor c =
        db.rawQuery("SELECT COUNT(*) FROM settings WHERE name=?", new String[] {SAVINGS_SETTING})) {
      chosen = c.moveToFirst() && c.getLong(0) > 0;
    }
    if (!chosen) {
      Set<String> kept = new TreeSet<>();
      try (Cursor c = db.rawQuery("SELECT name FROM accounts", null)) {
        while (c.moveToNext()) if (legacy.contains(c.getString(0))) kept.add(c.getString(0));
      }
      ContentValues v = new ContentValues();
      v.put("name", SAVINGS_SETTING);
      v.put("value", new JSONArray(new ArrayList<>(kept)).toString());
      db.insertWithOnConflict("settings", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }
    // Only after the budget has it: a crash in between just moves it again next time.
    prefs.edit().remove(CashFlowActivity.SAVINGS_KEY).commit();
  }

  @Override
  public void onConfigure(SQLiteDatabase db) {
    db.setForeignKeyConstraintsEnabled(true);
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE accounts(name TEXT PRIMARY KEY NOT NULL,kind TEXT NOT NULL DEFAULT"
            + " 'budget',subtype TEXT NOT NULL DEFAULT 'unspecified',position INTEGER NOT NULL DEFAULT"
            + " 0,envelope TEXT NOT NULL DEFAULT '')");
    db.execSQL(
        "CREATE TABLE categories(name TEXT PRIMARY KEY NOT NULL,grp TEXT NOT NULL DEFAULT '')");
    db.execSQL(
        "CREATE TABLE entries(id TEXT PRIMARY KEY NOT NULL,date TEXT NOT NULL,account TEXT NOT NULL"
            + " REFERENCES accounts(name),category TEXT REFERENCES categories(name),payee TEXT NOT"
            + " NULL,memo TEXT NOT NULL,amount INTEGER NOT NULL,cleared INTEGER NOT NULL,transfer"
            + " TEXT NOT NULL,split TEXT NOT NULL DEFAULT '')");
    db.execSQL("CREATE INDEX entries_date ON entries(date)");
    createRecurring(db);
    db.execSQL(
        "CREATE TABLE allocations(month TEXT NOT NULL,category TEXT NOT NULL REFERENCES"
            + " categories(name),amount INTEGER NOT NULL,PRIMARY KEY(month,category))");
    db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY,value TEXT NOT NULL)");
    db.execSQL("INSERT INTO settings VALUES('currency','USD')");
    WealthStore.createTables(db);
    for (String name :
        new String[] {"Housing", "Groceries", "Transport", "Bills", "Personal", "Savings"})
      addName(db, "categories", name);
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    if (oldVersion < 2) WealthStore.createTables(db);
    if (oldVersion < 3)
      db.execSQL("ALTER TABLE accounts ADD COLUMN kind TEXT NOT NULL DEFAULT 'budget'");
    if (oldVersion < 4)
      db.execSQL("ALTER TABLE accounts ADD COLUMN subtype TEXT NOT NULL DEFAULT 'unspecified'");
    if (oldVersion < 5) {
      db.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0");
      defaultAccountOrder(db);
    }
    if (oldVersion < 6) {
      db.execSQL("ALTER TABLE entries ADD COLUMN split TEXT NOT NULL DEFAULT ''");
      createRecurring(db);
    }
    if (oldVersion < 7) {
      db.execSQL("ALTER TABLE categories ADD COLUMN grp TEXT NOT NULL DEFAULT ''");
      splitGroupNames(db);
    }
    if (oldVersion < 8 && !hasColumn(db, "accounts", "envelope"))
      db.execSQL("ALTER TABLE accounts ADD COLUMN envelope TEXT NOT NULL DEFAULT ''");
    if (oldVersion < 9 && !hasColumn(db, "recurring", "base")) {
      db.execSQL("ALTER TABLE recurring ADD COLUMN base INTEGER NOT NULL DEFAULT 0");
      repairRecurringNumbers(db);
    }
  }

  private static void createRecurring(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE recurring(id TEXT PRIMARY KEY NOT NULL,account TEXT NOT NULL,category TEXT"
            + " NOT NULL DEFAULT '',payee TEXT NOT NULL,memo TEXT NOT NULL DEFAULT '',amount"
            + " INTEGER NOT NULL,every TEXT NOT NULL,start TEXT NOT NULL,posted INTEGER NOT NULL"
            + " DEFAULT 0,base INTEGER NOT NULL DEFAULT 0)");
  }

  /**
   * Before 0.15.1, editing a rule's date or interval restarted its numbering at zero, so later
   * occurrences reused numbers already taken and were silently skipped. Move each rule's numbering
   * past every transaction it has entered, so nothing from now on is skipped. Transactions already
   * entered are not touched.
   */
  private static void repairRecurringNumbers(SQLiteDatabase db) {
    Map<String, int[]> rules = new HashMap<>();
    try (Cursor c = db.rawQuery("SELECT id,posted,base FROM recurring", null)) {
      while (c.moveToNext()) rules.put(c.getString(0), new int[] {c.getInt(1), c.getInt(2)});
    }
    for (Map.Entry<String, int[]> rule : rules.entrySet()) {
      String prefix = rule.getKey() + "#";
      int highest = -1;
      try (Cursor c =
          db.rawQuery(
              "SELECT id FROM entries WHERE substr(id,1,?)=?",
              new String[] {Integer.toString(prefix.length()), prefix})) {
        while (c.moveToNext()) {
          try {
            highest =
                Math.max(highest, Integer.parseInt(c.getString(0).substring(prefix.length())));
          } catch (NumberFormatException notOurs) {
            // Not a number this rule gave out.
          }
        }
      }
      int posted = rule.getValue()[0], base = rule.getValue()[1];
      if (highest >= base + posted)
        db.execSQL(
            "UPDATE recurring SET base=? WHERE id=?",
            new Object[] {highest + 1 - posted, rule.getKey()});
    }
  }

  private static boolean hasColumn(SQLiteDatabase db, String table, String column) {
    try (Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
      while (c.moveToNext()) if (c.getString(1).equals(column)) return true;
    }
    return false;
  }

  /**
   * Earlier YNAB imports named categories "Group / Category". Turn those into a real group and a
   * plain name, unless the plain name is already taken.
   */
  private static void splitGroupNames(SQLiteDatabase db) {
    List<String> all = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT name FROM categories", null)) {
      while (c.moveToNext()) all.add(c.getString(0));
    }
    Set<String> taken = new HashSet<>();
    for (String name : all) taken.add(name.toLowerCase(Locale.ROOT));
    for (String old : all) {
      int cut = old.indexOf(" / ");
      if (cut < 0) continue;
      String group = plainName(old.substring(0, cut)), name = plainName(old.substring(cut + 3));
      if (name.isEmpty()) continue;
      if (!name.equalsIgnoreCase(old) && taken.add(name.toLowerCase(Locale.ROOT))) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        db.insertOrThrow("categories", null, v);
        for (String table : new String[] {"entries", "allocations", "recurring"})
          db.execSQL(
              "UPDATE " + table + " SET category=? WHERE category=?", new Object[] {name, old});
        db.delete("categories", "name=?", new String[] {old});
        taken.remove(old.toLowerCase(Locale.ROOT));
      } else name = old;
      db.execSQL("UPDATE categories SET grp=? WHERE name=?", new Object[] {group, name});
    }
  }

  /**
   * Removes emoji and decoration from an imported name ("🏠 Needs" becomes "Needs"). Returns the
   * trimmed original if nothing readable would be left.
   */
  public static String plainName(String name) {
    name = name == null ? "" : name.trim();
    StringBuilder b = new StringBuilder();
    name.codePoints()
        .forEach(
            cp -> {
              int type = Character.getType(cp);
              boolean decoration =
                  type == Character.OTHER_SYMBOL
                      || type == Character.MODIFIER_SYMBOL
                      || type == Character.FORMAT
                      || type == Character.PRIVATE_USE
                      || type == Character.SURROGATE
                      || (cp >= 0xFE00 && cp <= 0xFE0F)
                      || cp == 0x20E3
                      || (cp >= 0xE0020 && cp <= 0xE007F);
              b.appendCodePoint(decoration ? ' ' : cp);
            });
    String plain =
        b.toString()
            .replaceAll("\\s+", " ")
            .replaceAll("^[\\s\\-–—|:•·_=~*.,]+|[\\s\\-–—|:•·_=~*,]+$", "");
    return plain.isEmpty() ? name : plain;
  }

  /** Orders accounts by type, then name: the order used before custom ordering existed. */
  private static void defaultAccountOrder(SQLiteDatabase db) {
    List<String[]> accounts = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT name,subtype FROM accounts", null)) {
      while (c.moveToNext()) accounts.add(new String[] {c.getString(0), c.getString(1)});
    }
    accounts.sort(
        Comparator.comparing((String[] a) -> AccountTypes.IDS.indexOf(a[1]))
            .thenComparing(a -> a[0], String.CASE_INSENSITIVE_ORDER));
    for (int i = 0; i < accounts.size(); i++)
      db.execSQL(
          "UPDATE accounts SET position=? WHERE name=?", new Object[] {i, accounts.get(i)[0]});
  }

  private static void addName(SQLiteDatabase db, String table, String name) {
    ContentValues v = new ContentValues();
    v.put("name", name);
    if (table.equals("accounts"))
      try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(position),-1)+1 FROM accounts", null)) {
        c.moveToFirst();
        v.put("position", c.getLong(0));
      }
    db.insertOrThrow(table, null, v);
  }

  public List<String> names(String table) {
    if (!table.equals("accounts") && !table.equals("categories"))
      throw new IllegalArgumentException();
    List<String> names = new ArrayList<>();
    if (table.equals("accounts")) {
      // Custom order, kept together by type; types appear in the order of their first account.
      Map<String, List<String>> groups = new LinkedHashMap<>();
      try (Cursor c =
          getReadableDatabase()
              .rawQuery(
                  "SELECT name,subtype FROM accounts ORDER BY position,name COLLATE NOCASE",
                  null)) {
        while (c.moveToNext())
          groups.computeIfAbsent(c.getString(1), k -> new ArrayList<>()).add(c.getString(0));
      }
      for (List<String> group : groups.values()) names.addAll(group);
      return names;
    }
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT name FROM " + table + " ORDER BY name COLLATE NOCASE", null)) {
      while (c.moveToNext()) names.add(c.getString(0));
    }
    return names;
  }

  /** Trims a name and rejects blank or overlong names, matching what restore accepts. */
  public static String cleanName(String name) {
    name = name == null ? "" : name.trim();
    if (name.isEmpty() || name.length() > 100)
      throw new IllegalArgumentException("Account and category names must be 1 to 100 characters.");
    return name;
  }

  private Map<String, String> canonicalNames(String table) {
    Map<String, String> names = new HashMap<>();
    for (String name : names(table)) names.put(name.toLowerCase(Locale.ROOT), name);
    return names;
  }

  public void addName(String table, String name) {
    if (!table.equals("accounts") && !table.equals("categories"))
      throw new IllegalArgumentException();
    name = name.trim();
    if (name.isEmpty() || name.length() > 100)
      throw new IllegalArgumentException("Enter a name up to 100 characters.");
    for (String existing : names(table))
      if (existing.equalsIgnoreCase(name))
        throw new IllegalArgumentException("That name is already in use. Choose a different name.");
    addName(getWritableDatabase(), table, name);
  }

  public String currency() {
    try (Cursor c =
        getReadableDatabase().rawQuery("SELECT value FROM settings WHERE name='currency'", null)) {
      c.moveToFirst();
      return c.getString(0);
    }
  }

  static final int BACKUP_VERSION = 9;
  static final String SAVINGS_SETTING = "savings_accounts";

  /** Whether this budget has recorded which accounts are savings (even "none"). */
  public boolean savingsChosenHere() {
    return scalar("SELECT COUNT(*) FROM settings WHERE name=?", SAVINGS_SETTING) > 0;
  }

  /**
   * Accounts the owner chose as savings for Reports and Spending & saving, that still exist. Kept
   * in the budget itself so backups, snapshots and restores carry it. Never inferred from names.
   */
  public Set<String> savingsAccounts() {
    Set<String> result = new TreeSet<>();
    String stored;
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT value FROM settings WHERE name=?", new String[] {SAVINGS_SETTING})) {
      if (!c.moveToFirst()) return result;
      stored = c.getString(0);
    }
    try {
      JSONArray chosen = new JSONArray(stored);
      List<String> accounts = names("accounts");
      for (int i = 0; i < chosen.length(); i++)
        if (accounts.contains(chosen.getString(i))) result.add(chosen.getString(i));
    } catch (JSONException damaged) {
      // An unreadable selection counts as none chosen rather than a guess.
    }
    return result;
  }

  public void savingsAccounts(Set<String> accounts) {
    ContentValues v = new ContentValues();
    v.put("name", SAVINGS_SETTING);
    v.put("value", new JSONArray(new ArrayList<>(new TreeSet<>(accounts))).toString());
    getWritableDatabase()
        .insertWithOnConflict("settings", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  /** Rename without replacing transactions, assignments, IDs or transfer links. */
  public void rename(String table, String oldName, String newName) {
    if (!table.equals("accounts") && !table.equals("categories"))
      throw new IllegalArgumentException();
    newName = newName.trim();
    if (newName.isEmpty() || newName.length() > 100)
      throw new IllegalArgumentException("Enter a name up to 100 characters.");
    if (!names(table).contains(oldName))
      throw new IllegalArgumentException("That item no longer exists.");
    if (oldName.equals(newName)) return;
    for (String name : names(table))
      if (!name.equals(oldName) && name.equalsIgnoreCase(newName))
        throw new IllegalArgumentException("That name is already in use. Choose a different name.");
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      addName(sql, table, newName);
      if (table.equals("accounts")) {
        sql.execSQL(
            "UPDATE accounts SET position=(SELECT position FROM accounts WHERE name=?) WHERE"
                + " name=?",
            new Object[] {oldName, newName});
        accountKind(newName, accountKind(oldName));
        sql.execSQL(
            "UPDATE accounts SET envelope=(SELECT envelope FROM accounts WHERE name=?) WHERE"
                + " name=?",
            new Object[] {oldName, newName});
        accountSubtype(newName, accountSubtype(oldName));
        sql.execSQL(
            "UPDATE entries SET account=? WHERE account=?", new Object[] {newName, oldName});
        sql.execSQL(
            "UPDATE recurring SET account=? WHERE account=?", new Object[] {newName, oldName});
        sql.execSQL(
            "UPDATE entries SET payee=? WHERE transfer<>'' AND payee=?",
            new Object[] {"Transfer to " + newName, "Transfer to " + oldName});
        sql.execSQL(
            "UPDATE entries SET payee=? WHERE transfer<>'' AND payee=?",
            new Object[] {"Transfer from " + newName, "Transfer from " + oldName});
        Set<String> savings = savingsAccounts();
        if (savings.contains(oldName)) {
          savings.remove(oldName);
          savings.add(newName);
          savingsAccounts(savings);
        }
      } else {
        sql.execSQL(
            "UPDATE categories SET grp=(SELECT grp FROM categories WHERE name=?) WHERE name=?",
            new Object[] {oldName, newName});
        sql.execSQL(
            "UPDATE entries SET category=? WHERE category=?", new Object[] {newName, oldName});
        sql.execSQL(
            "UPDATE allocations SET category=? WHERE category=?", new Object[] {newName, oldName});
        sql.execSQL(
            "UPDATE recurring SET category=? WHERE category=?", new Object[] {newName, oldName});
        sql.execSQL(
            "UPDATE accounts SET envelope=? WHERE envelope=?", new Object[] {newName, oldName});
      }
      sql.delete(table, "name=?", new String[] {oldName});
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  /** Category name to group name; ungrouped categories map to "". */
  public Map<String, String> categoryGroups() {
    Map<String, String> groups = new LinkedHashMap<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT name,grp FROM categories ORDER BY name COLLATE NOCASE", null)) {
      while (c.moveToNext()) groups.put(c.getString(0), c.getString(1));
    }
    return groups;
  }

  /** Group names in display order: alphabetical, without the empty "no group". */
  public List<String> groupNames() {
    Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    for (String g : categoryGroups().values()) if (!g.isEmpty()) seen.add(g);
    return new ArrayList<>(seen);
  }

  /** Puts a category in a group; an empty group removes it from its group. */
  public void categoryGroup(String category, String group) {
    group = group == null ? "" : group.trim();
    if (group.length() > 100)
      throw new IllegalArgumentException("Enter a group name up to 100 characters.");
    // Reuse an existing group's spelling so "needs" joins "Needs".
    for (String g : groupNames()) if (g.equalsIgnoreCase(group)) group = g;
    if (!names("categories").contains(category))
      throw new IllegalArgumentException("That category no longer exists.");
    getWritableDatabase()
        .execSQL("UPDATE categories SET grp=? WHERE name=?", new Object[] {group, category});
  }

  /** Saves a new account order. {@code order} must list every account exactly once. */
  public void reorderAccounts(List<String> order) {
    if (order.size() != new HashSet<>(order).size()
        || !new HashSet<>(order).equals(new HashSet<>(names("accounts"))))
      throw new IllegalArgumentException("Accounts changed. Try reordering again.");
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      for (int i = 0; i < order.size(); i++)
        sql.execSQL("UPDATE accounts SET position=? WHERE name=?", new Object[] {i, order.get(i)});
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  public String accountKind(String name) {
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT kind FROM accounts WHERE name=?", new String[] {name})) {
      if (!c.moveToFirst()) throw new IllegalArgumentException("Unknown account");
      return c.getString(0);
    }
  }

  public void accountKind(String name, String kind) {
    if (!Arrays.asList("budget", "investment", "debt", "asset").contains(kind))
      throw new IllegalArgumentException("Invalid account type");
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      sql.execSQL("UPDATE accounts SET kind=? WHERE name=?", new Object[] {kind, name});
      // Only a payment from the budget into a tracked debt carries a category. Keep that true
      // when an account moves in or out of the budget, so backups and CSVs always load again.
      if (kind.equals("budget"))
        sql.execSQL(
            "UPDATE entries SET category=NULL WHERE amount<0 AND transfer<>'' AND transfer IN"
                + " (SELECT transfer FROM entries WHERE account=? AND amount>0 AND transfer<>'')",
            new Object[] {name});
      else
        sql.execSQL(
            "UPDATE entries SET category=NULL WHERE account=? AND transfer<>''",
            new Object[] {name});
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  /** Payoff envelope for a card or debt account, or "" if it has none. */
  public String envelope(String account) {
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT envelope FROM accounts WHERE name=?", new String[] {account})) {
      return c.moveToFirst() ? c.getString(0) : "";
    }
  }

  private static boolean openingBalance(String payee) {
    return payee.equalsIgnoreCase("Opening balance") || payee.equalsIgnoreCase("Starting Balance");
  }

  /**
   * Creates a payoff envelope for a credit card or debt: a category named after the account in the
   * "Credit Card Payments" or "Debt Payments" group. For a card in the budget, its opening debt
   * moves into the envelope, so the envelope shows what still needs covering instead of the debt
   * lowering Ready to assign. Returns the envelope's name.
   */
  public String addEnvelope(String account) {
    return addEnvelope(account, "");
  }

  /** Like {@link #addEnvelope(String)}, but {@code existing} (if not empty) becomes the envelope. */
  public String addEnvelope(String account, String existing) {
    if (!envelope(account).isEmpty())
      throw new IllegalArgumentException(account + " already has a payoff envelope.");
    boolean budget = accountKind(account).equals("budget");
    String name = existing;
    if (!existing.isEmpty()) {
      if (!names("categories").contains(existing))
        throw new IllegalArgumentException("That category no longer exists.");
      if (scalar("SELECT COUNT(*) FROM accounts WHERE envelope=?", existing) > 0)
        throw new IllegalArgumentException(existing + " is already another account's envelope.");
    } else {
      name = account;
      for (String c : names("categories"))
        if (c.equalsIgnoreCase(name)) name = account + " payment";
      for (String c : names("categories"))
        if (c.equalsIgnoreCase(name))
          throw new IllegalArgumentException("Rename the category " + c + " first.");
    }
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      if (existing.isEmpty()) addName(sql, "categories", cleanName(name));
      categoryGroup(name, budget ? "Credit Card Payments" : "Debt Payments");
      sql.execSQL("UPDATE accounts SET envelope=? WHERE name=?", new Object[] {name, account});
      if (budget)
        for (Entry e : entries())
          if (e.account.equals(account)
              && e.category.isEmpty()
              && e.transfer.isEmpty()
              && e.split.isEmpty()
              && e.amount < 0
              && openingBalance(e.payee)) {
            e.category = name;
            sql.execSQL("UPDATE entries SET category=? WHERE id=?", new Object[] {name, e.id});
          }
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
    return name;
  }

  /**
   * The category for the budget side of a transfer: a payment from the budget to a tracked debt
   * with an envelope is paid from that envelope. Payments between budget accounts stay neutral.
   */
  public String transferCategory(String from, String to) {
    return accountKind(from).equals("budget") && !accountKind(to).equals("budget")
        ? envelope(to)
        : "";
  }

  public void currency(String code) {
    Currency currency = Currency.getInstance(code);
    if (currency.getDefaultFractionDigits() != 2)
      throw new IllegalArgumentException("Choose a currency with two decimal places.");
    getWritableDatabase()
        .execSQL("UPDATE settings SET value=? WHERE name='currency'", new Object[] {code});
  }

  public String accountSubtype(String name) {
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT subtype FROM accounts WHERE name=?", new String[] {name})) {
      if (!c.moveToFirst()) throw new IllegalArgumentException("Unknown account");
      return c.getString(0);
    }
  }

  public void accountSubtype(String name, String type) {
    if (!AccountTypes.IDS.contains(type))
      throw new IllegalArgumentException("Invalid account type");
    getWritableDatabase()
        .execSQL("UPDATE accounts SET subtype=? WHERE name=?", new Object[] {type, name});
  }

  public List<Entry> entries() {
    List<Entry> list = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT"
                    + " id,date,account,COALESCE(category,''),payee,memo,amount,cleared,transfer,(SELECT"
                    + " kind FROM accounts WHERE name=entries.account),split FROM entries ORDER BY"
                    + " date DESC,rowid DESC",
                null)) {
      while (c.moveToNext()) {
        Entry e = new Entry();
        e.id = c.getString(0);
        e.date = c.getString(1);
        e.account = c.getString(2);
        e.category = c.getString(3);
        e.payee = c.getString(4);
        e.memo = c.getString(5);
        e.amount = c.getLong(6);
        e.cleared = c.getInt(7) == 1;
        e.transfer = c.getString(8);
        e.accountKind = c.getString(9);
        e.split = c.getString(10);
        list.add(e);
      }
    }
    return list;
  }

  private static boolean debtEnvelope(SQLiteDatabase db, Entry e) {
    if (e.amount >= 0) return false;
    try (Cursor c =
        db.rawQuery(
            "SELECT COUNT(*) FROM accounts WHERE envelope=? AND kind<>'budget'",
            new String[] {e.category})) {
      c.moveToFirst();
      return c.getLong(0) > 0;
    }
  }

  private void put(SQLiteDatabase db, Entry e) {
    Finance.date(e.date, "uuuu-MM-dd");
    Finance.cents(Finance.decimal(e.amount), false);
    if (e.id.trim().isEmpty() || e.account.trim().isEmpty() || e.payee.trim().isEmpty())
      throw new IllegalArgumentException("Account and payee are required.");
    // The one categorized transfer: a payment out of the budget into a tracked debt's envelope.
    if (!e.transfer.isEmpty() && !e.category.isEmpty() && !debtEnvelope(db, e))
      throw new IllegalArgumentException("Transfers cannot have a category.");
    if (!e.transfer.isEmpty() && !e.split.isEmpty())
      throw new IllegalArgumentException("Transfers cannot be split.");
    ContentValues v = new ContentValues();
    v.put("id", e.id);
    v.put("date", e.date);
    v.put("account", e.account);
    if (e.category.isEmpty()) v.putNull("category");
    else v.put("category", e.category);
    v.put("payee", e.payee);
    v.put("memo", e.memo);
    v.put("amount", e.amount);
    v.put("cleared", e.cleared ? 1 : 0);
    v.put("transfer", e.transfer);
    v.put("split", e.split);
    db.insertOrThrow("entries", null, v);
  }

  public void save(Entry e, boolean replace) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      if (replace) db.delete("entries", "id=?", new String[] {e.id});
      put(db, e);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  public void importEntries(List<Entry> entries, boolean createNames) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      // Match names ignoring case so an older CSV reuses a renamed account or category.
      Map<String, String> accounts = canonicalNames("accounts"),
          categories = canonicalNames("categories");
      for (Entry e : entries) {
        if (createNames) {
          if (e.category == null) e.category = "";
          e.account = cleanName(e.account);
          e.category = e.category == null ? "" : e.category.trim();
          if (!e.category.isEmpty()) e.category = cleanName(e.category);
          String account = accounts.get(e.account.toLowerCase(Locale.ROOT));
          if (account != null) e.account = account;
          else {
            addName(db, "accounts", e.account);
            accounts.put(e.account.toLowerCase(Locale.ROOT), e.account);
            accountKind(e.account, e.accountKind);
            accountSubtype(e.account, e.accountSubtype);
          }
          if (!e.category.isEmpty()) {
            String category = categories.get(e.category.toLowerCase(Locale.ROOT));
            if (category != null) e.category = category;
            else {
              addName(db, "categories", e.category);
              categories.put(e.category.toLowerCase(Locale.ROOT), e.category);
            }
          }
        }
      }
      if (createNames) linkEnvelopes(db, entries);
      for (Entry e : entries) put(db, e);
      List<Entry> all = entries();
      validateTransfers(all);
      validateSplits(all);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  /**
   * A master CSV keeps a loan payment's envelope category but not which account owns the
   * envelope. Restore that link from the payment itself: the category becomes the envelope of the
   * tracked debt it paid, when that debt has none yet.
   */
  private void linkEnvelopes(SQLiteDatabase db, List<Entry> entries) {
    Map<String, List<Entry>> pairs = new HashMap<>();
    for (Entry e : entries)
      if (!e.transfer.isEmpty()) pairs.computeIfAbsent(e.transfer, k -> new ArrayList<>()).add(e);
    for (List<Entry> pair : pairs.values()) {
      if (pair.size() != 2) continue;
      Entry out = pair.get(0).amount < 0 ? pair.get(0) : pair.get(1);
      Entry in = out == pair.get(0) ? pair.get(1) : pair.get(0);
      if (out.category.isEmpty() || in.amount <= 0 || debtEnvelope(db, out)) continue;
      if (accountKind(out.account).equals("budget")
          && !accountKind(in.account).equals("budget")
          && envelope(in.account).isEmpty()
          && scalar("SELECT COUNT(*) FROM accounts WHERE envelope=?", out.category) == 0)
        db.execSQL(
            "UPDATE accounts SET envelope=? WHERE name=?", new Object[] {out.category, in.account});
    }
  }

  /** Deletes a transaction, both sides of a transfer, or every part of a split. */
  public void delete(Entry e) {
    String where = !e.transfer.isEmpty() ? "transfer=?" : !e.split.isEmpty() ? "split=?" : "id=?";
    String key = !e.transfer.isEmpty() ? e.transfer : !e.split.isEmpty() ? e.split : e.id;
    getWritableDatabase().delete("entries", where, new String[] {key});
  }

  /** The parts of a split, in the order they were entered. */
  public List<Entry> splitParts(String split) {
    List<Entry> parts = new ArrayList<>();
    for (Entry e : entries()) if (!split.isEmpty() && e.split.equals(split)) parts.add(0, e);
    return parts;
  }

  /**
   * Saves a split transaction in one step. {@code replaceId} is an ordinary transaction being
   * turned into a split, and {@code parts[0].split} names an existing split being edited; both are
   * replaced.
   */
  public void saveSplit(String replaceId, List<Entry> parts) {
    if (parts.size() < 2)
      throw new IllegalArgumentException("A split needs at least two categories.");
    String split = parts.get(0).split.isEmpty() ? UUID.randomUUID().toString() : parts.get(0).split;
    Entry first = parts.get(0);
    for (Entry p : parts) {
      if (!p.account.equals(first.account)
          || !p.date.equals(first.date)
          || !p.payee.equals(first.payee))
        throw new IllegalArgumentException("Every part of a split shares its account and date.");
      if (p.amount == 0) throw new IllegalArgumentException("Every line needs an amount.");
    }
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      sql.delete("entries", "split=?", new String[] {split});
      if (replaceId != null) sql.delete("entries", "id=?", new String[] {replaceId});
      for (int i = 0; i < parts.size(); i++) {
        Entry p = parts.get(i);
        p.split = split;
        p.transfer = "";
        put(sql, p);
      }
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  /**
   * Transactions as a bank sees them: the parts of each split are merged into one row, so
   * importing the same bank statement again still finds the duplicate.
   */
  public List<Entry> bankView() {
    List<Entry> result = new ArrayList<>();
    Map<String, Entry> merged = new HashMap<>();
    for (Entry e : entries()) {
      if (e.split.isEmpty()) {
        result.add(e);
        continue;
      }
      Entry whole = merged.get(e.split);
      if (whole == null) {
        whole = new Entry();
        whole.id = "split:" + e.split;
        whole.account = e.account;
        whole.date = e.date;
        whole.payee = e.payee;
        whole.split = e.split;
        merged.put(e.split, whole);
        result.add(whole);
      }
      whole.amount += e.amount;
    }
    return result;
  }

  public void editTransfer(String transferId, String from, String to, String date, long amount) {
    if (transferId.isEmpty() || from.equals(to) || amount <= 0)
      throw new IllegalArgumentException("Choose different accounts and a positive amount.");
    Finance.date(date, "uuuu-MM-dd");
    Finance.cents(Finance.decimal(amount), false);
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      List<Entry> pair = new ArrayList<>();
      for (Entry e : entries()) if (e.transfer.equals(transferId)) pair.add(e);
      if (pair.size() != 2) throw new IllegalArgumentException("This transfer no longer exists.");
      for (Entry e : pair) {
        boolean outgoing = e.amount < 0;
        e.account = outgoing ? from : to;
        e.amount = outgoing ? -amount : amount;
        e.date = date;
        e.payee = outgoing ? "Transfer to " + to : "Transfer from " + from;
        e.category = outgoing ? transferCategory(from, to) : "";
      }
      sql.delete("entries", "transfer=?", new String[] {transferId});
      for (Entry e : pair) put(sql, e);
      validateTransfers(entries());
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  public void cleared(Entry e) {
    getWritableDatabase()
        .execSQL(
            e.split.isEmpty()
                ? "UPDATE entries SET cleared=? WHERE id=?"
                : "UPDATE entries SET cleared=? WHERE split=?",
            new Object[] {e.cleared ? 0 : 1, e.split.isEmpty() ? e.id : e.split});
  }

  // ───────────── Recurring transactions ─────────────

  public List<Recurring> recurring() {
    List<Recurring> list = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT id,account,category,payee,memo,amount,every,start,posted,base FROM"
                    + " recurring",
                null)) {
      while (c.moveToNext()) {
        Recurring r = new Recurring();
        r.id = c.getString(0);
        r.account = c.getString(1);
        r.category = c.getString(2);
        r.payee = c.getString(3);
        r.memo = c.getString(4);
        r.amount = c.getLong(5);
        r.every = c.getString(6);
        r.start = c.getString(7);
        r.posted = c.getInt(8);
        r.base = c.getInt(9);
        list.add(r);
      }
    }
    list.sort(
        Comparator.comparing(Recurring::next).thenComparing(r -> r.payee.toLowerCase(Locale.ROOT)));
    return list;
  }

  public void saveRecurring(Recurring r) {
    r.validate();
    if (!names("accounts").contains(r.account))
      throw new IllegalArgumentException("Choose an existing account.");
    if (!r.category.isEmpty() && !names("categories").contains(r.category))
      throw new IllegalArgumentException("Choose an existing category.");
    ContentValues v = new ContentValues();
    v.put("id", r.id);
    v.put("account", r.account);
    v.put("category", r.category);
    v.put("payee", r.payee.trim());
    v.put("memo", r.memo);
    v.put("amount", r.amount);
    v.put("every", r.every);
    v.put("start", r.start);
    v.put("posted", r.posted);
    v.put("base", r.base);
    getWritableDatabase()
        .insertWithOnConflict("recurring", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  public void deleteRecurring(String id) {
    getWritableDatabase().delete("recurring", "id=?", new String[] {id});
  }

  /** Moves a rule past its next date without entering anything. */
  public void skipRecurring(Recurring r) {
    r.posted++;
    saveRecurring(r);
  }

  /**
   * Enters every occurrence dated on or before {@code today} as an uncleared transaction and
   * returns how many were entered. Safe to call repeatedly; each occurrence is entered once.
   */
  public int postDueRecurring(String today) {
    java.time.LocalDate limit = java.time.LocalDate.parse(today);
    int count = 0;
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      Set<String> categories = new HashSet<>(names("categories"));
      for (Recurring r : recurring()) {
        int added = 0;
        while (!r.next().isAfter(limit) && added < Recurring.MAX_CATCH_UP) {
          Entry e = new Entry();
          e.id = r.nextEntryId();
          e.date = r.next().toString();
          e.account = r.account;
          e.category = categories.contains(r.category) ? r.category : "";
          e.payee = r.payee;
          e.memo = r.memo;
          e.amount = r.amount;
          if (scalar("SELECT COUNT(*) FROM entries WHERE id=?", e.id) == 0) {
            put(sql, e);
            count++;
          }
          r.posted++;
          added++;
        }
        if (added > 0)
          sql.execSQL(
              "UPDATE recurring SET posted=? WHERE id=?", new Object[] {r.posted, r.id});
      }
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
    return count;
  }

  public void allocate(String month, String category, long amount) {
    // Months are compared as text, so only four-digit years sort correctly.
    if (!month.matches("\\d{4}-\\d{2}")) throw new IllegalArgumentException("Invalid month.");
    YearMonth.parse(month);
    ContentValues v = new ContentValues();
    v.put("month", month);
    v.put("category", category);
    v.put("amount", amount);
    getWritableDatabase()
        .insertWithOnConflict("allocations", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  /** Moves assigned money from one category to another in a single step. */
  public void moveMoney(String month, String from, String to, long amount) {
    if (from.equals(to) || amount <= 0)
      throw new IllegalArgumentException("Choose two different categories and a positive amount.");
    Finance.cents(Finance.decimal(amount), false);
    SQLiteDatabase sql = getWritableDatabase();
    sql.beginTransaction();
    try {
      allocate(month, from, Math.subtractExact(assigned(month, from), amount));
      allocate(month, to, Math.addExact(assigned(month, to), amount));
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  /** Lower-cased payee to the category it was most recently given. */
  public Map<String, String> payeeCategories() {
    Map<String, String> result = new HashMap<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT payee,category FROM entries WHERE transfer='' AND split='' AND"
                    + " category<>''"
                    + " AND category IS NOT NULL ORDER BY date,rowid",
                null)) {
      while (c.moveToNext())
        result.put(c.getString(0).trim().toLowerCase(Locale.ROOT), c.getString(1));
    }
    return result;
  }

  /** Distinct payees, most recently used first, excluding transfers. */
  public List<String> payees() {
    List<String> result = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT payee FROM entries WHERE transfer='' GROUP BY payee COLLATE NOCASE"
                    + " ORDER BY MAX(date) DESC LIMIT 500",
                null)) {
      while (c.moveToNext()) result.add(c.getString(0));
    }
    return result;
  }

  /** Reconciliation balances include transactions through {@code today}, not future-dated ones. */
  public long clearedBalance(String account, String today) {
    return scalar(
        "SELECT COALESCE(SUM(amount),0) FROM entries WHERE account=? AND cleared=1 AND date<=?",
        account,
        today);
  }

  public long balance(String account, String today) {
    return scalar(
        "SELECT COALESCE(SUM(amount),0) FROM entries WHERE account=? AND date<=?", account, today);
  }

  public void clearAll(String account, String today) {
    getWritableDatabase()
        .execSQL(
            "UPDATE entries SET cleared=1 WHERE account=? AND cleared=0 AND date<=?",
            new Object[] {account, today});
  }

  public long scalar(String sql, String... args) {
    try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
      return c.moveToFirst() ? c.getLong(0) : 0;
    }
  }

  public long assigned(String month, String category) {
    return scalar(
        "SELECT COALESCE(SUM(amount),0) FROM allocations WHERE month=? AND category=?",
        month,
        category);
  }

  public long available(String month, String category) {
    return scalar(
            "SELECT COALESCE(SUM(amount),0) FROM allocations WHERE month<=? AND category=?",
            month,
            category)
        + scalar(
            "SELECT COALESCE(SUM(amount),0) FROM entries WHERE date<=? AND category=? AND account"
                + " IN (SELECT name FROM accounts WHERE kind='budget')",
            YearMonth.parse(month).atEndOfMonth().toString(),
            category);
  }

  public long activity(String month, String category) {
    return scalar(
        "SELECT COALESCE(SUM(amount),0) FROM entries WHERE substr(date,1,7)=? AND category=? AND"
            + " account IN (SELECT name FROM accounts WHERE kind='budget')",
        month,
        category);
  }

  public long total(String through) {
    return scalar("SELECT COALESCE(SUM(amount),0) FROM entries WHERE date<=?", through);
  }

  public long ready(String month) {
    long total =
        scalar(
            "SELECT COALESCE(SUM(amount),0) FROM entries WHERE date<=? AND account IN (SELECT name"
                + " FROM accounts WHERE kind='budget')",
            YearMonth.parse(month).atEndOfMonth().toString());
    for (String category : names("categories")) total -= available(month, category);
    return total;
  }

  public String masterCsv() {
    StringBuilder out = new StringBuilder(CsvImport.MASTER_HEADER + "\r\n");
    for (Entry e : entries()) {
      out.append(Finance.csvCell(e.id))
          .append(',')
          .append(e.date)
          .append(',')
          .append(Finance.csvCell(e.account))
          .append(',')
          .append(Finance.csvCell(e.category))
          .append(',')
          .append(Finance.csvCell(e.payee))
          .append(',')
          .append(Finance.csvCell(e.memo))
          .append(',')
          .append(Finance.decimal(e.amount))
          .append(',')
          .append(e.cleared)
          .append(',')
          .append(Finance.csvCell(e.transfer))
          .append(',')
          .append(accountKind(e.account))
          .append(',')
          .append(accountSubtype(e.account))
          .append(',')
          .append(Finance.csvCell(e.split))
          .append("\r\n");
    }
    return out.toString();
  }

  public String backup() throws JSONException {
    JSONObject root = new JSONObject();
    // The format tag predates the rename and stays, so every backup ever saved still restores.
    root.put("format", "pocket-budget");
    root.put("version", BACKUP_VERSION);
    root.put("currency", currency());
    root.put("accounts", new JSONArray(names("accounts")));
    JSONObject accountKinds = new JSONObject();
    for (String account : names("accounts")) accountKinds.put(account, accountKind(account));
    root.put("account_kinds", accountKinds);
    JSONObject subtypes = new JSONObject();
    for (String account : names("accounts")) subtypes.put(account, accountSubtype(account));
    root.put("account_subtypes", subtypes);
    JSONObject envelopes = new JSONObject();
    for (String account : names("accounts"))
      if (!envelope(account).isEmpty()) envelopes.put(account, envelope(account));
    root.put("account_envelopes", envelopes);
    root.put("categories", new JSONArray(names("categories")));
    JSONObject groups = new JSONObject();
    for (Map.Entry<String, String> g : categoryGroups().entrySet())
      if (!g.getValue().isEmpty()) groups.put(g.getKey(), g.getValue());
    root.put("category_groups", groups);
    JSONArray rows = new JSONArray();
    for (Entry e : entries()) {
      JSONObject r = new JSONObject();
      r.put("id", e.id);
      r.put("date", e.date);
      r.put("account", e.account);
      r.put("category", e.category);
      r.put("payee", e.payee);
      r.put("memo", e.memo);
      r.put("amount", e.amount);
      r.put("cleared", e.cleared);
      r.put("transfer", e.transfer);
      r.put("split", e.split);
      rows.put(r);
    }
    root.put("entries", rows);
    JSONArray allocations = new JSONArray();
    try (Cursor c =
        getReadableDatabase().rawQuery("SELECT month,category,amount FROM allocations", null)) {
      while (c.moveToNext()) {
        JSONObject r = new JSONObject();
        r.put("month", c.getString(0));
        r.put("category", c.getString(1));
        r.put("amount", c.getLong(2));
        allocations.put(r);
      }
    }
    root.put("allocations", allocations);
    JSONArray repeating = new JSONArray();
    for (Recurring rule : recurring()) {
      JSONObject r = new JSONObject();
      r.put("id", rule.id);
      r.put("account", rule.account);
      r.put("category", rule.category);
      r.put("payee", rule.payee);
      r.put("memo", rule.memo);
      r.put("amount", rule.amount);
      r.put("every", rule.every);
      r.put("start", rule.start);
      r.put("posted", rule.posted);
      r.put("base", rule.base);
      repeating.put(r);
    }
    root.put("recurring", repeating);
    root.put("savings_accounts", new JSONArray(new ArrayList<>(savingsAccounts())));
    new WealthStore(this).writeBackup(root);
    return root.toString(2);
  }

  /**
   * Replaces everything with the backup, or changes nothing if it is invalid. Returns whether the
   * backup said which accounts are savings (backups before 0.15.1 did not).
   */
  public boolean restore(String json) throws JSONException {
    JSONObject root = new JSONObject(json);
    if (!root.getString("format").equals("pocket-budget")
        || root.getInt("version") < 1
        || root.getInt("version") > BACKUP_VERSION)
      throw new IllegalArgumentException("Unsupported backup format.");
    boolean savingsRecorded = root.getInt("version") >= 9;
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.delete("wealth_values", null, null);
      db.delete("wealth_items", null, null);
      db.delete("entries", null, null);
      db.delete("recurring", null, null);
      db.delete("allocations", null, null);
      db.delete("accounts", null, null);
      db.delete("categories", null, null);
      for (String table : new String[] {"accounts", "categories"}) {
        JSONArray names = root.getJSONArray(table);
        for (int i = 0; i < names.length(); i++) addName(table, names.getString(i));
      }
      currency(root.getString("currency"));
      JSONObject groups = root.optJSONObject("category_groups");
      if (groups != null)
        for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
          String category = it.next();
          categoryGroup(category, groups.getString(category));
        }
      JSONObject envelopes = root.optJSONObject("account_envelopes");
      if (envelopes != null)
        for (Iterator<String> it = envelopes.keys(); it.hasNext(); ) {
          String account = it.next(), envelope = envelopes.getString(account);
          if (!names("accounts").contains(account) || !names("categories").contains(envelope))
            throw new IllegalArgumentException("Backup links an envelope that doesn't exist.");
          db.execSQL(
              "UPDATE accounts SET envelope=? WHERE name=?", new Object[] {envelope, account});
        }
      if (root.getInt("version") >= 3)
        for (String account : names("accounts"))
          accountKind(account, root.getJSONObject("account_kinds").getString(account));
      JSONArray rows = root.getJSONArray("entries");
      if (root.getInt("version") >= 4)
        for (String account : names("accounts"))
          accountSubtype(account, root.getJSONObject("account_subtypes").getString(account));
      List<Entry> restored = new ArrayList<>();
      // Backups list newest first; insert oldest first so same-day order and split lines keep
      // their original order.
      for (int i = rows.length() - 1; i >= 0; i--) {
        JSONObject r = rows.getJSONObject(i);
        Entry e = new Entry();
        e.id = r.getString("id");
        e.date = r.getString("date");
        e.account = r.getString("account");
        e.category = r.getString("category");
        e.payee = r.getString("payee");
        e.memo = r.getString("memo");
        e.amount = integer(r, "amount");
        e.cleared = r.getBoolean("cleared");
        e.transfer = r.getString("transfer");
        e.split = r.optString("split", "");
        // A backup from 0.14.0–0.14.2 can hold a payment category that no longer applies (its
        // debt moved into the budget). Drop just that category rather than refuse the backup.
        if (!e.transfer.isEmpty()
            && !e.category.isEmpty()
            && !debtEnvelope(db, e)
            && names("categories").contains(e.category)) e.category = "";
        put(db, e);
        restored.add(e);
      }
      validateTransfers(restored);
      validateSplits(restored);
      JSONArray repeating = root.optJSONArray("recurring");
      if (repeating != null)
        for (int i = 0; i < repeating.length(); i++) {
          JSONObject r = repeating.getJSONObject(i);
          Recurring rule = new Recurring();
          rule.id = r.getString("id");
          rule.account = r.getString("account");
          rule.category = r.getString("category");
          rule.payee = r.getString("payee");
          rule.memo = r.getString("memo");
          rule.amount = integer(r, "amount");
          rule.every = r.getString("every");
          rule.start = r.getString("start");
          rule.posted = count(r, "posted");
          rule.base = r.has("base") ? count(r, "base") : 0;
          saveRecurring(rule);
        }
      // Older backups can hold rules whose numbering an edit restarted; see onUpgrade.
      if (root.getInt("version") < 9) repairRecurringNumbers(db);
      // Which accounts are savings belongs to the budget. Older backups didn't record it, so
      // clear it rather than keep a selection that may belong to a different budget. Newer ones
      // always record it: a missing or damaged selection is refused, not read as "none".
      Set<String> chosen = new TreeSet<>();
      if (savingsRecorded) {
        Object listed = root.opt(SAVINGS_SETTING);
        if (!(listed instanceof JSONArray))
          throw new IllegalArgumentException(
              "Backup is damaged: it doesn't say which accounts are savings.");
        JSONArray savings = (JSONArray) listed;
        List<String> accounts = names("accounts");
        for (int i = 0; i < savings.length(); i++) {
          if (!(savings.get(i) instanceof String))
            throw new IllegalArgumentException("Backup is damaged: a savings account isn't a name.");
          String account = savings.getString(i);
          if (!accounts.contains(account))
            throw new IllegalArgumentException(
                "Backup chooses a savings account that doesn't exist.");
          chosen.add(account);
        }
      }
      savingsAccounts(chosen);
      JSONArray allocations = root.getJSONArray("allocations");
      Set<String> seen = new HashSet<>();
      for (int i = 0; i < allocations.length(); i++) {
        JSONObject a = allocations.getJSONObject(i);
        String month = a.getString("month"), category = a.getString("category");
        if (!seen.add(month + "/" + category))
          throw new IllegalArgumentException("Duplicate allocation in backup.");
        long amount = integer(a, "amount");
        Finance.cents(Finance.decimal(amount), false);
        allocate(month, category, amount);
      }
      if (root.getInt("version") >= 2) new WealthStore(this).readBackup(root);
      // Version 5 backups list accounts in the saved order; older ones were alphabetical.
      if (root.getInt("version") < 5) defaultAccountOrder(db);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    // The restored budget decides; an old copy in preferences must never override it.
    context
        .getSharedPreferences(CashFlowActivity.PREFS, 0)
        .edit()
        .remove(CashFlowActivity.SAVINGS_KEY)
        .commit();
    return savingsRecorded;
  }

  private static long integer(JSONObject object, String key) throws JSONException {
    Object value = object.get(key);
    if (!(value instanceof Integer) && !(value instanceof Long))
      throw new IllegalArgumentException("Backup amounts must be integer cents.");
    return ((Number) value).longValue();
  }

  private static int count(JSONObject object, String key) throws JSONException {
    long value = integer(object, key);
    if (value < 0 || value > Integer.MAX_VALUE)
      throw new IllegalArgumentException("Backup has an invalid repeat count.");
    return (int) value;
  }

  /** Every split has at least two parts on one account and date. */
  public static void validateSplits(List<Entry> entries) {
    Map<String, List<Entry>> groups = new HashMap<>();
    for (Entry e : entries)
      if (!e.split.isEmpty()) groups.computeIfAbsent(e.split, k -> new ArrayList<>()).add(e);
    for (List<Entry> parts : groups.values()) {
      Entry first = parts.get(0);
      for (Entry p : parts)
        if (parts.size() < 2
            || !p.transfer.isEmpty()
            || !p.account.equals(first.account)
            || !p.date.equals(first.date))
          throw new IllegalArgumentException(
              "A split needs two or more parts in the same account on the same date.");
    }
  }

  public static void validateTransfers(List<Entry> entries) {
    Map<String, List<Entry>> groups = new HashMap<>();
    for (Entry e : entries)
      if (!e.transfer.isEmpty()) groups.computeIfAbsent(e.transfer, k -> new ArrayList<>()).add(e);
    for (List<Entry> pair : groups.values())
      if (pair.size() != 2
          || pair.get(0).amount + pair.get(1).amount != 0
          || pair.get(0).account.equals(pair.get(1).account)
          || !pair.get(0).date.equals(pair.get(1).date))
        throw new IllegalArgumentException(
            "A transfer needs two opposite entries in different accounts on the same date.");
  }
}
