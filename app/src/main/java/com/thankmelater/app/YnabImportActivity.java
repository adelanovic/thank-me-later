package com.thankmelater.app;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.InputStream;
import java.util.*;

/** File-only migration: the system picker grants access only to the selected exports. */
public final class YnabImportActivity extends Activity {
  private LinearLayout content, page;
  private YnabImport.Sources source;
  private final Map<String, Spinner> types = new LinkedHashMap<>();
  /** Account type choices as "budget treatment/type", shown with the labels below. */
  private static final String[] KINDS = {
    "budget/checking",
    "budget/savings",
    "budget/credit_card",
    "budget/cash",
    "budget/other",
    "debt/loan",
    "debt/mortgage",
    "investment/investment",
    "asset/other"
  };
  private static final String[] KIND_LABELS = {
    "Checking",
    "Savings",
    "Credit card",
    "Cash",
    "Other budget account",
    "Loan · tracking",
    "Mortgage · tracking",
    "Investment · tracking",
    "Other asset · tracking"
  };

  /** A first guess from the account's name; the owner confirms every one. */
  static String guessKind(String account) {
    String n = account.toLowerCase(java.util.Locale.ROOT);
    if (n.contains("mortgage")) return "debt/mortgage";
    if (n.contains("loan")) return "debt/loan";
    if (n.matches(".*(invest|brokerage|401k|401\\(k\\)|\\bira\\b|roth|stock).*"))
      return "investment/investment";
    if (n.matches(".*(visa|mastercard|amex|discover|credit|card).*")) return "budget/credit_card";
    if (n.contains("saving") || n.contains("hysa")) return "budget/savings";
    if (n.contains("cash") || n.contains("wallet")) return "budget/cash";
    return "budget/checking";
  }
  private Spinner dates;
  private CheckBox comma, assignments;
  private boolean busy;
  private final Map<String, String> selectedKinds = new LinkedHashMap<>();
  private int selectedDate;
  private boolean decimalComma;
  private boolean includeAssignments = true;

  private static final class ImportState {
    YnabImport.Sources source;
    Map<String, String> kinds;
    int date;
    boolean comma, assignments;
  }

  @Override
  public void onCreate(Bundle saved) {
    AppAppearance.apply(this);
    super.onCreate(saved);
    if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    ImportState retained = (ImportState) getLastNonConfigurationInstance();
    if (retained != null) {
      source = retained.source;
      selectedKinds.putAll(retained.kinds);
      selectedDate = retained.date;
      decimalComma = retained.comma;
      includeAssignments = retained.assignments;
    }
    configure();
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    if (dates != null) {
      selectedDate = dates.getSelectedItemPosition();
      decimalComma = comma.isChecked();
      includeAssignments = assignments.isChecked();
      for (Map.Entry<String, Spinner> e : types.entrySet())
        selectedKinds.put(e.getKey(), KINDS[e.getValue().getSelectedItemPosition()]);
    }
    ImportState state = new ImportState();
    state.source = source;
    state.kinds = new LinkedHashMap<>(selectedKinds);
    state.date = selectedDate;
    state.comma = decimalComma;
    state.assignments = includeAssignments;
    return state;
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private void screen(String title) {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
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
    root.addView(
        Ui.backBar(
            this,
            "Files",
            () -> {
              if (!busy) finish();
            }));
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    page = new LinearLayout(this);
    page.setOrientation(LinearLayout.VERTICAL);
    page.setPadding(dp(16), 0, dp(16), dp(28));
    scroll.addView(page);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);
    root.requestApplyInsets();
    content = page;
    LinearLayout heading = new LinearLayout(this);
    heading.setOrientation(LinearLayout.VERTICAL);
    heading.setPadding(dp(4), 0, dp(4), dp(6));
    heading.addView(Ui.eyebrow(this, "Migrate from YNAB · on this device", MainActivity.MUTED));
    TextView t = new TextView(this);
    t.setText(title);
    t.setTextSize(28);
    t.setTypeface(Ui.medium());
    t.setLetterSpacing(-0.02f);
    t.setTextColor(MainActivity.INK);
    t.setPadding(0, dp(2), 0, 0);
    if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
    heading.addView(t);
    page.addView(heading);
  }

