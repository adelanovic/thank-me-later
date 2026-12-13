package com.thankmelater.app;

import static com.thankmelater.app.MainActivity.*;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.*;
import java.util.*;

public final class WealthActivity extends Activity {
  private BudgetDb db;
  private WealthStore store;
  private LinearLayout content;
  private int months = 12;
  private int metric = 0;

  @Override
  public void onCreate(Bundle saved) {
    AppAppearance.apply(this);
    super.onCreate(saved);
    db = new BudgetDb(this);
    store = new WealthStore(db);
    if (saved != null) {
      months = saved.getInt("months", 12);
      metric = saved.getInt("metric", 0);
    }
    if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    render();
  }

  @Override
  protected void onDestroy() {
    db.close();
    super.onDestroy();
  }

  @Override
  protected void onSaveInstanceState(Bundle saved) {
    super.onSaveInstanceState(saved);
    saved.putInt("months", months);
    saved.putInt("metric", metric);
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private LinearLayout col() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private GradientDrawable background(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private TextView text(String value, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    t.setPadding(0, dp(4), 0, dp(4));
    t.setFontFeatureSettings("tnum");
    return t;
  }

  private String money(long value) {
    NumberFormat f = NumberFormat.getCurrencyInstance();
    f.setCurrency(Currency.getInstance(db.currency()));
    return f.format(java.math.BigDecimal.valueOf(value, 2));
  }

  private Button button(String label, boolean primary, Runnable action) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextSize(14);
    b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    b.setTextColor(primary ? MainActivity.ON_ACCENT : ACCENT);
    b.setStateListAnimator(null);
    b.setElevation(0);
    b.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(Ui.ripple(primary)),
            background(primary ? ACCENT_FILL : ACCENT_SOFT, 14),
            background(Color.BLACK, 14)));
    b.setMinHeight(dp(48));
    b.setPadding(dp(12), dp(4), dp(12), dp(4));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.setMargins(0, dp(8), 0, dp(8));
    b.setLayoutParams(p);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private LinearLayout card() {
    LinearLayout l = col();
    l.setPadding(dp(18), dp(16), dp(18), dp(16));
    l.setBackground(Ui.card(this));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.setMargins(0, 0, 0, dp(12));
    content.addView(l, p);
    return l;
  }

