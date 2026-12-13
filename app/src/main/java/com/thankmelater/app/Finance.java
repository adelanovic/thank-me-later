package com.thankmelater.app;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

/** Pure, platform-independent money and CSV rules. */
public final class Finance {
  private Finance() {}

  public static long cents(String raw, boolean decimalComma) {
    String s = raw.trim().replace("\u00a0", "").replace(" ", "");
    if (s.isEmpty()) throw new IllegalArgumentException("Amount is required.");
    boolean parentheses = s.startsWith("(") && s.endsWith(")");
    if (parentheses) s = s.substring(1, s.length() - 1);
    s = s.replaceAll("[$€£¥]", "");
    String numericPattern =
        decimalComma
            ? "[+-]?(?:[0-9]+|[0-9]{1,3}(?:\\.[0-9]{3})+)(?:,[0-9]{1,2})?"
            : "[+-]?(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]{1,2})?";
    if (!s.matches(numericPattern))
      throw new IllegalArgumentException("Invalid amount or number format: " + raw);
    if (decimalComma) s = s.replace(".", "").replace(',', '.');
    else s = s.replace(",", "");
    try {
      long value =
          new BigDecimal(s)
              .setScale(2, RoundingMode.UNNECESSARY)
              .movePointRight(2)
              .longValueExact();
      if (value < -100_000_000_000_000L || value > 100_000_000_000_000L)
        throw new ArithmeticException();
      if (parentheses && value < 0) throw new ArithmeticException();
      return parentheses ? -value : value;
    } catch (NumberFormatException | ArithmeticException ex) {
      throw new IllegalArgumentException(
          "Invalid amount: " + raw + ". Use at most two decimal places.");
    }
  }

  public static String decimal(long cents) {
    return BigDecimal.valueOf(cents, 2).toPlainString();
  }

  public static String date(String raw, String pattern) {
    String parsed;
    try {
      parsed =
          LocalDate.parse(
                  raw.trim(),
                  DateTimeFormatter.ofPattern(pattern, Locale.US)
                      .withResolverStyle(ResolverStyle.STRICT))
              .toString();
    } catch (RuntimeException ex) {
      parsed = "";
    }
    // Dates are compared as text everywhere, so only four-digit years sort correctly.
    if (!parsed.matches("\\d{4}-\\d{2}-\\d{2}"))
      throw new IllegalArgumentException("Invalid date: " + raw + " (expected " + pattern + ")");
    return parsed;
  }

  public static char delimiter(String text) {
    int[] counts = new int[3];
    char[] choices = {',', ';', '\t'};
    boolean quoted = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '"') quoted = !quoted;
      if (!quoted && (c == '\n' || c == '\r')) break;
      if (!quoted) for (int j = 0; j < 3; j++) if (c == choices[j]) counts[j]++;
    }
    int best = 0;
    for (int i = 1; i < 3; i++) if (counts[i] > counts[best]) best = i;
    return choices[best];
  }

  public static List<List<String>> parseCsv(String text, char delimiter) {
    if (text.startsWith("\uFEFF")) text = text.substring(1);
    List<List<String>> rows = new ArrayList<>();
    List<String> row = new ArrayList<>();
    StringBuilder field = new StringBuilder();
    boolean quoted = false, closed = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (quoted) {
        if (c == '"') {
          if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
            field.append('"');
            i++;
          } else {
            quoted = false;
            closed = true;
          }
        } else field.append(c);
      } else if (c == delimiter || c == '\r' || c == '\n') {
        row.add(field.toString());
        field.setLength(0);
        closed = false;
        if (c != delimiter) {
          if (row.stream().anyMatch(v -> !v.trim().isEmpty())) rows.add(row);
          row = new ArrayList<>();
          if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
        }
      } else if (c == '"' && field.length() == 0 && !closed) quoted = true;
      else {
        if (closed || c == '"')
          throw new IllegalArgumentException("Malformed CSV near character " + i);
        field.append(c);
      }
    }
    if (quoted) throw new IllegalArgumentException("CSV contains an unclosed quoted field.");
    if (field.length() > 0 || !row.isEmpty() || closed) {
      row.add(field.toString());
      if (row.stream().anyMatch(v -> !v.trim().isEmpty())) rows.add(row);
    }
    return rows;
  }

  // Prefix spreadsheet formulas; importer reverses only this precise escaping convention.
  public static String csvCell(String value) {
    if (value == null) value = "";
    if (value.matches("(?s)^[\\s]*[=+@-].*")
        || value.startsWith("'")
        || value.startsWith("\t")
        || value.startsWith("\r")) value = "'" + value;
    return "\"" + value.replace("\"", "\"\"") + "\"";
  }

  public static String unescapeCell(String value) {
    return value.startsWith("'") ? value.substring(1) : value;
  }

  public static String fingerprint(String account, String date, String payee, long amount) {
    return account
        + "\u001f"
        + date
        + "\u001f"
        + payee.trim().toLowerCase(Locale.ROOT)
        + "\u001f"
        + amount;
  }

  public static final class Entry {
    public String id = UUID.randomUUID().toString(),
        date = LocalDate.now().toString(),
        account = "",
        accountKind = "budget",
        accountSubtype = "unspecified",
        category = "",
        payee = "",
        memo = "",
        transfer = "",
        /** Shared by the parts of one split transaction; empty for ordinary transactions. */
        split = "";
    public long amount;
    public boolean cleared;

    public String fingerprint() {
      return Finance.fingerprint(account, date, payee, amount);
    }
  }
}