  /** Starts an outlined card; following text/controls go inside it until {@link #endCard}. */
  private LinearLayout card(String eyebrow, int fill, int eyebrowColor) {
    LinearLayout c = new LinearLayout(this);
    c.setOrientation(LinearLayout.VERTICAL);
    c.setPadding(dp(18), dp(14), dp(18), dp(14));
    if (fill == MainActivity.SURFACE) c.setBackground(Ui.card(this));
    else c.setBackground(Ui.fill(this, fill, Ui.RADIUS_CARD));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.setMargins(0, dp(6), 0, dp(6));
    page.addView(c, lp);
    if (eyebrow != null) c.addView(Ui.eyebrow(this, eyebrow, eyebrowColor));
    content = c;
    return c;
  }

  private LinearLayout card(String eyebrow) {
    return card(eyebrow, MainActivity.SURFACE, MainActivity.MUTED);
  }

  private void endCard() {
    content = page;
  }

  private void text(String value, int size, int color) {
    TextView v = new TextView(this);
    v.setText(value);
    v.setTextSize(size);
    v.setTextColor(color);
    v.setLineSpacing(0, 1.12f);
    v.setPadding(content == page ? dp(4) : 0, dp(6), content == page ? dp(4) : 0, dp(6));
    content.addView(v);
  }

  private Button button(String label, Runnable action) {
    return button(label, true, action);
  }

