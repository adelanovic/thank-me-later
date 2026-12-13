package com.thankmelater.app;

import com.thankmelater.app.Finance.Entry;
import java.io.*;
import java.nio.charset.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.zip.*;

/** Offline YNAB CSV/TSV migration. Nothing is written until commit(). */
public final class YnabImport {
  private static final int MAX_FILE = 8 * 1024 * 1024, MAX_ARCHIVE = 32 * 1024 * 1024;

  public static final class Sources {
    public List<List<String>> register, plan;

    public void add(InputStream input) throws IOException {
      byte[] raw = readLimited(input, MAX_ARCHIVE);
      if (raw.length >= 4 && raw[0] == 'P' && raw[1] == 'K') {
        int total = 0, count = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw))) {
          ZipEntry entry;
          while ((entry = zip.getNextEntry()) != null) {
            if (++count > 30) throw new IOException("Too many files in export ZIP.");
            byte[] bytes = readLimited(zip, MAX_FILE);
            total += bytes.length;
            if (total > MAX_ARCHIVE) throw new IOException("Expanded export is too large.");
            String name = entry.getName().toLowerCase(Locale.ROOT);
            if (!entry.isDirectory() && (name.endsWith(".csv") || name.endsWith(".tsv")))
              addText(decode(bytes));
            zip.closeEntry();
          }
        }
      } else {
        if (raw.length > MAX_FILE) throw new IOException("CSV must be under 8 MB.");
        addText(decode(raw));
      }
    }

    public void addText(String text) {
      List<List<String>> rows = Finance.parseCsv(text, Finance.delimiter(text));
      if (rows.isEmpty()) return;
      List<String> header = rows.get(0);
      if (index(header, "Account") >= 0
          && index(header, "Date") >= 0
          && index(header, "Inflow") >= 0
          && index(header, "Outflow") >= 0) {
        if (register != null)
          throw new IllegalArgumentException("Select only one YNAB register export.");
        register = rows;
      } else if (index(header, "Month") >= 0 && index(header, "Assigned", "Budgeted") >= 0) {
        if (plan != null) throw new IllegalArgumentException("Select only one YNAB plan export.");
        plan = rows;
      } else
        throw new IllegalArgumentException(
            "This is not a recognized YNAB Register or Plan/Budget export.");
    }

    public Set<String> accounts() {
      Set<String> result = new TreeSet<>();
      if (register != null) {
        int at = index(register.get(0), "Account");
        for (int i = 1; i < register.size(); i++)
          if (at < register.get(i).size()) result.add(register.get(i).get(at).trim());
      }
      return result;
    }
  }

  private static byte[] readLimited(InputStream in, int max) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] bytes = new byte[8192];
    int n;
    while ((n = in.read(bytes)) != -1) {
      if (out.size() + n > max) throw new IOException("Export exceeds the safe file size limit.");
      out.write(bytes, 0, n);
    }
    return out.toByteArray();
  }

  static String decode(byte[] bytes) throws IOException {
    Charset encoding =
        bytes.length > 1
                && ((bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe)
                    || (bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff))
            ? StandardCharsets.UTF_16
            : StandardCharsets.UTF_8;
    try {
      String text =
          encoding
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .decode(java.nio.ByteBuffer.wrap(bytes))
              .toString();
      // A UTF-8 byte-order mark (added by some editors) would break JSON backups.
      return text.startsWith("\uFEFF") ? text.substring(1) : text;
    } catch (CharacterCodingException ex) {
      return new String(bytes, Charset.forName("windows-1252"));
    }
  }

  private static int index(List<String> header, String... names) {
    return CsvImport.guess(header, names);
  }

  private static String cell(List<String> header, List<String> row, String... names) {
    int i = index(header, names);
    return i < 0 ? "" : row.get(i).trim();
  }

  private static boolean income(String group, String category) {
    String s = (group + " " + category).toLowerCase(Locale.ROOT);
    return s.contains("ready to assign")
        || s.contains("to be budgeted")
        || group.equalsIgnoreCase("Income")
        || group.equalsIgnoreCase("Inflow");
  }

  private static boolean card(String group) {
    return group.equalsIgnoreCase("Credit Card Payments");
  }

  /**
   * The category's plain name. Its YNAB group goes in {@code groups}. When two groups share a
   * category name, the later one becomes "Name (Group)" so they stay separate envelopes.
   */
  private static String category(
      List<String> header, List<String> row, Map<String, String> groups) {
    String group = cell(header, row, "Category Group", "Master Category"),
        cat = cell(header, row, "Category", "Sub Category");
    if (income(group, cat)
        || card(group)
        || cat.equalsIgnoreCase("Uncategorized")
        || cat.equalsIgnoreCase("Unassigned")) return "";
    if (cat.equalsIgnoreCase("Split") || cat.equalsIgnoreCase("(Split)"))
      throw new IllegalArgumentException(
          "Split summary row detected; use an export with individual split lines.");
    if (cat.isEmpty()) return "";
    String name = BudgetDb.plainName(cat), plainGroup = BudgetDb.plainName(group);
    for (int pass = 0; pass < 2; pass++) {
      String known = null;
      for (Map.Entry<String, String> g : groups.entrySet())
        if (g.getKey().equalsIgnoreCase(name)) known = g.getValue();
      if (known == null) {
        groups.put(name, plainGroup);
        return name;
      }
      if (known.equalsIgnoreCase(plainGroup)) return keyFor(groups, name);
      name = name + " (" + plainGroup + ")";
    }
    groups.put(name, plainGroup);
    return name;
  }

  private static String keyFor(Map<String, String> groups, String name) {
    for (String key : groups.keySet()) if (key.equalsIgnoreCase(name)) return key;
    return name;
  }

  private static long amount(String text, boolean comma) {
    if (text.trim().isEmpty()) return 0;
    return Finance.cents(text.replaceAll("(?i)\\b(USD|EUR|GBP|CAD|AUD|NZD)\\b", "").trim(), comma);
  }

  private static String date(String text, String pattern) {
    return Finance.date(text, text.matches("\\d{4}-\\d{2}-\\d{2}") ? "uuuu-MM-dd" : pattern);
  }

  private static String month(String raw) {
    for (String pattern : new String[] {"uuuu-MM", "MMM uuuu", "MMMM uuuu", "M/uuuu", "uuuu-MM-dd"})
      try {
        return YearMonth.parse(raw, DateTimeFormatter.ofPattern(pattern, Locale.US)).toString();
      } catch (RuntimeException ignored) {
      }
    throw new IllegalArgumentException("Unrecognized budget month: " + raw);
  }

  public static final class Allocation {
    public String month, category;
    public long amount;
    /** Set for a Credit Card Payments row: the card whose payoff envelope receives it. */
    public String card;

    public Allocation(String month, String category, long amount) {
      this.month = month;
      this.category = category;
      this.amount = amount;
    }
  }

  public static final class Preview {
    public final List<Entry> entries = new ArrayList<>();
    public final List<Allocation> allocations = new ArrayList<>();
    public final List<String> errors = new ArrayList<>(), warnings = new ArrayList<>();
    public final Map<String, String> accountKinds = new LinkedHashMap<>();
    public final Map<String, Long> balances = new LinkedHashMap<>();
    public final Set<String> categories = new TreeSet<>();
    /** Category name to its YNAB group, emoji removed. */
    public final Map<String, String> categoryGroups = new LinkedHashMap<>();
    /** Credit cards in the budget; each gets a payoff envelope. */
    public final Set<String> cards = new LinkedHashSet<>();
    public int transferPairs;
  }

  public static Preview preview(
      Sources source,
      String datePattern,
      boolean decimalComma,
      Map<String, String> kinds,
      boolean assignments) {
    if (source.register == null)
      throw new IllegalArgumentException(
          "Include the YNAB Register CSV/TSV (or the complete export ZIP).");
    if (source.register.size() > 50001)
      throw new IllegalArgumentException("Migration supports up to 50,000 register rows.");
    Preview p = new Preview();
    for (Map.Entry<String, String> k : kinds.entrySet()) {
      String v = String.valueOf(k.getValue());
      p.accountKinds.put(k.getKey(), v.contains("/") ? v.substring(0, v.indexOf('/')) : v);
    }
    List<String> h = source.register.get(0);
    Map<Entry, String> transferTo = new LinkedHashMap<>();
    for (String required : new String[] {"Date", "Account", "Payee", "Outflow", "Inflow"})
      if (index(h, required) < 0)
        throw new IllegalArgumentException("Missing YNAB column: " + required);
    if (index(h, "Category", "Sub Category") < 0)
      throw new IllegalArgumentException("The register must include a Category column.");
    for (int i = 1; i < source.register.size(); i++)
      try {
        List<String> r = source.register.get(i);
        if (r.size() != h.size())
          throw new IllegalArgumentException("Column count differs from header.");
        String account = cell(h, r, "Account");
        if (account.isEmpty()) throw new IllegalArgumentException("Missing account name.");
        // A choice is "kind" or "kind/subtype", e.g. "budget/credit_card" or "debt/mortgage".
        String choice = String.valueOf(kinds.get(account));
        String kind = choice.contains("/") ? choice.substring(0, choice.indexOf('/')) : choice;
        String subtype =
            choice.contains("/") ? choice.substring(choice.indexOf('/') + 1) : "unspecified";
        if (!Arrays.asList("budget", "investment", "debt", "asset").contains(kind)
            || !AccountTypes.IDS.contains(subtype))
          throw new IllegalArgumentException("Choose an account type for " + account);
        if (kind.equals("budget") && subtype.equals("credit_card")) p.cards.add(account);
        Entry e = new Entry();
        e.account = account;
        e.accountKind = kind;
        e.accountSubtype = subtype;
        e.date = date(cell(h, r, "Date"), datePattern);
        e.payee = cell(h, r, "Payee");
        if (e.payee.isEmpty()) e.payee = "YNAB transaction";
        e.category = kind.equals("budget") ? category(h, r, p.categoryGroups) : "";
        long out = amount(cell(h, r, "Outflow"), decimalComma),
            in = amount(cell(h, r, "Inflow"), decimalComma);
        if (out < 0 || in < 0)
          throw new IllegalArgumentException("YNAB Inflow and Outflow must be positive.");
        e.amount = in - out;
        e.memo = cell(h, r, "Memo");
        String flag = cell(h, r, "Flag");
        if (!flag.isEmpty()) e.memo += (e.memo.isEmpty() ? "" : " · ") + "YNAB flag: " + flag;
        String cleared = cell(h, r, "Cleared").toLowerCase(Locale.ROOT);
        if (!Arrays.asList("", "cleared", "uncleared", "reconciled", "c", "u", "r")
            .contains(cleared))
          throw new IllegalArgumentException("Unrecognized cleared status: " + cleared);
        e.cleared = Arrays.asList("cleared", "reconciled", "c", "r").contains(cleared);
        if (e.payee.matches("(?i)^Transfer\\s*:.*"))
          transferTo.put(e, e.payee.substring(e.payee.indexOf(':') + 1).trim());
        p.entries.add(e);
        p.balances.put(account, Math.addExact(p.balances.getOrDefault(account, 0L), e.amount));
        if (!e.category.isEmpty()) p.categories.add(e.category);
      } catch (RuntimeException ex) {
        p.errors.add("Register row " + (i + 1) + ": " + ex.getMessage());
      }
    Map<List<String>, ArrayDeque<Entry>> transfers = new HashMap<>();
    for (Map.Entry<Entry, String> candidate : transferTo.entrySet()) {
      Entry e = candidate.getKey();
      transfers
          .computeIfAbsent(
              Arrays.asList(e.account, candidate.getValue(), e.date, Long.toString(e.amount)),
              k -> new ArrayDeque<>())
          .add(e);
    }
    Set<Entry> matched = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Map.Entry<Entry, String> candidate : transferTo.entrySet()) {
      Entry a = candidate.getKey();
      if (matched.contains(a)) continue;
      Entry match = null;
      ArrayDeque<Entry> opposite =
          transfers.get(
              Arrays.asList(candidate.getValue(), a.account, a.date, Long.toString(-a.amount)));
      if (!a.account.equals(candidate.getValue()) && opposite != null)
        while (!opposite.isEmpty()) {
          Entry b = opposite.removeFirst();
          if (!matched.contains(b)) {
            match = b;
            break;
          }
        }
      if (match == null) {
        p.errors.add(
            "Unmatched transfer: "
                + a.account
                + " → "
                + candidate.getValue()
                + " on "
                + a.date
                + ". Export all accounts and full history.");
        continue;
      }
      matched.add(a);
      matched.add(match);
      // Only two on-budget sides are budget-neutral. A contribution to tracking is spending.
      if (a.accountKind.equals("budget") == match.accountKind.equals("budget")) {
        a.transfer = match.transfer = UUID.randomUUID().toString();
        a.category = match.category = "";
        p.transferPairs++;
      }
    }
    if (assignments && source.plan != null) {
      List<String> ph = source.plan.get(0);
      if (index(ph, "Category", "Sub Category") < 0)
        throw new IllegalArgumentException("The plan must include a Category column.");
      Set<String> seen = new HashSet<>();
      int skipped = 0;
      for (int i = 1; i < source.plan.size(); i++)
        try {
          List<String> r = source.plan.get(i);
          if (r.size() != ph.size())
            throw new IllegalArgumentException("Column count differs from header.");
          String group = cell(ph, r, "Category Group", "Master Category");
          if (card(group)) {
            String card = null;
            for (String c : p.cards)
              if (c.equalsIgnoreCase(cell(ph, r, "Category", "Sub Category"))) card = c;
            if (card == null) {
              skipped++;
              continue;
            }
            String m = month(cell(ph, r, "Month"));
            if (!seen.add(m + "/card/" + card))
              throw new IllegalArgumentException("Duplicate category/month allocation.");
            Allocation a =
                new Allocation(m, card, amount(cell(ph, r, "Assigned", "Budgeted"), decimalComma));
            a.card = card;
            p.allocations.add(a);
            continue;
          }
          String cat = category(ph, r, p.categoryGroups);
          if (cat.isEmpty()) continue;
          String m = month(cell(ph, r, "Month"));
          if (!seen.add(m + "/" + cat))
            throw new IllegalArgumentException("Duplicate category/month allocation.");
          p.allocations.add(
              new Allocation(m, cat, amount(cell(ph, r, "Assigned", "Budgeted"), decimalComma)));
          p.categories.add(cat);
        } catch (RuntimeException ex) {
          p.errors.add("Plan row " + (i + 1) + ": " + ex.getMessage());
        }
      if (skipped > 0)
        p.warnings.add(
            skipped
                + " credit-card payment rows omitted: their cards aren't set to the credit card"
                + " type.");
    } else
      p.warnings.add(
          "No monthly assignments imported. Assign money after importing, or include the"
              + " Plan/Budget CSV.");
    p.warnings.add(
        "Review every account type. Tracking balances belong in net worth, not Ready to assign.");
    p.warnings.add(
        "Starting balances are imported as transactions. No extra opening balance is added."
            + " YNAB category groups become groups on the Plan tab, and emoji are left out of"
            + " names. Split lines remain separate entries.");
    p.warnings.add(
        "Available balances and activity are recalculated. Each credit card gets a payoff"
            + " envelope with its starting balance and its Credit Card Payments assignments; card"
            + " spending is not moved into it automatically. YNAB targets and bank connections are"
            + " not migrated. Compare final account balances with YNAB.");
    return p;
  }

  public static void commit(BudgetDb db, Preview p) {
    if (!p.errors.isEmpty() || p.entries.isEmpty())
      throw new IllegalArgumentException("Resolve import errors before saving.");
    android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
    sql.beginTransaction();
    try {
      Set<String> current = new HashSet<>();
      for (String name : db.names("accounts")) current.add(name.trim().toLowerCase(Locale.ROOT));
      for (String account : p.accountKinds.keySet())
        if (current.contains(account.trim().toLowerCase(Locale.ROOT)))
          throw new IllegalArgumentException(
              "Account already exists: "
                  + account
                  + ". YNAB migration is a one-time import into new accounts; repeated imports are"
                  + " blocked to prevent duplicates.");
      Map<String, String> known = new HashMap<>();
      for (String name : db.names("categories")) known.put(name.toLowerCase(Locale.ROOT), name);
      Set<String> seen = new HashSet<>();
      for (Allocation a : p.allocations) {
        if (a.card != null) continue; // goes to the card's new envelope
        String clean = BudgetDb.cleanName(a.category);
        String category = known.getOrDefault(clean.toLowerCase(Locale.ROOT), clean);
        if (!seen.add(a.month + "/" + category.toLowerCase(Locale.ROOT)))
          throw new IllegalArgumentException(
              "The YNAB file assigns " + category + " twice in " + a.month + ".");
        if (db.scalar(
                "SELECT COUNT(*) FROM allocations WHERE month=? AND category=?",
                a.month,
                category)
            > 0)
          throw new IllegalArgumentException(
              "An allocation already exists for "
                  + a.category
                  + " in "
                  + a.month
                  + ". Import without monthly assignments to preserve it.");
      }
      db.importEntries(p.entries, true);
      // Create every ordinary category before the card envelopes. A category with assignments but
      // no transactions may share a card's name; existing first, it makes the envelope take a
      // distinct name instead of the envelope claiming the category and its assignments.
      Map<String, String> existing = new HashMap<>();
      for (String name : db.names("categories")) existing.put(name.toLowerCase(Locale.ROOT), name);
      for (Allocation a : p.allocations) {
        if (a.card != null) continue;
        String clean = BudgetDb.cleanName(a.category);
        if (!existing.containsKey(clean.toLowerCase(Locale.ROOT))) {
          db.addName("categories", clean);
          existing.put(clean.toLowerCase(Locale.ROOT), clean);
        }
      }
      Map<String, String> envelopes = new HashMap<>();
      for (String card : p.cards) envelopes.put(card, db.addEnvelope(card));
      for (Allocation a : p.allocations)
        db.allocate(
            a.month,
            a.card != null
                ? envelopes.get(a.card)
                : existing.get(BudgetDb.cleanName(a.category).toLowerCase(Locale.ROOT)),
            a.amount);
      // Group the imported categories, leaving any the user already grouped alone.
      Map<String, String> grouped = db.categoryGroups();
      for (Map.Entry<String, String> g : p.categoryGroups.entrySet())
        for (Map.Entry<String, String> c : grouped.entrySet())
          if (c.getKey().equalsIgnoreCase(g.getKey()) && c.getValue().isEmpty())
            db.categoryGroup(c.getKey(), g.getValue());
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }
}
