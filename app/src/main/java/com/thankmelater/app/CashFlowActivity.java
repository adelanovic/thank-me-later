package com.thankmelater.app;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import com.thankmelater.app.CashFlowData.Node;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Month spending & savings flow. All data comes from the local database; nothing leaves the device.
 * Savings destinations are chosen explicitly by the user and stored locally.
 */
public final class CashFlowActivity extends Activity {
  static final String PREFS = "cash_flow", SAVINGS_KEY = "savings_accounts";
  private static final int PRIMARY = 0, TONAL = 1, GHOST = 2;

  private BudgetDb db;
  private LinearLayout content;
  private YearMonth month = YearMonth.now();
  private NumberFormat currency;

  @Override
  public void onCreate(Bundle saved) {
    AppAppearance.apply(this);
    super.onCreate(saved);
    db = new BudgetDb(this);
    if (saved != null) month = YearMonth.parse(saved.getString("month", month.toString()));
    // Release builds block screenshots/recents previews; debuggable builds allow emulator review.
    if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    render();
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putString("month", month.toString());
  }

  @Override
  protected void onDestroy() {
    db.close();
    super.onDestroy();
  }

  // ───────────────────────── Savings selection ─────────────────────────

  /**
   * Selected savings accounts that still exist. Never inferred from names. The selection lives in
   * the budget (so backups carry it); 0.15.0 and earlier kept it in app preferences under {@link
   * #SAVINGS_KEY}, which {@link BudgetDb} moves into the budget when it opens.
   */
  static Set<String> savingsAccounts(Context context, BudgetDb db) {
    return db.savingsAccounts();
  }

  static void saveSavingsAccounts(Context context, BudgetDb db, Set<String> accounts) {
    db.savingsAccounts(accounts);
    context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(SAVINGS_KEY).commit();
  }

  private static String kindLabel(String kind) {
    switch (kind) {
      case "budget":
        return "Budget";
      case "investment":
        return "Tracking · investment";
      case "debt":
        return "Tracking · debt";
      default:
        return "Tracking · asset";
    }
  }

  private void chooseSavings() {
    List<String> accounts = db.names("accounts");
    if (accounts.isEmpty()) {
      new Ui.Alert(this)
          .setMessage("Add an account first.")
          .setPositiveButton("OK", null)
          .show();
      return;
    }
    Set<String> current = savingsAccounts(this, db);
    String[] labels = new String[accounts.size()];
    boolean[] checked = new boolean[accounts.size()];
    for (int i = 0; i < accounts.size(); i++) {
      String a = accounts.get(i);
      labels[i] = a + "  (" + kindLabel(db.accountKind(a)) + ")";
      checked[i] = current.contains(a);
    }
    new Ui.Alert(this)
        .setTitle("Savings accounts")
        .setMultiChoiceItems(labels, checked, (d, which, on) -> checked[which] = on)
        .setPositiveButton(
            "Save",
            (d, w) -> {
              Set<String> chosen = new TreeSet<>();
              for (int i = 0; i < accounts.size(); i++) if (checked[i]) chosen.add(accounts.get(i));
              saveSavingsAccounts(this, db, chosen);
              render();
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  // ───────────────────────── Building blocks ─────────────────────────

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  String money(long cents) {
    if (currency == null) {
      currency = NumberFormat.getCurrencyInstance();
      currency.setCurrency(Currency.getInstance(db.currency()));
    }
    return currency.format(BigDecimal.valueOf(cents, 2));
  }

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private TextView text(String value, int size, int color, boolean medium) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setLineSpacing(0, 1.12f);
    if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  private TextView figure(String value, int size, int color) {
    TextView t = text(value, size, color, false);
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    t.setFontFeatureSettings("tnum");
    t.setMaxLines(1);
    t.setHorizontallyScrolling(false);
    t.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_SP);
    t.setLetterSpacing(size >= 24 ? -0.025f : -0.01f);
    return t;
  }

  private TextView eyebrow(String value, int color) {
    TextView t = text(value.toUpperCase(Locale.getDefault()), 11, color, true);
    t.setLetterSpacing(0.09f);
    return t;
  }

  private GradientDrawable bg(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private Button button(String label, int style, Runnable action) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextSize(15);
    b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    int fill =
        style == PRIMARY
            ? MainActivity.ACCENT_FILL
            : style == GHOST ? Color.TRANSPARENT : MainActivity.ACCENT_SOFT;
    b.setTextColor(style == PRIMARY ? MainActivity.ON_ACCENT : MainActivity.ACCENT);
    b.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(Ui.ripple(style == PRIMARY)),
            bg(fill, 14),
            bg(Color.BLACK, 14)));
    b.setStateListAnimator(null);
    b.setMinHeight(dp(48));
    b.setMinimumHeight(dp(48));
    b.setMinWidth(dp(48));
    b.setMinimumWidth(dp(48));
    b.setPadding(dp(16), 0, dp(16), 0);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private LinearLayout.LayoutParams margins(int top, int bottom) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(top);
    p.bottomMargin = dp(bottom);
    return p;
  }