  private void render() {
    LinearLayout root = col();
    root.setBackgroundColor(BG);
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
    scroll.setClipToPadding(false);
    content = col();
    content.setPadding(dp(16), dp(0), dp(16), dp(28));
    scroll.addView(content);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);
    root.requestApplyInsets();
    LinearLayout heading = col();
    heading.setPadding(dp(4), 0, dp(4), dp(10));
    heading.addView(Ui.eyebrow(this, "Assets, debt, and the bigger picture", MUTED));
    TextView title = text("Net worth", 30, INK, true);
    title.setLetterSpacing(-0.02f);
    title.setPadding(0, dp(2), 0, 0);
    if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
    heading.addView(title);
    content.addView(heading);
    WealthStore.Snapshot now = store.snapshot(LocalDate.now().toString());
    LinearLayout hero = card();
    hero.setBackground(Ui.hero(this));
    hero.setElevation(dp(2));
    hero.setPadding(dp(20), dp(20), dp(20), dp(18));
    hero.addView(Ui.eyebrow(this, "Total net worth  ·  " + db.currency(), MainActivity.ON_DARK));
    TextView netFigure = text(money(now.net()), 36, Color.WHITE, true);
    netFigure.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    netFigure.setLetterSpacing(-0.025f);
    netFigure.setMaxLines(1);
    netFigure.setAutoSizeTextTypeUniformWithConfiguration(
        10, 36, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    hero.addView(netFigure);
    // Assets and liabilities stack (never side by side) so long figures keep the full width.
    LinearLayout summary = col();
    summary.setPadding(dp(14), dp(10), dp(14), dp(10));
    summary.setBackground(Ui.fill(this, 0x1affffff, 14));
    summary.addView(heroStat("Assets", money(now.assets()), Color.WHITE));
    View split = new View(this);
    split.setBackgroundColor(0x26ffffff);
    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 1);
    sp.setMargins(0, dp(6), 0, dp(6));
    summary.addView(split, sp);
    summary.addView(heroStat("Liabilities", money(now.liabilities), MainActivity.ON_DARK_RED));
    LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(-1, -2);
    summaryParams.topMargin = dp(12);
    hero.addView(summary, summaryParams);
    LinearLayout chart = card();
    chart.addView(text("Balance history", 18, INK, true));
    LinearLayout.LayoutParams segment = new LinearLayout.LayoutParams(-1, -2);
    segment.setMargins(0, dp(8), 0, 0);
    chart.addView(
        Ui.segmented(
            this,
            new String[] {"Net worth", "Assets", "Debt"},
            metric,
            i -> {
              metric = i;
              render();
            }),
        segment);
    int[] spans = {6, 12, 24};
    int spanIndex = months == 6 ? 0 : months == 24 ? 2 : 1;
    LinearLayout.LayoutParams segment2 = new LinearLayout.LayoutParams(-1, -2);
    segment2.setMargins(0, dp(8), 0, dp(8));
    chart.addView(
        Ui.segmented(
            this,
            new String[] {"6 months", "12 months", "24 months"},
            spanIndex,
            i -> {
              months = spans[i];
              render();
            }),
        segment2);
    List<WealthStore.Snapshot> timeline = store.timeline(months);
    TextView selected = text("", 13, INK, true);
    java.util.function.IntConsumer show =
        i -> {
          WealthStore.Snapshot s = timeline.get(i);
          selected.setText(
              s.date
                  + (s.missing > 0
                      ? "\nIncomplete history · " + s.missing + " holdings missing"
                      : "  ·  "
                          + money(
                              metric == 1 ? s.assets() : metric == 2 ? s.liabilities : s.net())));
        };
    show.accept(timeline.size() - 1);
    chart.addView(selected);
    chart.addView(
        new WealthChart(this, timeline, db.currency(), metric, show::accept),
        new LinearLayout.LayoutParams(-1, dp(220)));
    chart.addView(
        text(
            "Tap a point to inspect. Gaps indicate incomplete history. Uses recorded balances, not"
                + " investment returns.",
            12,
            MUTED,
            false));
    LinearLayout breakdown = card();
    breakdown.addView(text("Assets & liabilities", 18, INK, true));
    breakdown.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(6)));
    long max = Math.max(1, Math.max(now.assets(), now.liabilities));
    bar(breakdown, "Cash & budget accounts", now.cash, max, ACCENT);
    bar(breakdown, "Investments", now.investments, max, MainActivity.ACCENT_BRIGHT);
    bar(
        breakdown,
        "Estimated property value",
        now.property,
        max,
        AppAppearance.night(this) ? 0xffd6d6d6 : 0xff3d3d3d);
    bar(breakdown, "Other assets", now.other, max, 0xff8f8f8f);
    bar(breakdown, "Total debt", now.liabilities, max, RED);
    LinearLayout holdingsHeading = col();
    holdingsHeading.setPadding(dp(4), dp(12), dp(4), 0);
    holdingsHeading.addView(Ui.eyebrow(this, "Tracked holdings", MUTED));
    content.addView(holdingsHeading);
    content.addView(
        text(
            "Budget accounts are already included. Add only holdings and debts not recorded there."
                + " A property's mortgage belongs to that property, not a second debt entry.",
            13,
            MUTED,
            false));
    content.getChildAt(content.getChildCount() - 1).setPadding(dp(4), dp(2), dp(4), dp(4));
    content.addView(button("+ Add asset or debt", true, () -> edit(null, null)));
    if (store.items().isEmpty()) {
      LinearLayout empty = card();
      empty.addView(text("Start with your bigger balances", 18, INK, true));
      empty.addView(
          text(
              "Add an investment account, a loan, or a home with its estimated value and remaining"
                  + " mortgage.",
              14,
              MUTED,
              false));
    }
    for (WealthStore.Item item : store.items()) {
      WealthStore.Valuation v = store.latest(item, LocalDate.now().toString());
      LinearLayout c = card();
      c.setBackground(
          new RippleDrawable(
              ColorStateList.valueOf(Ui.ripple(false)),
              Ui.card(this),
              Ui.fill(this, Color.BLACK, Ui.RADIUS_CARD)));
      c.addView(Ui.eyebrow(this, label(item.kind), item.kind.equals("debt") ? RED : ACCENT));
      LinearLayout itemHeading = row();
      itemHeading.addView(
          text(item.name, 18, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
      ImageView chevron = new ImageView(this);
      chevron.setImageDrawable(new MainActivity.Glyph(MainActivity.Glyph.RIGHT, MUTED, dp(16)));
      chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      itemHeading.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));
      c.addView(itemHeading);
      if (v != null) {
        long net = item.kind.equals("debt") ? -v.value : v.value - v.debt;
        TextView netText =
            text(
                money(net) + (item.kind.equals("property") ? " equity" : ""),
                24,
                net < 0 ? RED : INK,
                true);
        netText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        netText.setMaxLines(1);
        netText.setAutoSizeTextTypeUniformWithConfiguration(
            10, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        c.addView(netText);
        if (item.kind.equals("property"))
          c.addView(
              text("Value " + money(v.value) + "  ·  Mortgage " + money(v.debt), 12, MUTED, false));
        c.addView(text("Updated " + v.date, 12, MUTED, false));
      }
      c.setContentDescription(
          item.name + ", " + label(item.kind) + ". View history or update balance.");
      c.setFocusable(true);
      c.setClickable(true);
      c.setOnClickListener(w -> details(item));
    }
    content.addView(button("Export valuation history CSV", false, this::export));
    content.addView(
        text(
            "Full backups in Files include these holdings and their history. Valuations are"
                + " estimates entered by you; there are no market feeds or bank connections.",
            12,
            MUTED,
            false));
  }

  private LinearLayout heroStat(String label, String value, int color) {
    LinearLayout c = col();
    TextView l = text(label, 12, MainActivity.ON_DARK, false);
    l.setPadding(0, 0, 0, 0);
    c.addView(l);
    TextView v = text(value, 18, color, true);
    v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    v.setPadding(0, dp(2), 0, 0);
    v.setMaxLines(1);
    v.setAutoSizeTextTypeUniformWithConfiguration(
        10, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    c.addView(v, new LinearLayout.LayoutParams(-1, -2));
    return c;
  }

  private void bar(LinearLayout parent, String label, long amount, long max, int color) {
    LinearLayout r = row();
    r.setOrientation(LinearLayout.VERTICAL);
    LinearLayout labelRow = row();
    View dot = new View(this);
    dot.setBackground(background(color, 99));
    LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(8), dp(8));
    dotParams.setMarginEnd(dp(8));
    labelRow.addView(dot, dotParams);
    labelRow.addView(text(label, 13, MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
    r.addView(labelRow, new LinearLayout.LayoutParams(-1, -2));
    TextView value = text(money(amount), 15, INK, true);
    value.setPadding(dp(16), 0, 0, dp(2));
    r.addView(value);
    parent.addView(r);
    FrameLayout track = new FrameLayout(this);
    track.setBackground(background(LINE, 99));
    View fill = new View(this);
    fill.setBackground(background(color, 99));
    track.addView(fill, new FrameLayout.LayoutParams(0, dp(8)));
    track.addOnLayoutChangeListener(
        (v, l, t, rr, b, ol, ot, or, ob) -> {
          android.view.ViewGroup.LayoutParams p = fill.getLayoutParams();
          int width = (int) ((rr - l) * (double) amount / max);
          if (p.width != width) {
            p.width = width;
            fill.setLayoutParams(p);
          }
        });
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(8));
    p.setMargins(0, dp(4), 0, dp(14));
    parent.addView(track, p);
  }

  private String label(String kind) {
    switch (kind) {
      case "investment":
        return "Investment";
      case "property":
        return "Property";
      case "debt":
        return "Debt";
      default:
        return "Other asset";
    }
  }

  private EditText field(LinearLayout form, String label, String value, boolean number) {
    TextView l = text(label, 13, MUTED, true);
    l.setPadding(0, dp(12), 0, dp(6));
    form.addView(l);
    EditText e = new EditText(this);
    Ui.noLearning(e);
    e.setId(View.generateViewId());
    l.setLabelFor(e.getId());
    e.setText(value);
    e.setTextSize(16);
    e.setTextColor(INK);
    e.setSingleLine(true);
    e.setMinHeight(dp(48));
    e.setPadding(dp(14), dp(10), dp(14), dp(10));
    e.setBackground(Ui.input(this));
    if (number)
      e.setInputType(
          android.text.InputType.TYPE_CLASS_NUMBER
              | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
    form.addView(e);
    return e;
  }

  private void dialog(String title, LinearLayout body, String save, Runnable action) {
    ScrollView scroll = new ScrollView(this);
    body.setPadding(dp(20), dp(8), dp(20), dp(20));
    scroll.addView(body);
    AlertDialog d =
        new Ui.Alert(this)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(save, null)
            .create();
    d.setOnShowListener(
        x ->
            d.getButton(-1)
                .setOnClickListener(
                    v -> {
                      try {
                        action.run();
                        d.dismiss();
                      } catch (Exception ex) {
                        error(ex);
                      }
                    }));
    d.show();
  }

  private void edit(WealthStore.Item item, WealthStore.Valuation historical) {
    LinearLayout form = col();
    EditText name = item == null ? field(form, "Name", "", false) : null;
    Spinner type = new Spinner(this);
    String[] kinds = {"investment", "property", "debt", "asset"};
    type.setAdapter(
        new ArrayAdapter<>(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            new String[] {"Investment", "Property", "Debt", "Other asset"}));
    type.setMinimumHeight(dp(48));
    if (item == null) {
      TextView typeLabel = text("Type", 13, MUTED, true);
      typeLabel.setPadding(0, dp(12), 0, dp(6));
      form.addView(typeLabel);
      form.addView(type);
    } else type.setSelection(Arrays.asList(kinds).indexOf(item.kind));
    WealthStore.Valuation current =
        historical != null
            ? historical
            : item == null ? null : store.latest(item, LocalDate.now().toString());
    EditText date =
        field(
            form,
            "Valuation date (YYYY-MM-DD)",
            historical == null ? LocalDate.now().toString() : historical.date,
            false);
    EditText value =
        field(
            form,
            "Value / balance owed (positive amount)",
            current == null ? "" : Finance.decimal(current.value),
            true);
    LinearLayout mortgage = col();
    EditText loan =
        field(
            mortgage,
            "Remaining mortgage balance",
            current == null ? "0.00" : Finance.decimal(current.debt),
            true);
    form.addView(mortgage);
    mortgage.setVisibility(
        kinds[type.getSelectedItemPosition()].equals("property") ? View.VISIBLE : View.GONE);
    type.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(android.widget.AdapterView<?> p) {}

          public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
            mortgage.setVisibility(kinds[pos].equals("property") ? View.VISIBLE : View.GONE);
          }
        });
    EditText note =
        field(form, "Note / valuation source", current == null ? "" : current.note, false);
    form.addView(
        text(
            "One record per date; saving the same date replaces it. For a property, enter its full"
                + " estimated value and outstanding mortgage. Equity is calculated automatically.",
            13,
            MUTED,
            false));
    form.getChildAt(form.getChildCount() - 1).setPadding(0, dp(14), 0, 0);
    dialog(
        item == null ? "Add asset or debt" : "Update " + item.name,
        form,
        "Save",
        () -> {
          String kind = item == null ? kinds[type.getSelectedItemPosition()] : item.kind;
          WealthStore.Valuation v =
              new WealthStore.Valuation(
                  Finance.date(date.getText().toString(), "uuuu-MM-dd"),
                  Finance.cents(value.getText().toString(), false),
                  kind.equals("property") ? Finance.cents(loan.getText().toString(), false) : 0,
                  note.getText().toString());
          if (item == null) store.add(name.getText().toString(), kind, v);
          else store.record(item, v);
          render();
        });
  }

  private void details(WealthStore.Item item) {
    LinearLayout body = col();
    body.setPadding(dp(20), dp(8), dp(20), dp(20));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(body);
    AlertDialog dialog =
        new Ui.Alert(this)
            .setTitle(item.name)
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create();
    body.addView(
        button(
            "Update value",
            true,
            () -> {
              dialog.dismiss();
              edit(item, null);
            }));
    body.addView(text("Valuation history · tap to correct", 13, MUTED, false));
    for (WealthStore.Valuation value : store.history(item)) {
      long net = item.kind.equals("debt") ? -value.value : value.value - value.debt;
      Button entry =
          button(
              value.date + "  ·  " + money(net),
              false,
              () -> {
                dialog.dismiss();
                edit(item, value);
              });
      body.addView(entry);
      if (!value.note.isEmpty()) body.addView(text(value.note, 12, MUTED, false));
    }
    body.addView(
        button(
            "Delete holding & history",
            false,
            () ->
                new Ui.Alert(this)
                    .setTitle("Delete " + item.name + "?")
                    .setMessage(
                        "This deletes all its valuations and changes historical net-worth totals."
                            + " It cannot be undone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(
                        "Delete",
                        (d, w) -> {
                          store.remove(item);
                          dialog.dismiss();
                          render();
                        })
                    .show()));
    dialog.show();
  }

  private void export() {
    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    i.setType("text/csv");
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.putExtra(Intent.EXTRA_TITLE, "thank-me-later-valuations.csv");
    startActivityForResult(i, 20);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != 20 || result != RESULT_OK || data == null || data.getData() == null) return;
    try (OutputStream out = getContentResolver().openOutputStream(data.getData(), "wt")) {
      if (out == null) throw new java.io.IOException("Could not open the export file.");
      out.write(store.csv().getBytes(StandardCharsets.UTF_8));
      AppLock.notice(this, "Valuation history exported");
    } catch (Exception ex) {
      error(ex);
    }
  }

  private void error(Exception ex) {
    new Ui.Alert(this)
        .setTitle("Check your entry")
        .setMessage(ex.getMessage())
        .setPositiveButton("OK", null)
        .show();
  }
}
