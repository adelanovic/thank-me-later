package com.thankmelater.app;

import java.time.LocalDate;
import java.util.*;

/**
 * A repeating transaction such as rent, a paycheck or a subscription. Each occurrence is dated
 * {@code start} plus n periods, so monthly rules that start on the 31st land on the last day of
 * shorter months without drifting.
 */
public final class Recurring {
  public static final List<String> EVERY = Arrays.asList("week", "2weeks", "month", "year");
  public static final List<String> LABELS =
      Arrays.asList("Weekly", "Every 2 weeks", "Monthly", "Yearly");
  /** Safety cap on occurrences entered in one go, e.g. after months without opening the app. */
  static final int MAX_CATCH_UP = 400;

  public String id = UUID.randomUUID().toString(),
      account = "",
      category = "",
      payee = "",
      memo = "",
      every = "month",
      start = LocalDate.now().toString();
  public long amount;
  /** Occurrences of the current schedule already entered (or skipped). */
  public int posted;
  /**
   * Occurrences entered under earlier schedules of this rule. Entries are numbered {@code
   * id#(base + posted)}, so restarting the schedule never reuses the number of an occurrence that
   * was already entered.
   */
  public int base;

  public static LocalDate occurrence(String start, String every, int n) {
    LocalDate s = LocalDate.parse(start);
    switch (every) {
      case "week":
        return s.plusWeeks(n);
      case "2weeks":
        return s.plusWeeks(2L * n);
      case "month":
        return s.plusMonths(n);
      case "year":
        return s.plusYears(n);
      default:
        throw new IllegalArgumentException("Unknown repeat interval.");
    }
  }

  public LocalDate next() {
    return occurrence(start, every, posted);
  }

  /** The id of the transaction for the next occurrence; unique for the rule's whole life. */
  String nextEntryId() {
    return id + "#" + Math.addExact(base, posted);
  }

  /**
   * Restarts the schedule at {@code nextDate}, repeating {@code newEvery}, when either differs
   * from the current schedule. Occurrences already entered keep their transactions and numbers;
   * saving an unchanged schedule changes nothing. Returns whether the schedule changed.
   */
  boolean reschedule(String nextDate, String newEvery) {
    if (nextDate.equals(next().toString()) && newEvery.equals(every)) return false;
    base = Math.addExact(base, posted);
    posted = 0;
    start = nextDate;
    every = newEvery;
    return true;
  }

  public String label() {
    int i = EVERY.indexOf(every);
    return i < 0 ? every : LABELS.get(i);
  }

  void validate() {
    Finance.date(start, "uuuu-MM-dd");
    if (!EVERY.contains(every)) throw new IllegalArgumentException("Choose how often it repeats.");
    if (account.trim().isEmpty() || payee.trim().isEmpty())
      throw new IllegalArgumentException("Account and payee are required.");
    if (amount == 0) throw new IllegalArgumentException("Enter an amount.");
    Finance.cents(Finance.decimal(amount), false);
    if (posted < 0 || base < 0) throw new IllegalArgumentException("Invalid repeat count.");
    try {
      // Both must exist, or listing, backing up and entering recurring transactions would fail.
      Math.addExact(base, posted);
      Finance.date(next().toString(), "uuuu-MM-dd");
    } catch (RuntimeException ex) {
      throw new IllegalArgumentException("Invalid repeat count.");
    }
  }
}