  private LinearLayout card(int fill, int stroke) {
    LinearLayout l = column();
    l.setPadding(dp(18), dp(16), dp(18), dp(16));
    GradientDrawable d = bg(fill, Ui.RADIUS_CARD);
    if (stroke != 0) d.setStroke(dp(1), stroke);
    l.setBackground(d);
    content.addView(l, margins(0, 12));
    return l;
  }

  private LinearLayout card() {
    return card(MainActivity.SURFACE, MainActivity.LINE);
  }

  private View swatch(int color) {
    View v = new View(this);
    v.setBackground(bg(color, 3));
    return v;
  }

  // ───────────────────────── Screen ─────────────────────────

  private void render() {
    currency = null;
    LinearLayout root = column();
    root.setBackgroundColor(MainActivity.BG);
    root.setOnApplyWindowInsetsListener(
        (v, i) -> {
          v.setPadding(
              i.getSystemWindowInsetLeft(),
              i.getSystemWindowInsetTop(),
              i.getSystemWindowInsetRight(),
              i.getSystemWindowInsetBottom());
          return i;
        });
    root.addView(Ui.backBar(this, "Overview", this::finish));
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    content = column();
    content.setPadding(dp(16), 0, dp(16), dp(28));
    scroll.addView(content);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);
    root.requestApplyInsets();

    LinearLayout heading = column();
    heading.setPadding(dp(4), 0, dp(4), dp(10));
    heading.addView(eyebrow("Where money came from and went", MainActivity.MUTED));
    TextView title = text("Cash flow", 30, MainActivity.INK, true);
    title.setLetterSpacing(-0.02f);
    if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
    heading.addView(title, margins(2, 0));
    content.addView(heading);
    monthSelector();

    List<String> accounts = db.names("accounts");
    Set<String> savings = savingsAccounts(this, db);
    CashFlowData.Result r = CashFlowData.compute(db.entries(), month, savings);

