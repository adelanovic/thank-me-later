package com.thankmelater.app;

import com.thankmelater.app.Finance.Entry;
import java.util.*;

public final class CsvImport {
  public static final String MASTER_HEADER =
      "id,date,account,category,payee,memo,amount,cleared,transfer_id,account_type,account_subtype,"
          + "split_id";

  public static boolean isMaster(List<String> header) {
    String value = String.join(",", header);
    return value.equals(MASTER_HEADER)
        || value.equals(
            "id,date,account,category,payee,memo,amount,cleared,transfer_id,account_type,"
                + "account_subtype")
        || value.equals(
            "id,date,account,category,payee,memo,amount,cleared,transfer_id,account_type")
        || value.equals("id,date,account,category,payee,memo,amount,cleared,transfer_id");
  }

  public static class Mapping {
    public int date = -1, payee = -1, amount = -1, debit = -1, credit = -1, memo = -1;
    public boolean reverse, decimalComma;
    public String pattern = "M/d/uuuu", account = "", category = "";
    /** Account type to set when importing; empty leaves an existing account unchanged. */
    public String accountType = "";
    /** True when {@link #account} is created by this import, with {@link #opening} balance. */
    public boolean newAccount;
    public long opening;
  }

  public static class Preview {
    public final List<Entry> entries = new ArrayList<>();
    public final List<String> errors = new ArrayList<>();
    public final Set<String> duplicates = new HashSet<>(), existingIds = new HashSet<>();
    public boolean master;
    /** True when the first row looks like a transaction instead of column names. */
    public boolean headerLooksLikeData;
    /** ID of the first row, offered unticked when the file has no header row. */
    public String firstRowId = "";
  }

  public static int guess(List<String> headers, String... terms) {
    for (String term : terms)
      for (int i = 0; i < headers.size(); i++)
        if (headers.get(i).trim().equalsIgnoreCase(term)) return i;
    return -1;
  }

  private static String cell(List<String> row, int index) {
    return index < 0 ? "" : row.get(index).trim();
  }

  public static Preview preview(List<List<String>> rows, Mapping m, List<Entry> existing) {
    if (rows.size() < 2)
      throw new IllegalArgumentException("CSV needs a header and at least one transaction.");
    Preview p = new Preview();
    p.master = isMaster(rows.get(0));
    if (!p.master && (m.date < 0 || m.payee < 0 || (m.amount < 0 && m.debit < 0 && m.credit < 0)))
      throw new IllegalArgumentException("Map date, payee, and an amount or debit/credit column.");
    Map<String, Integer> counts = new HashMap<>();
    Set<String> ids = new HashSet<>();
    for (Entry e : existing) {
      ids.add(e.id);
      counts.merge(e.fingerprint(), 1, Integer::sum);
    }
    Set<String> fileIds = new HashSet<>();
    if (!p.master && m.date < rows.get(0).size())
      try {
        Finance.date(rows.get(0).get(m.date).trim(), m.pattern);
        p.headerLooksLikeData = true;
      } catch (RuntimeException notADate) {
        // Expected: a real header row holds a column name here.
      }
    // Some banks write every withdrawal as a negative debit. Only then is the sign ignored; a
    // negative value among positive debits is a refund and stays an error to check by hand.
    boolean negativeDebits = false;
    if (!p.master && m.amount < 0 && m.debit >= 0) {
      boolean anyNegative = false, anyPositive = false;
      for (int i = p.headerLooksLikeData ? 0 : 1; i < rows.size(); i++) {
        List<String> r = rows.get(i);
        if (m.debit >= r.size() || r.get(m.debit).trim().isEmpty()) continue;
        try {
          long d = Finance.cents(r.get(m.debit).trim(), m.decimalComma);
          if (d < 0) anyNegative = true;
          else if (d > 0) anyPositive = true;
        } catch (RuntimeException ignored) {
          // Reported per row below.
        }
      }
      negativeDebits = anyNegative && !anyPositive;
    }
    for (int i = p.headerLooksLikeData ? 0 : 1; i < rows.size(); i++)
      try {
        List<String> r = new ArrayList<>(rows.get(i));
        int width = rows.get(0).size();
        // Many banks add a trailing comma to data rows or drop empty trailing cells.
        while (r.size() > width && r.get(r.size() - 1).trim().isEmpty()) r.remove(r.size() - 1);
        if (!p.master) while (r.size() < width) r.add("");
        if (r.size() != width)
          throw new IllegalArgumentException("Column count differs from header.");
        Entry e = new Entry();
        if (p.master) {
          e.id = Finance.unescapeCell(r.get(0));
          e.date = Finance.date(r.get(1), "uuuu-MM-dd");
          e.account = Finance.unescapeCell(r.get(2));
          e.category = Finance.unescapeCell(r.get(3));
          e.payee = Finance.unescapeCell(r.get(4));
          e.memo = Finance.unescapeCell(r.get(5));
          e.amount = Finance.cents(r.get(6), false);
          if (!r.get(7).equals("true") && !r.get(7).equals("false"))
            throw new IllegalArgumentException("Invalid cleared flag.");
          e.cleared = Boolean.parseBoolean(r.get(7));
          e.transfer = Finance.unescapeCell(r.get(8));
          if (r.size() > 9) {
            e.accountKind = r.get(9);
            if (!Arrays.asList("budget", "investment", "debt", "asset").contains(e.accountKind))
              throw new IllegalArgumentException("Invalid account type.");
          }
          if (r.size() > 10) {
            e.accountSubtype = r.get(10);
            if (!AccountTypes.IDS.contains(e.accountSubtype))
              throw new IllegalArgumentException("Invalid account subtype.");
          }
          if (r.size() > 11) e.split = Finance.unescapeCell(r.get(11));
          if (e.id.trim().isEmpty() || e.account.trim().isEmpty() || !fileIds.add(e.id))
            throw new IllegalArgumentException("Missing or repeated transaction ID/account.");
          if (ids.contains(e.id)) {
            p.duplicates.add(e.id);
            p.existingIds.add(e.id);
          }
        } else {
          e.date = Finance.date(cell(r, m.date), m.pattern);
          e.payee = cell(r, m.payee);
          e.memo = cell(r, m.memo);
          e.account = m.account;
          e.category = m.category;
          if (m.amount >= 0)
            e.amount = Finance.cents(cell(r, m.amount), m.decimalComma) * (m.reverse ? -1 : 1);
          else {
            String debit = cell(r, m.debit), credit = cell(r, m.credit);
            long d = debit.isEmpty() ? 0 : Finance.cents(debit, m.decimalComma),
                c = credit.isEmpty() ? 0 : Finance.cents(credit, m.decimalComma);
            if (c < 0 || (d < 0 && !negativeDebits))
              throw new IllegalArgumentException(
                  "Debit/credit columns must be positive; use signed Amount for negative values.");
            e.amount = c - Math.abs(d);
          }
          int count = counts.getOrDefault(e.fingerprint(), 0);
          if (count > 0) {
            p.duplicates.add(e.id);
            counts.put(e.fingerprint(), count - 1);
          }
        }
        if (e.payee.trim().isEmpty()) throw new IllegalArgumentException("Payee is blank.");
        if (i == 0) p.firstRowId = e.id;
        p.entries.add(e);
      } catch (RuntimeException ex) {
        // A first row that looked like a transaction is one, so report it like any other.
        if (i > 0 || p.headerLooksLikeData)
          p.errors.add("Row " + (i + 1) + ": " + ex.getMessage());
      }
    return p;
  }
}