  private Button button(String label, boolean primary, Runnable action) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextSize(15);
    b.setTypeface(Ui.medium());
    b.setTextColor(primary ? MainActivity.ON_ACCENT : MainActivity.ACCENT);
    b.setBackground(
        Ui.pressable(
            this,
            primary ? MainActivity.ACCENT_FILL : MainActivity.ACCENT_SOFT,
            Ui.RADIUS_CONTROL,
            primary));
    b.setMinHeight(dp(52));
    b.setStateListAnimator(null);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.setMargins(0, dp(8), 0, dp(8));
    content.addView(b, lp);
    b.setOnClickListener(
        v -> {
          if (!busy) action.run();
        });
    return b;
  }

  /** Account name, its type and the full balance, stacked so long figures never clip. */
  private void balance(String account, String kind, long cents) {
    if (content.getChildCount() > 1) {
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
      lp.setMargins(0, dp(4), 0, dp(4));
      content.addView(Ui.hairline(this), lp);
    }
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.VERTICAL);
    row.setPadding(0, dp(6), 0, dp(6));
    TextView name = new TextView(this);
    name.setText(account);
    name.setTextSize(16);
    name.setTypeface(Ui.medium());
    name.setTextColor(MainActivity.INK);
    row.addView(name);
    TextView type = new TextView(this);
    type.setText(kind.equals("budget") ? "Budget account" : "Tracking · " + kind);
    type.setTextSize(13);
    type.setTextColor(MainActivity.MUTED);
    row.addView(type);
    TextView amount = new TextView(this);
    amount.setText(Finance.decimal(cents));
    amount.setTextSize(18);
    amount.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
    amount.setFontFeatureSettings("tnum");
    amount.setTextColor(cents < 0 ? MainActivity.RED : MainActivity.INK);
    amount.setMaxLines(1);
    amount.setAutoSizeTextTypeUniformWithConfiguration(
        10, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    row.addView(amount, new LinearLayout.LayoutParams(-1, -2));
    content.addView(row);
  }

  private Spinner choice(String label, String[] options) {
    TextView heading = new TextView(this);
    heading.setText(label);
    heading.setTextColor(MainActivity.INK);
    heading.setTextSize(15);
    heading.setTypeface(Ui.medium());
    heading.setPadding(0, dp(12), 0, dp(2));
    content.addView(heading);
    Spinner s = new Spinner(this);
    s.setId(View.generateViewId());
    heading.setLabelFor(s.getId());
    s.setMinimumHeight(dp(48));
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    s.setAdapter(adapter);
    content.addView(s);
    return s;
  }

  private CheckBox check(String label, boolean selected) {
    CheckBox c = new CheckBox(this);
    c.setText(label);
    c.setTextColor(MainActivity.INK);
    c.setMinHeight(dp(48));
    c.setTextSize(15);
    c.setButtonTintList(android.content.res.ColorStateList.valueOf(MainActivity.ACCENT));
    c.setChecked(selected);
    content.addView(c);
    return c;
  }

  private void configure() {
    screen("Import from YNAB");
    types.clear();
    text(
        "Export your complete plan from YNAB on a computer. Choose its ZIP, or select both the"
            + " Register and Plan/Budget CSV or TSV files. Files are processed on this device; no"
            + " YNAB login or connection is used.",
        14,
        MainActivity.MUTED);
    button(
        source == null ? "Choose YNAB export" : "Choose a different export",
        source == null,
        () -> {
          Intent intent =
              new Intent(Intent.ACTION_OPEN_DOCUMENT)
                  .setType("*/*")
                  .addCategory(Intent.CATEGORY_OPENABLE);
          intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
          startActivityForResult(intent, 1);
        });
    if (source == null) return;
    if (source.register == null) {
      card("Can’t continue", MainActivity.RED_SOFT, MainActivity.RED);
      text(
          "No register found. Select the complete ZIP or include the Register file.",
          15,
          MainActivity.RED);
      endCard();
      return;
    }
    card("Export found");
    text(
        (source.register.size() - 1)
            + " register rows · "
            + (source.plan == null ? "no plan file" : "plan file included"),
        16,
        MainActivity.INK);
    endCard();
    card("Format");
    dates =
        choice(
            "Dates in this export",
            new String[] {"Month / day / year", "Day / month / year", "Year-month-day"});
    dates.setSelection(selectedDate);
    comma = check("Amounts use a decimal comma (1.234,56)", decimalComma);
    assignments =
        check("Import monthly assigned amounts", source.plan != null && includeAssignments);
    assignments.setEnabled(source.plan != null);
    endCard();
    card("Account types");
    text(
        "YNAB exports don’t include account types, so each one is guessed from its name. Check"
            + " them: loans, mortgages and investments are tracked outside your budget, while"
            + " credit cards used for spending stay in it. Don’t add a separate holding for an"
            + " account imported here.",
        14,
        MainActivity.MUTED);
    for (String account : source.accounts())
      types.put(
          account,
          choice(account, KIND_LABELS));
    for (Map.Entry<String, Spinner> e : types.entrySet()) {
      int index = Arrays.asList(KINDS).indexOf(selectedKinds.get(e.getKey()));
      if (index < 0) index = Arrays.asList(KINDS).indexOf(guessKind(e.getKey()));
      e.getValue().setSelection(Math.max(0, index));
    }
    endCard();
    button(
        "Review import",
        () -> {
          Map<String, String> kinds = new LinkedHashMap<>();
          for (Map.Entry<String, Spinner> e : types.entrySet())
            kinds.put(e.getKey(), KINDS[e.getValue().getSelectedItemPosition()]);
          String pattern =
              new String[] {"M/d/uuuu", "d/M/uuuu", "uuuu-MM-dd"}[dates.getSelectedItemPosition()];
          selectedKinds.clear();
          selectedKinds.putAll(kinds);
          selectedDate = dates.getSelectedItemPosition();
          decimalComma = comma.isChecked();
          includeAssignments = assignments.isChecked();
          busy = true;
          text("Preparing review…", 16, MainActivity.MUTED);
          new Thread(
                  () -> {
                    try {
                      YnabImport.Preview p =
                          YnabImport.preview(
                              source, pattern, decimalComma, kinds, includeAssignments);
                      runOnUiThread(
                          () -> {
                            busy = false;
                            if (!isDestroyed() && !isFinishing()) review(p);
                          });
                    } catch (Exception ex) {
                      runOnUiThread(
                          () -> {
                            busy = false;
                            if (!isDestroyed() && !isFinishing()) {
                              configure();
                              error(ex);
                            }
                          });
                    }
                  },
                  "ynab-review")
              .start();
        });
  }

  private void review(YnabImport.Preview p) {
    screen("Review YNAB import");
    card("What will be imported");
    text(
        p.entries.size()
            + " transactions · "
            + p.transferPairs
            + " linked transfers\n"
            + p.categories.size()
            + " categories · "
            + p.allocations.size()
            + " monthly assignments",
        16,
        MainActivity.INK);
    endCard();
    card("Ending account balances");
    for (Map.Entry<String, Long> e : p.balances.entrySet())
      balance(e.getKey(), String.valueOf(p.accountKinds.get(e.getKey())), e.getValue());
    endCard();
    if (!p.warnings.isEmpty()) {
      card("Good to know");
      for (String warning : p.warnings) text(warning, 14, MainActivity.MUTED);
      endCard();
    }
    if (!p.errors.isEmpty()) {
      card(
          p.errors.size() + " errors — nothing will be saved",
          MainActivity.RED_SOFT,
          MainActivity.RED);
      for (String error : p.errors.subList(0, Math.min(20, p.errors.size())))
        text(error, 14, MainActivity.RED);
      endCard();
      button("Change import options", false, this::configure);
      return;
    }
    text(
        "This creates new accounts. Existing account names or monthly assignments are never"
            + " overwritten. Save a full backup from Files before migrating if you already have"
            + " data.",
        14,
        MainActivity.MUTED);
    CheckBox checked = check("I checked account types and ending balances", false);
    Button save =
        button(
            "Import " + p.entries.size() + " transactions",
            () -> {
              if (!checked.isChecked()) return;
              busy = true;
              text("Saving import…", 16, MainActivity.MUTED);
              new Thread(
                      () -> {
                        try (BudgetDb db = new BudgetDb(getApplicationContext())) {
                          try {
                            Snapshots.take(getApplicationContext(), db, "before-import");
                          } catch (Exception ignored) {
                            // The import still runs; a snapshot is a convenience.
                          }
                          YnabImport.commit(db, p);
                          runOnUiThread(
                              () -> {
                                busy = false;
                                if (!isDestroyed() && !isFinishing()) {
                                  // Held until unlocked if the app locked during the save.
                                  AppLock.notice(this, "YNAB import saved");
                                  finish();
                                }
                              });
                        } catch (Exception ex) {
                          runOnUiThread(
                              () -> {
                                busy = false;
                                if (!isDestroyed() && !isFinishing()) error(ex);
                              });
                        }
                      },
                      "ynab-save")
                  .start();
            });
    save.setEnabled(false);
    save.setAlpha(0.5f);
    checked.setOnCheckedChangeListener(
        (b, on) -> {
          save.setEnabled(on);
          save.setAlpha(on ? 1f : 0.5f);
        });
    button("Change import options", false, this::configure);
  }

  private void error(Exception ex) {
    new Ui.Alert(this)
        .setTitle("Import needs attention")
        .setMessage(ex.getMessage())
        .setPositiveButton("OK", null)
        .show();
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != 1 || result != RESULT_OK || data == null) return;
    List<Uri> uris = new ArrayList<>();
    if (data.getClipData() != null) {
      for (int i = 0; i < data.getClipData().getItemCount(); i++)
        uris.add(data.getClipData().getItemAt(i).getUri());
    } else if (data.getData() != null) uris.add(data.getData());
    if (uris.size() > 2) {
      error(new IllegalArgumentException("Choose one ZIP or up to two CSV/TSV files."));
      return;
    }
    busy = true;
    text("Reading export…", 16, MainActivity.MUTED);
    new Thread(
            () -> {
              try {
                YnabImport.Sources loaded = new YnabImport.Sources();
                for (Uri uri : uris)
                  try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new java.io.IOException("Cannot open file.");
                    loaded.add(input);
                  }
                runOnUiThread(
                    () -> {
                      busy = false;
                      if (isDestroyed() || isFinishing()) return;
                      source = loaded;
                      configure();
                    });
              } catch (Exception ex) {
                runOnUiThread(
                    () -> {
                      busy = false;
                      if (!isDestroyed() && !isFinishing()) {
                        configure();
                        error(ex);
                      }
                    });
              }
            },
            "ynab-file-reader")
        .start();
  }
}