    hero(r);
    savingsCard(r, accounts);
    diagram(r);
    review(r);
    breakdown(r);
    method();
  }

  private void monthSelector() {
    LinearLayout r = row();
    r.setBackground(Ui.card(this));
    r.setPadding(dp(4), dp(4), dp(4), dp(4));
    ImageButton prev =
        arrow(
            MainActivity.Glyph.LEFT,
            true,
            () -> {
              month = month.minusMonths(1);
              render();
            });
    prev.setContentDescription("Previous month");
    r.addView(prev, new LinearLayout.LayoutParams(dp(48), dp(48)));
    TextView label =
        text(
            month.format(DateTimeFormatter.ofPattern("MMMM uuuu", Locale.getDefault())),
            17,
            MainActivity.INK,
            true);
    label.setGravity(Gravity.CENTER);
    label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    r.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
    boolean latest = !month.isBefore(YearMonth.now());
    ImageButton next =
        arrow(
            MainActivity.Glyph.RIGHT,
            !latest,
            () -> {
              month = month.plusMonths(1);
              render();
            });
    next.setContentDescription("Next month");
    next.setEnabled(!latest);
    r.addView(next, new LinearLayout.LayoutParams(dp(48), dp(48)));
    content.addView(r, margins(0, 12));
  }

  private ImageButton arrow(int glyph, boolean enabled, Runnable action) {
    ImageButton b = new ImageButton(this);
    b.setImageDrawable(
        new MainActivity.Glyph(
            glyph, enabled ? MainActivity.INK : MainActivity.LINE, dp(22)));
    b.setScaleType(ImageView.ScaleType.CENTER);
    b.setBackground(Ui.pressable(this, Color.TRANSPARENT, 24, false));
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void hero(CashFlowData.Result r) {
    LinearLayout hero = column();
    hero.setBackground(Ui.hero(this));
    hero.setElevation(dp(2));
    hero.setPadding(dp(20), dp(20), dp(20), dp(18));
    content.addView(hero, margins(0, 12));
    long net = r.netSaved();
    String eyebrow =
        r.savingsAccounts.isEmpty()
            ? "Saved · no savings accounts chosen"
            : net < 0 ? "Net withdrawn from savings" : "Saved this month";
    hero.addView(eyebrow(eyebrow, MainActivity.ON_DARK));
    TextView big =
        figure(money(Math.abs(net)), 36, net < 0 ? MainActivity.ON_DARK_RED : Color.WHITE);
    big.setAutoSizeTextTypeUniformWithConfiguration(10, 36, 1, TypedValue.COMPLEX_UNIT_SP);
    hero.addView(big, margins(4, 2));
    int rate = r.savingsRatePercent();
    String note =
        r.savingsAccounts.isEmpty()
            ? "Nothing counts as saved until you pick where savings go."
            : rate >= 0
                ? rate + "% of this month's income"
                : net == 0
                    ? "No linked transfers to your savings accounts this month"
                    : net < 0
                        ? "Withdrawals exceeded contributions"
                        : "No income recorded this month";
    hero.addView(text(note, 13, MainActivity.ON_DARK, false));
    LinearLayout stats = column();
    stats.setPadding(dp(14), dp(8), dp(14), dp(8));
    stats.setBackground(bg(0x1affffff, 14));
    stat(stats, "Income", money(r.income), Color.WHITE);
    stat(stats, "Spending", money(r.spending), Color.WHITE);
    boolean kept = r.poolChange >= 0;
    stat(
        stats,
        kept ? "Left over" : "Drawn down",
        money(Math.abs(r.poolChange)),
        kept ? MainActivity.ON_DARK_ACCENT : MainActivity.ON_DARK_RED);
    hero.addView(stats, margins(14, 0));
  }

  /** Label over figure, stacked so very large amounts keep the full row width at 320dp. */
  private void stat(LinearLayout parent, String label, String value, int color) {
    LinearLayout c = column();
    c.setPadding(0, dp(4), 0, dp(4));
    c.addView(text(label, 12, MainActivity.ON_DARK, false));
    TextView f = figure(value, 16, color);
    f.setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, TypedValue.COMPLEX_UNIT_SP);
    c.addView(f, new LinearLayout.LayoutParams(-1, -2));
    parent.addView(c, new LinearLayout.LayoutParams(-1, -2));
  }

  private void savingsCard(CashFlowData.Result r, List<String> accounts) {
    LinearLayout card = card();
    card.addView(eyebrow("Savings destinations", MainActivity.MUTED));
    if (r.savingsAccounts.isEmpty()) {
      card.addView(text("None selected", 16, MainActivity.INK, true), margins(6, 2));
      card.addView(
          text(
              "Pick the accounts that hold your savings, such as a high-yield savings or"
                  + " investment account. Thank Me Later doesn't guess from account names.",
              13,
              MainActivity.MUTED,
              false));
    } else {
      for (String a : r.savingsAccounts) {
        LinearLayout line = row();
        line.setOrientation(LinearLayout.VERTICAL);
        line.setMinimumHeight(dp(36));
        TextView name = text(a, 15, MainActivity.INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout c = column();
        c.addView(name);
        c.addView(text(kindLabel(db.accountKind(a)), 12, MainActivity.MUTED, false));
        line.addView(c, new LinearLayout.LayoutParams(-1, -2));
        long net = r.netBySavingsAccount.getOrDefault(a, 0L);
        line.addView(
            figure(
                (net > 0 ? "+" : net < 0 ? "−" : "") + money(Math.abs(net)),
                15,
                net > 0 ? MainActivity.GREEN : net < 0 ? MainActivity.RED : MainActivity.MUTED));
        card.addView(line, margins(6, 0));
      }
      card.addView(
          text(
              "Contributed "
                  + money(r.contributed)
                  + " · withdrew "
                  + money(r.withdrawn)
                  + " via linked transfers.",
              13,
              MainActivity.MUTED,
              false),
          margins(6, 0));
    }
    card.addView(
        button(
            r.savingsAccounts.isEmpty() ? "Choose savings accounts" : "Change savings accounts",
            r.savingsAccounts.isEmpty() ? PRIMARY : TONAL,
            this::chooseSavings),
        margins(12, 0));
  }

  private void diagram(CashFlowData.Result r) {
    LinearLayout card = card();
    card.setPadding(dp(12), dp(16), dp(12), dp(14)); // more room for the diagram on phones
    TextView title = text("Flow of money", 18, MainActivity.INK, true);
    title.setPadding(dp(6), 0, dp(6), 0);
    card.addView(title);
    card.addView(
        text(
            "Width shows amount. Everything passes through your budget accounts.",
            13,
            MainActivity.MUTED,
            false),
        margins(2, 8));
    card.getChildAt(card.getChildCount() - 1).setPadding(dp(6), 0, dp(6), 0);
    TextView detail = text("Tap a flow to inspect it.", 13, MainActivity.INK, false);
    detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    detail.setMinHeight(dp(40));
    detail.setPadding(dp(6), 0, dp(6), 0);
    long total = Math.max(1, r.total());
    CashFlowView view =
        new CashFlowView(
            this,
            r,
            this::money,
            AppAppearance.night(this),
            n ->
                detail.setText(
                    n == null
                        ? "Tap a flow to inspect it."
                        : n.label
                            + "  ·  "
                            + money(n.amount)
                            + "  ·  "
                            + CashFlowView.percent(n.amount, total)
                            + (n.source() ? " of money in" : " of money out")
                            + "\n"
                            + n.detail));
    card.addView(view, new LinearLayout.LayoutParams(-1, -2));
    card.addView(detail, margins(4, 0));
  }

  private void review(CashFlowData.Result r) {
    List<String> warnings = new ArrayList<>(), info = new ArrayList<>();
    if (r.review > 0)
      warnings.add(
          money(r.review)
              + " in "
              + r.reviewCount
              + " uncategorized outflow"
              + (r.reviewCount == 1 ? "" : "s")
              + " is shown as “Needs review”, not spending. Imported credit-card or loan"
              + " payments that weren't linked as transfers end up here. Only linked transfers"
              + " are recognised as transfers — recreate them with Transfer, or categorize the"
              + " rows.");
    if (r.unlinkedSavingsDeposits > 0)
      warnings.add(
          "Your savings accounts received "
              + money(r.unlinkedSavingsDeposits)
              + " that wasn't a linked transfer from a budget account (interest, gains, or a"
              + " contribution recorded on one side only). It isn't counted as saved.");
    if (r.savingsAccounts.isEmpty() && (r.toTracking > 0 || r.toDebt > 0))
      warnings.add(
          "Linked transfers to tracking accounts are shown separately. Select your savings"
              + " accounts to count them as saving.");
    if (r.opening != 0)
      info.add(
          "Starting balances (" + money(r.opening) + ") are shown on their own, not as income.");
    if (r.internalTransfers > 0)
      info.add(
          money(r.internalTransfers)
              + " moved between budget accounts — including payments to on-budget credit cards —"
              + " is excluded. Card purchases already count as spending when they happen.");
    if (r.categorySpend.keySet().stream().anyMatch(c -> c.toLowerCase(Locale.ROOT).contains("sav")))
      info.add(
          "Money recorded as a categorized expense stays spending, even in a category named"
              + " like savings. Use a linked transfer to a savings account to count it as saved.");
    if (warnings.isEmpty() && info.isEmpty()) return;
    if (!warnings.isEmpty()) {
      LinearLayout card = card(MainActivity.AMBER_SOFT, 0);
      card.addView(eyebrow("Needs your review", MainActivity.AMBER));
      for (String w : warnings) card.addView(text(w, 14, MainActivity.INK, false), margins(6, 0));
    }
    if (!info.isEmpty()) {
      LinearLayout card = card();
      card.addView(eyebrow("Left out on purpose", MainActivity.MUTED));
      for (String w : info) card.addView(text(w, 13, MainActivity.INK, false), margins(6, 0));
    }
  }

  /** Text alternative to the diagram: every flow, every category. */
  private void breakdown(CashFlowData.Result r) {
    if (r.empty()) return;
    LinearLayout card = card();
    card.addView(text("Breakdown", 18, MainActivity.INK, true));
    long total = Math.max(1, r.total());
    boolean night = AppAppearance.night(this);
    card.addView(eyebrow("Money in", MainActivity.MUTED), margins(10, 2));
    for (Node n : r.sources)
      line(card, CashFlowView.color(r, n, night), n.label, n.detail, n.amount, total);
    card.addView(eyebrow("Money out", MainActivity.MUTED), margins(14, 2));
    for (Node n : r.uses)
      line(card, CashFlowView.color(r, n, night), n.label, n.detail, n.amount, total);
    if (r.categorySpend.size() > 0) {
      card.addView(eyebrow("Spending by category", MainActivity.MUTED), margins(14, 2));
      for (Map.Entry<String, Long> c : r.categorySpend.entrySet())
        line(card, 0, c.getKey(), null, c.getValue(), Math.max(1, r.spending));
    }
    if (r.categoryRefund.size() > 0) {
      card.addView(eyebrow("Net refunds by category", MainActivity.MUTED), margins(14, 2));
      for (Map.Entry<String, Long> c : r.categoryRefund.entrySet())
        line(card, 0, c.getKey(), null, c.getValue(), Math.max(1, r.refunds));
    }
  }

  private void line(
      LinearLayout parent, int color, String label, String detail, long amount, long of) {
    LinearLayout l = row();
    l.setMinimumHeight(dp(40));
    l.setPadding(0, dp(4), 0, dp(4));
    if (color != 0) {
      LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(10), dp(10));
      sp.setMarginEnd(dp(10));
      l.addView(swatch(color), sp);
    }
    LinearLayout c = column();
    TextView name = text(label, 14, MainActivity.INK, true);
    c.addView(name);
    if (detail != null && !detail.isEmpty()) c.addView(text(detail, 12, MainActivity.MUTED, false));
    l.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
    LinearLayout right = column();
    right.setGravity(Gravity.END);
    right.addView(figure(money(amount), 14, MainActivity.INK));
    TextView pct = text(CashFlowView.percent(amount, of), 12, MainActivity.MUTED, false);
    pct.setGravity(Gravity.END);
    right.addView(pct);
    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 1);
    rp.setMarginStart(dp(10));
    l.addView(right, rp);
    l.setContentDescription(
        label
            + ", "
            + money(amount)
            + ", "
            + CashFlowView.percent(amount, of)
            + (detail == null ? "" : ". " + detail));
    l.setFocusable(true);
    parent.addView(l);
  }

  private void method() {
    LinearLayout card = card();
    card.addView(eyebrow("How this is calculated", MainActivity.MUTED));
    String[] rules = {
      "Income is uncategorized money arriving in budget accounts (Ready to assign).",
      "Spending is categorized budget-account activity, net of refunds in the same category."
          + " A category with more refunds than spending appears as a refund, never a negative"
          + " flow.",
      "Saved counts only linked transfers between budget accounts and the savings accounts you"
          + " selected, net of withdrawals.",
      "Transfers between budget accounts, including credit-card payments, are excluded. Linked"
          + " transfers to other tracking accounts are shown separately.",
      "Activity inside tracking and savings accounts (market changes, interest, loan interest)"
          + " isn't budget income or spending.",
      "“Left over” or “From balances” is the actual change in your budget account"
          + " balances. It makes both sides add up without inventing money.",
    };
    for (String rule : rules)
      card.addView(text("•  " + rule, 13, MainActivity.INK, false), margins(6, 0));
  }
}
