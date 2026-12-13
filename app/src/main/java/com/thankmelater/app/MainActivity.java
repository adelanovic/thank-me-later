package com.thankmelater.app;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import com.thankmelater.app.Finance.Entry;
import java.io.*;
import java.nio.charset.*;
import java.text.NumberFormat;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class MainActivity extends Activity {
  // Palette — shared with other screens. Live values are set in AppAppearance.apply().
  static int INK = 0xff24160e, // primary text
      INK_2 = 0xff7c2d0e, // hero gradient end (burnt sienna)
      MUTED = 0xff6b5a4e, // secondary text (≥4.5:1 on SURFACE and BG)
      LINE = 0xffece2d8, // hairlines, outlines
      BG = 0xfffaf5f0, // app background (warm paper)
      SURFACE = 0xffffffff, // grouped lists, nav bar
      ACCENT = 0xffc2410c, // links, tonal button text, active state (ink-coloured)
      ACCENT_BRIGHT =
          0xfff76707, // gold: decorative only (meters, chart fill, highlights)
      ACCENT_SOFT = 0xffffeddf, // tonal fills, selected nav pill
      RED = 0xffb4234a, // negative / overspent / debt
      RED_SOFT = 0xfffce8ee,
      AMBER = 0xff8a6100, // needs attention (ochre)
      AMBER_SOFT = 0xfffff4d1,
      ON_DARK = 0xffebcbb4, // secondary text on INK hero
      ON_DARK_RED = 0xffffa3b4,
      ON_DARK_ACCENT = 0xffffb577;
  static int GREEN = 0xff16733d, GREEN_SOFT = 0xffe5f5eb;
  static int CHART_IN = 0xff2a78d6, CHART_OUT = 0xffeb6834;
  static int HERO = 0xff2a170d; // headline background (black)
  static int ACCENT_FILL = 0xffc2410c, ON_ACCENT = 0xffffffff;
  private static final int PRIMARY = 0, TONAL = 1, GHOST = 2, LIGHT = 3, GLASS = 4;
  private static final int IMPORT = 10, RESTORE = 11, EXPORT = 12, BACKUP = 13;
  private BudgetDb db;
  private LinearLayout content;
  private int tab = 0;
  private YearMonth month = YearMonth.now();
  private String search = "";
  private String searchDraft = null;
  private String accountFilter = "";
  private String categoryFilter = "";
  private boolean filterMonth;
  private boolean onlyUncategorized = false;
  /**
   * Set when a report figure opens Activity: only the transactions behind that figure, from {@code
   * reportFrom} to {@code reportTo}, counted the way the report counts them.
   */
  private String reportFrom = "", reportTo = "", reportCategory = "", reportPayee = "";
  /** For a category: {@link ReportData#SPENDING} or {@link ReportData#REFUNDS}, the card tapped. */
  private String reportPart = "";
  private String importText = "";
  private ScrollView scroll;
  private int renderedTab = -1;
  /** The day the screen was drawn for: "Today", the header date and balances depend on it. */
  private LocalDate renderedDay;
  /** Activity rows that stand for a whole split transaction, keyed by identity. */
  private final Set<Entry> mergedRows = Collections.newSetFromMap(new IdentityHashMap<>());
  private final Map<String, Integer> splitSizes = new HashMap<>();

  @Override
  public void onCreate(Bundle state) {
    AppAppearance.apply(this);
    super.onCreate(state);
    db = new BudgetDb(this);
    if (state != null) {
      tab = state.getInt("tab");
      month = YearMonth.parse(state.getString("month", month.toString()));
      search = state.getString("search", "");
      accountFilter = state.getString("accountFilter", "");
      categoryFilter = state.getString("categoryFilter", "");
      filterMonth = state.getBoolean("filterMonth");
      onlyUncategorized = state.getBoolean("onlyUncategorized");
      reportFrom = state.getString("reportFrom", "");
      reportTo = state.getString("reportTo", "");
      reportCategory = state.getString("reportCategory", "");
      reportPayee = state.getString("reportPayee", "");
      reportPart = state.getString("reportPart", "");
    }
    // Release builds block screenshots/recents previews; debuggable builds allow emulator review.
    if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    render();
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putInt("tab", tab);
    out.putString("month", month.toString());
    out.putString("search", search);
    out.putString("accountFilter", accountFilter);
    out.putString("categoryFilter", categoryFilter);
    out.putBoolean("filterMonth", filterMonth);
    out.putBoolean("onlyUncategorized", onlyUncategorized);
    out.putString("reportFrom", reportFrom);
    out.putString("reportTo", reportTo);
    out.putString("reportCategory", reportCategory);
    out.putString("reportPayee", reportPayee);
    out.putString("reportPart", reportPart);
  }

  @Override
  public void onBackPressed() {
    // Back returns to Overview first, then leaves the app.
    if (tab != 0) {
      tab = 0;
      render();
    } else super.onBackPressed();
  }

  @Override
  protected void onStart() {
    super.onStart();
    Snapshots.daily(this, db);
    try {
      int posted = db.postDueRecurring(LocalDate.now().toString());
      if (posted > 0 || !LocalDate.now().equals(renderedDay)) render();
      if (posted > 0) {
        // Held until unlocked when the lock screen is up (see notice).
        notice(
            posted == 1
                ? "Entered 1 recurring transaction."
                : "Entered " + posted + " recurring transactions.");
      }
    } catch (RuntimeException ex) {
      error(ex);
    }
  }

  @Override
  protected void onStop() {
    super.onStop();
    android.content.SharedPreferences prefs = getPreferences(0);
    String uri = prefs.getString(MasterSave.URI, "");
    if (!prefs.getBoolean("auto_master", false) || uri.isEmpty()) return;
    long entries = db.scalar("SELECT COUNT(*) FROM entries");
    String csv = entries == 0 ? "" : db.masterCsv();
    if (!MasterSave.needsWrite(prefs, csv, entries, System.currentTimeMillis())) return;
    // Cloud file providers can be slow, so write off the main thread, in the one queue every
    // master write uses. Android may stop the app before it finishes; Files then says so.
    MasterSave.request(prefs, uri, csv, masterWriter(), System.currentTimeMillis(), null);
  }

  private MasterSave.Writer masterWriter() {
    Context app = getApplicationContext();
    return (u, text) -> writeVerified(app, Uri.parse(u), text);
  }

  /** Runs {@code then} on the main thread once a write is done, if this screen is still up. */
  private MasterSave.Done onScreen(java.util.function.Consumer<MasterSave.Outcome> then) {
    return outcome ->
        runOnUiThread(
            () -> {
              if (isFinishing() || isDestroyed()) return;
              then.accept(outcome);
            });
  }

  /** What a finished write of a file means for the owner, in one sentence. */
  static String savedMessage(boolean checked) {
    return checked
        ? "Saved and checked."
        : "Saved, but this location can't be read back to check it. Choose another location if"
            + " you can.";
  }

  private void savedOffDevice() {
    getPreferences(0).edit().putLong("last_offsite", System.currentTimeMillis()).apply();
  }

  @Override
  protected void onDestroy() {
    db.close();
    super.onDestroy();
  }

  // ───────────────────────── Icons ─────────────────────────

  /** Stroke icons drawn on a 24-unit grid; no image assets or libraries. */
  static final class Glyph extends Drawable {
    static final int OVERVIEW = 0,
        BUDGET = 1,
        ACTIVITY = 2,
        FILES = 3,
        PLUS = 4,
        TRANSFER = 5,
        LEFT = 6,
        RIGHT = 7,
        SEARCH = 8,
        IMPORT = 9,
        EXPORT = 10,
        SYNC = 11,
        ARCHIVE = 12,
        RESTORE = 13,
        COIN = 14,
        SHIELD = 15,
        ALERT = 16,
        CHART = 17,
        UP = 18,
        DOWN = 19;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int size;
    private final boolean mirror;

    Glyph(int kind, int color, int sizePx) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setStrokeJoin(Paint.Join.ROUND);
      paint.setStrokeWidth(1.8f);
      paint.setColor(color);
      size = sizePx;
      mirror = kind == RESTORE;
      build(kind == RESTORE ? SYNC : kind);
    }

    private void line(float... p) {
      path.moveTo(p[0], p[1]);
      for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
    }

    private void build(int kind) {
      Path.Direction cw = Path.Direction.CW;
      switch (kind) {
        case OVERVIEW:
          path.addRoundRect(3.5f, 3.5f, 10.5f, 10.5f, 2, 2, cw);
          path.addRoundRect(13.5f, 3.5f, 20.5f, 10.5f, 2, 2, cw);
          path.addRoundRect(3.5f, 13.5f, 10.5f, 20.5f, 2, 2, cw);
          path.addRoundRect(13.5f, 13.5f, 20.5f, 20.5f, 2, 2, cw);
          break;
        case BUDGET:
          path.addCircle(12, 12, 8.5f, cw);
          line(12, 12, 12, 3.5f);
          line(12, 12, 19.4f, 16.2f);
          break;
        case ACTIVITY:
          line(9, 6, 20.5f, 6);
          line(9, 12, 20.5f, 12);
          line(9, 18, 20.5f, 18);
          path.addCircle(4.5f, 6, 0.6f, cw);
          path.addCircle(4.5f, 12, 0.6f, cw);
          path.addCircle(4.5f, 18, 0.6f, cw);
          break;
        case FILES:
          line(3.5f, 6, 9, 6, 11, 8.5f, 20.5f, 8.5f, 20.5f, 19, 3.5f, 19);
          path.close();
          break;
        case PLUS:
          line(12, 5, 12, 19);
          line(5, 12, 19, 12);
          break;
        case TRANSFER:
          line(4, 8, 20, 8);
          line(16, 4, 20, 8, 16, 12);
          line(20, 16, 4, 16);
          line(8, 12, 4, 16, 8, 20);
          break;
        case LEFT:
          line(15, 5, 8, 12, 15, 19);
          break;
        case RIGHT:
          line(9, 5, 16, 12, 9, 19);
          break;
        case UP:
          line(5, 15, 12, 8, 19, 15);
          break;
        case DOWN:
          line(5, 9, 12, 16, 19, 9);
          break;
        case SEARCH:
          path.addCircle(10.5f, 10.5f, 6.5f, cw);
          line(15.5f, 15.5f, 20.5f, 20.5f);
          break;
        case IMPORT:
          line(12, 3.5f, 12, 14.5f);
          line(7.5f, 10, 12, 14.5f, 16.5f, 10);
          line(4, 15, 4, 20, 20, 20, 20, 15);
          break;
        case EXPORT:
          line(12, 14.5f, 12, 3.5f);
          line(7.5f, 8, 12, 3.5f, 16.5f, 8);
          line(4, 15, 4, 20, 20, 20, 20, 15);
          break;
        case SYNC:
          path.addArc(new RectF(4, 4, 20, 20), 20, 290);
          line(13.6f, 6.2f, 17.1f, 5.9f, 16.8f, 2.3f);
          break;
        case ARCHIVE:
          path.addRoundRect(3.5f, 4, 20.5f, 9, 1.5f, 1.5f, cw);
          line(5, 9, 5, 20, 19, 20, 19, 9);
          line(10, 13, 14, 13);
          break;
        case COIN:
          path.addCircle(12, 12, 8.5f, cw);
          path.addCircle(12, 12, 4.5f, cw);
          break;
        case SHIELD:
          path.moveTo(12, 3);
          path.lineTo(19.5f, 6);
          path.lineTo(19.5f, 11.5f);
          path.cubicTo(19.5f, 16, 16.5f, 19.2f, 12, 21);
          path.cubicTo(7.5f, 19.2f, 4.5f, 16, 4.5f, 11.5f);
          path.lineTo(4.5f, 6);
          path.close();
          line(8.8f, 12, 11, 14.2f, 15.3f, 9.8f);
          break;
        case ALERT:
          path.addCircle(12, 12, 8.5f, cw);
          line(12, 7.5f, 12, 12.8f);
          path.addCircle(12, 16.2f, 0.5f, cw);
          break;
        case CHART:
          line(3.5f, 20.5f, 20.5f, 20.5f);
          line(4, 15.5f, 9, 10.5f, 13, 13.5f, 20, 5.5f);
          line(15.5f, 5.5f, 20, 5.5f, 20, 10);
          break;
        default:
          break;
      }
    }

    @Override
    public void draw(Canvas canvas) {
      Rect b = getBounds();
      float s = b.width() / 24f;
      canvas.save();
      canvas.translate(b.left, b.top);
      if (mirror) {
        canvas.translate(b.width(), 0);
        canvas.scale(-s, s);
      } else canvas.scale(s, s);
      canvas.drawPath(path, paint);
      canvas.restore();
    }

    @Override
    public int getIntrinsicWidth() {
      return size;
    }

    @Override
    public int getIntrinsicHeight() {
      return size;
    }

    @Override
    public void setAlpha(int alpha) {
      paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
      paint.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
      return PixelFormat.TRANSLUCENT;
    }
  }

  // ───────────────────────── View kit ─────────────────────────

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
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

  private static Typeface medium() {
    return Typeface.create("sans-serif-medium", Typeface.NORMAL);
  }

  private TextView text(String value, int size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setLineSpacing(0, 1.12f);
    return t;
  }

  private TextView strong(String value, int size, int color) {
    TextView t = text(value, size, color);
    t.setTypeface(medium());
    return t;
  }

  /** Tabular, tight-tracked numerals for money. */
  private TextView figure(String value, int size, int color) {
    TextView t = text(value, size, color);
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    t.setFontFeatureSettings("tnum");
    t.setLetterSpacing(size >= 24 ? -0.025f : -0.01f);
    t.setMaxLines(1);
    t.setHorizontallyScrolling(false);
    t.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_SP);
    t.setLineSpacing(0, 1f);
    return t;
  }

  private TextView eyebrow(String value, int color) {
    TextView t = strong(value.toUpperCase(Locale.getDefault()), 11, color);
    t.setLetterSpacing(0.09f);
    return t;
  }

  private TextView single(TextView t) {
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
    return t;
  }

  private GradientDrawable bg(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private Drawable pressable(int fill, int radius, boolean onDark) {
    GradientDrawable mask = bg(Color.BLACK, radius);
    return new RippleDrawable(ColorStateList.valueOf(Ui.ripple(fill, onDark)), bg(fill, radius), mask);
  }

  private void clickable(View v, Runnable action) {
    v.setClickable(true);
    v.setFocusable(true);
    v.setOnClickListener(x -> action.run());
  }

  private Button button(String label, Runnable action) {
    return button(label, -1, TONAL, action);
  }

  private Button button(String label, int icon, int style, Runnable action) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTypeface(medium());
    b.setTextSize(15);
    b.setLetterSpacing(0f);
    int fill, fg;
    switch (style) {
      case PRIMARY:
        fill = ACCENT_FILL;
        fg = ON_ACCENT;
        break;
      case GHOST:
        fill = Color.TRANSPARENT;
        fg = ACCENT;
        break;
      case LIGHT:
        fill = Color.WHITE;
        fg = HERO;
        break;
      case GLASS:
        fill = 0x26ffffff;
        fg = Color.WHITE;
        break;
      default:
        fill = ACCENT_SOFT;
        fg = ACCENT;
    }
    b.setTextColor(fg);
    b.setBackground(pressable(fill, 24, style == GLASS || style == LIGHT));
    b.setStateListAnimator(null);
    b.setMinHeight(dp(48));
    b.setMinimumHeight(dp(48));
    b.setMinWidth(dp(48));
    b.setMinimumWidth(dp(48));
    b.setPadding(dp(icon >= 0 ? 12 : 18), 0, dp(18), 0);
    b.setGravity(Gravity.CENTER);
    if (icon >= 0) {
      b.setCompoundDrawablesRelativeWithIntrinsicBounds(
          new Glyph(icon, fg, dp(18)), null, null, null);
      b.setCompoundDrawablePadding(dp(6));
    }
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void addButton(LinearLayout parent, String label, Runnable action) {
    parent.addView(button(label, action));
  }

  private ImageButton iconButton(int icon, String description, boolean filled, Runnable action) {
    ImageButton b = new ImageButton(this);
    b.setImageDrawable(new Glyph(icon, filled ? ON_ACCENT : INK, dp(22)));
    b.setScaleType(ImageView.ScaleType.CENTER);
    b.setBackground(pressable(filled ? ACCENT_FILL : Color.TRANSPARENT, 24, filled));
    b.setContentDescription(description);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void weighted(LinearLayout parent, View view) {
    parent.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
  }

  private LinearLayout.LayoutParams margins(int w, int h, int top, int bottom) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
    p.topMargin = dp(top);
    p.bottomMargin = dp(bottom);
    return p;
  }

  private View gap(int width) {
    View v = new View(this);
    v.setLayoutParams(new LinearLayout.LayoutParams(dp(width), 1));
    return v;
  }

  /** Section label with an optional trailing ghost action. */
  private void section(String label, String action, Runnable run) {
    LinearLayout r = row();
    r.setMinimumHeight(dp(48));
    weighted(r, eyebrow(label, MUTED));
    if (action != null)
      r.addView(button(action, action.startsWith("Add") ? Glyph.PLUS : -1, GHOST, run));
    content.addView(r, margins(-1, -2, 20, 0));
  }

  /** A grouped list surface; add rows with item(). */
  private LinearLayout group(LinearLayout parent) {
    LinearLayout g = column();
    g.setBackground(Ui.card(this));
    g.setClipToOutline(true);
    parent.addView(g, margins(-1, -2, 2, 6));
    return g;
  }

  private LinearLayout item(LinearLayout group, Runnable action) {
    if (group.getChildCount() > 0) {
      View divider = new View(this);
      divider.setBackgroundColor(LINE);
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 1);
      p.setMarginStart(dp(16));
      group.addView(divider, p);
    }
    LinearLayout r = row();
    r.setMinimumHeight(dp(60));
    r.setPadding(dp(16), dp(12), dp(14), dp(12));
    if (action != null) {
      r.setBackground(pressable(Color.TRANSPARENT, 0, false));
      clickable(r, action);
    }
    group.addView(r, new LinearLayout.LayoutParams(-1, -2));
    return r;
  }

  private ImageView chevron(int color) {
    ImageView v = new ImageView(this);
    v.setImageDrawable(new Glyph(Glyph.RIGHT, color, dp(16)));
    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(16), dp(16));
    p.setMarginStart(dp(8));
    v.setLayoutParams(p);
    return v;
  }

  private ImageView tile(int icon, int fill, int color) {
    ImageView v = new ImageView(this);
    v.setImageDrawable(new Glyph(icon, color, dp(22)));
    v.setScaleType(ImageView.ScaleType.CENTER);
    v.setBackground(bg(fill, 12));
    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(40));
    p.setMarginEnd(dp(14));
    v.setLayoutParams(p);
    return v;
  }

  private TextView monogram(String name) {
    String letter =
        name.isEmpty()
            ? "•"
            : new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.getDefault());
    TextView t = strong(letter, 16, ACCENT);
    t.setGravity(Gravity.CENTER);
    t.setBackground(bg(ACCENT_SOFT, 12));
    t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(40));
    p.setMarginEnd(dp(14));
    t.setLayoutParams(p);
    return t;
  }

  private TextView pill(String value, int fill, int color) {
    TextView t = figure(value, 14, color);
    t.setPadding(dp(10), dp(5), dp(10), dp(5));
    t.setBackground(bg(fill, 99));
    return t;
  }

  private ProgressBar meter(int permille, int color) {
    ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    GradientDrawable fill = bg(color, 99);
    LayerDrawable layers =
        new LayerDrawable(
            new Drawable[] {
              bg(LINE, 99), new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
            });
    layers.setId(0, android.R.id.background);
    layers.setId(1, android.R.id.progress);
    bar.setProgressDrawable(layers);
    bar.setMax(1000);
    bar.setProgress(Math.max(0, Math.min(1000, permille)));
    bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    return bar;
  }

  private String money(long cents) {
    NumberFormat n = NumberFormat.getCurrencyInstance();
    n.setCurrency(Currency.getInstance(db.currency()));
    return n.format(java.math.BigDecimal.valueOf(cents, 2));
  }

  /** Rounded to whole units, for tables where cents only add noise. */
  private String wholeMoney(long cents) {
    NumberFormat n = NumberFormat.getCurrencyInstance();
    n.setCurrency(Currency.getInstance(db.currency()));
    n.setMaximumFractionDigits(0);
    n.setMinimumFractionDigits(0);
    return n.format(java.math.BigDecimal.valueOf(cents, 2));
  }

  private String signed(long cents) {
    return cents > 0 ? "+" + money(cents) : money(cents);
  }

  private void error(Exception ex) {
    new Ui.Alert(this)
        .setTitle("Couldn’t complete that")
        .setMessage(
            ex.getMessage() == null ? "Please check your input and try again." : ex.getMessage())
        .setPositiveButton("OK", null)
        .show();
  }

  private void attempt(Runnable action) {
    try {
      action.run();
    } catch (Exception ex) {
      error(ex);
    }
  }

  private void notice(String value) {
    // A toast shows over the lock screen, so AppLock holds it until the app is unlocked.
    AppLock.notice(this, value);
  }

  // ───────────────────────── Shell ─────────────────────────

  private static final String[] TABS = {"Overview", "Budget", "Activity", "Reports", "Files"};
  private static final int[] TAB_ICONS = {
    Glyph.OVERVIEW, Glyph.BUDGET, Glyph.ACTIVITY, Glyph.CHART, Glyph.FILES
  };

  private void render() {
    renderedDay = LocalDate.now();
    LinearLayout root = column();
    root.setBackgroundColor(BG);

    LinearLayout header = row();
    header.setPadding(dp(20), dp(14), dp(16), dp(10));
    LinearLayout heading = column();
    String[] eyebrows = {
      LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault())),
      "Monthly plan",
      "Transactions",
      "Your money over time",
      "On this device"
    };
    heading.addView(eyebrow(eyebrows[tab], MUTED));
    TextView title = strong(TABS[tab], 30, INK);
    title.setLetterSpacing(-0.02f);
    if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
    heading.addView(title);
    weighted(header, heading);
    if (tab == 2)
      header.addView(
          iconButton(Glyph.PLUS, "New transaction", true, () -> editEntry(null)),
          new LinearLayout.LayoutParams(dp(48), dp(48)));
    root.addView(header);

    // Keep the reading position when the same tab redraws after an edit.
    int keepY = scroll != null && renderedTab == tab ? scroll.getScrollY() : 0;
    renderedTab = tab;
    ScrollView scroll = new ScrollView(this);
    this.scroll = scroll;
    if (keepY > 0) scroll.post(() -> scroll.scrollTo(0, keepY));
    scroll.setFillViewport(true);
    scroll.setClipToPadding(false);
    // A keyboard focus ring around the whole page only greys it out; the controls keep theirs.
    scroll.setDefaultFocusHighlightEnabled(false);
    content = column();
    content.setPadding(dp(16), dp(6), dp(16), dp(28));
    scroll.addView(content);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    View rule = new View(this);
    rule.setBackgroundColor(LINE);
    root.addView(rule, new LinearLayout.LayoutParams(-1, 1));
    LinearLayout nav = row();
    nav.setBackgroundColor(SURFACE);
    nav.setPadding(dp(8), dp(6), dp(8), dp(6));
    for (int i = 0; i < TABS.length; i++) {
      final int index = i;
      weighted(
          nav,
          navItem(
              TABS[i],
              TAB_ICONS[i],
              tab == i,
              () -> {
                tab = index;
                render();
              }));
    }
    root.addView(nav);

    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          int bottom = insets.getSystemWindowInsetBottom();
          boolean keyboard = bottom > insets.getStableInsetBottom() + dp(80);
          v.setPadding(
              insets.getSystemWindowInsetLeft(),
              0,
              insets.getSystemWindowInsetRight(),
              keyboard ? bottom : 0);
          header.setPadding(dp(20), dp(14) + insets.getSystemWindowInsetTop(), dp(16), dp(10));
          nav.setVisibility(keyboard ? View.GONE : View.VISIBLE);
          rule.setVisibility(keyboard ? View.GONE : View.VISIBLE);
          nav.setPadding(dp(8), dp(6), dp(8), dp(6) + (keyboard ? 0 : bottom));
          return insets;
        });
    setContentView(root);
    root.requestApplyInsets();
    if (tab == 0) overview();
    else if (tab == 1) budget();
    else if (tab == 2) activity();
    else if (tab == 3) reports();
    else files();
  }

  private TextView navItem(String label, int icon, boolean selected, Runnable action) {
    TextView t = new TextView(this);
    t.setText(label);
    t.setTextSize(12);
    t.setGravity(Gravity.CENTER);
    t.setTypeface(selected ? medium() : Typeface.DEFAULT);
    t.setTextColor(selected ? INK : MUTED);
    LayerDrawable top =
        new LayerDrawable(
            new Drawable[] {
              bg(selected ? ACCENT_SOFT : Color.TRANSPARENT, 16),
              new Glyph(icon, selected ? ACCENT : MUTED, dp(22))
            });
    top.setLayerSize(0, dp(56), dp(30));
    top.setLayerSize(1, dp(22), dp(22));
    top.setLayerGravity(1, Gravity.CENTER);
    t.setCompoundDrawablesWithIntrinsicBounds(null, top, null, null);
    t.setCompoundDrawablePadding(dp(3));
    t.setMinHeight(dp(56));
    t.setPadding(0, dp(4), 0, dp(4));
    RippleDrawable ripple =
        new RippleDrawable(ColorStateList.valueOf(Ui.ripple(false)), null, null);
    ripple.setRadius(dp(32));
    t.setBackground(ripple);
    t.setSelected(selected);
    clickable(t, action);
    return t;
  }

  private void monthPicker() {
    LinearLayout r = row();
    r.setBackground(Ui.card(this));
    r.setPadding(dp(4), dp(4), dp(4), dp(4));
    r.addView(
        iconButton(
            Glyph.LEFT,
            "Previous month",
            false,
            () -> {
              month = month.minusMonths(1);
              render();
            }),
        new LinearLayout.LayoutParams(dp(48), dp(48)));
    TextView label =
        figure(
            month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())), 17, INK);
    label.setTypeface(medium());
    label.setGravity(Gravity.CENTER);
    weighted(r, label);
    r.addView(
        iconButton(
            Glyph.RIGHT,
            "Next month",
            false,
            () -> {
              month = month.plusMonths(1);
              render();
            }),
        new LinearLayout.LayoutParams(dp(48), dp(48)));
    content.addView(r, margins(-1, -2, 4, 10));
  }

  private LinearLayout hero(LinearLayout parent) {
    LinearLayout hero = column();
    hero.setBackground(Ui.hero(this));
    hero.setElevation(dp(2));
    hero.setPadding(dp(20), dp(20), dp(20), dp(18));
    parent.addView(hero, margins(-1, -2, 4, 12));
    return hero;
  }

  private TextView bigFigure(String value, int size) {
    TextView t = figure(value, size, Color.WHITE);
    t.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_SP);
    return t;
  }

  // ───────────────────────── Screens ─────────────────────────

  /** First run: what the app is, and the three steps to a working budget. */
  private void welcome() {
    LinearLayout hero = hero(content);
    hero.addView(eyebrow("Welcome", ON_DARK));
    hero.addView(bigFigure("Let’s set up your budget", 30), margins(-1, -2, 6, 4));
    hero.addView(
        text(
            "Give every dollar a job before you spend it. Everything stays on this phone: no"
                + " account, no bank login, no internet.",
            15,
            ON_DARK));
    LinearLayout actions = row();
    weighted(actions, button("Add your first account", -1, LIGHT, this::addAccount));
    hero.addView(actions, margins(-1, -2, 16, 0));

    section("Or bring your history", null, null);
    LinearLayout g = group(content);
    action(
        g,
        Glyph.IMPORT,
        ACCENT,
        "Import from YNAB",
        "Accounts, transactions and monthly assignments from a YNAB export.",
        () -> startActivity(new Intent(this, YnabImportActivity.class)));
    action(
        g,
        Glyph.IMPORT,
        ACCENT,
        "Import a bank CSV",
        "Create the account as you import, with its type. Every row is reviewed first.",
        () -> pick(IMPORT, "*/*"));
    action(
        g,
        Glyph.RESTORE,
        ACCENT,
        "Restore a backup",
        "Moving from another phone? Choose a full backup file.",
        () -> pick(RESTORE, "*/*"));

    section("How it works", null, null);
    LinearLayout steps = group(content);
    String[][] how = {
      {"1", "Add accounts", "Checking, savings, cash and credit cards, with today’s balances."},
      {"2", "Assign every dollar", "In Budget, split “Ready to assign” across your categories."},
      {"3", "Spend and record", "Add transactions or import CSVs. Categories show what’s left."},
    };
    for (String[] step : how) {
      LinearLayout r = item(steps, null);
      r.addView(monogram(step[0]));
      LinearLayout col = column();
      col.addView(strong(step[1], 16, INK));
      col.addView(text(step[2], 13, MUTED), margins(-1, -2, 2, 0));
      weighted(r, col);
    }
  }

  private void overview() {
    if (db.names("accounts").isEmpty()) {
      welcome();
      return;
    }
    String today = LocalDate.now().toString();
    LinearLayout hero = hero(content);
    hero.addView(eyebrow("Total across accounts · " + db.currency(), ON_DARK));
    hero.addView(bigFigure(money(db.total(today)), 40), margins(-1, -2, 6, 2));

    long ready = db.ready(YearMonth.now().toString());
    LinearLayout strip = row();
    strip.setMinimumHeight(dp(48));
    strip.setPadding(dp(14), dp(8), dp(10), dp(8));
    strip.setBackground(pressable(0x1affffff, 14, true));
    LinearLayout readyColumn = column();
    readyColumn.addView(text("Ready to assign", 14, ON_DARK));
    readyColumn.addView(
        figure(money(ready), 16, ready < 0 ? ON_DARK_RED : ON_DARK_ACCENT),
        new LinearLayout.LayoutParams(-1, -2));
    weighted(strip, readyColumn);
    strip.addView(chevron(ON_DARK));
    clickable(
        strip,
        () -> {
          month = YearMonth.now();
          tab = 1;
          render();
        });
    hero.addView(strip, margins(-1, -2, 14, 0));

    LinearLayout actions = row();
    weighted(actions, button("New transaction", -1, LIGHT, () -> editEntry(null)));
    actions.addView(gap(10));
    weighted(actions, button("Transfer", -1, GLASS, this::transfer));
    hero.addView(actions, margins(-1, -2, 12, 0));

    long lastOffsite = getPreferences(0).getLong("last_offsite", 0);
    long days = (System.currentTimeMillis() - lastOffsite) / 86_400_000L;
    if (db.scalar("SELECT COUNT(*) FROM entries") > 0 && (lastOffsite == 0 || days >= 30)) {
      LinearLayout remind = row();
      remind.setMinimumHeight(dp(52));
      remind.setPadding(dp(14), dp(8), dp(12), dp(8));
      remind.setBackground(pressable(AMBER_SOFT, 14, false));
      ImageView icon = tile(Glyph.ARCHIVE, Color.TRANSPARENT, AMBER);
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(24), dp(24));
      ip.setMarginEnd(dp(10));
      remind.addView(icon, ip);
      weighted(
          remind,
          strong(
              lastOffsite == 0
                  ? "No full backup saved off this phone yet"
                  : "Last full backup off this phone: " + days + " days ago",
              14,
              AMBER));
      remind.addView(strong("Save", 14, AMBER));
      remind.addView(chevron(AMBER));
      clickable(remind, () -> export(BACKUP));
      content.addView(remind, margins(-1, -2, 10, 0));
    }

    long uncat =
        db.scalar(
            "SELECT COUNT(*) FROM entries WHERE category IS NULL AND amount<0 AND transfer='' AND"
                + " account IN (SELECT name FROM accounts WHERE kind='budget')");
    if (uncat > 0) {
      LinearLayout alert = row();
      alert.setMinimumHeight(dp(52));
      alert.setPadding(dp(14), dp(8), dp(12), dp(8));
      alert.setBackground(pressable(AMBER_SOFT, 14, false));
      ImageView icon = tile(Glyph.ALERT, Color.TRANSPARENT, AMBER);
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(24), dp(24));
      ip.setMarginEnd(dp(10));
      alert.addView(icon, ip);
      weighted(
          alert,
          strong(
              uncat == 1 ? "1 outflow needs a category" : uncat + " outflows need a category",
              14,
              AMBER));
      alert.addView(strong("Review", 14, AMBER));
      alert.addView(chevron(AMBER));
      clickable(
          alert,
          () -> {
            onlyUncategorized = true;
            search = "";
            searchDraft = null;
            accountFilter = "";
            categoryFilter = "";
            clearReportFilter();
            filterMonth = false;
            tab = 2;
            render();
          });
      content.addView(alert, margins(-1, -2, 2, 4));
    }

    // Second step of setup: money is waiting to be assigned and nothing has been assigned yet.
    if (ready > 0 && db.scalar("SELECT COUNT(*) FROM allocations WHERE amount<>0") == 0) {
      LinearLayout tip = row();
      tip.setMinimumHeight(dp(52));
      tip.setPadding(dp(14), dp(10), dp(12), dp(10));
      tip.setBackground(pressable(ACCENT_SOFT, 14, false));
      LinearLayout tc = column();
      tc.addView(strong("Next: give your money a job", 15, INK));
      tc.addView(
          text("Assign " + money(ready) + " to categories like rent and groceries.", 13, MUTED));
      weighted(tip, tc);
      tip.addView(chevron(INK));
      clickable(
          tip,
          () -> {
            month = YearMonth.now();
            tab = 1;
            render();
          });
      content.addView(tip, margins(-1, -2, 10, 0));
    }

    List<Recurring> soon = new ArrayList<>();
    for (Recurring r : db.recurring())
      if (!r.next().isAfter(LocalDate.now().plusDays(14)) && soon.size() < 4) soon.add(r);
    if (!soon.isEmpty()) {
      section("Coming up", "See all", this::recurringList);
      LinearLayout upcoming = group(content);
      for (Recurring r : soon) recurringRow(upcoming, r, () -> recurringActions(r));
    }

    // Entry point to the wealth / net-worth screen (owned by WealthActivity).
    LinearLayout wealth = group(content);
    LinearLayout w = item(wealth, () -> startActivity(new Intent(this, WealthActivity.class)));
    w.addView(tile(Glyph.CHART, ACCENT_SOFT, ACCENT));
    LinearLayout wt = column();
    wt.addView(strong("Net worth", 16, INK));
    wt.addView(single(text("Debts, investments, home equity, and trends", 13, MUTED)));
    weighted(w, wt);
    w.addView(chevron(MUTED));
    action(
        wealth,
        Glyph.TRANSFER,
        ACCENT,
        "Spending & saving",
        "Follow your income, spending, and savings transfers.",
        () -> startActivity(new Intent(this, CashFlowActivity.class)));
    action(
        wealth,
        Glyph.SYNC,
        ACCENT,
        "Recurring",
        "Rent, paychecks and subscriptions that enter themselves.",
        this::recurringList);

    section("Accounts", "Add account", this::addAccount);
    LinearLayout list = group(content);
    List<String> accounts = db.names("accounts");
    if (accounts.isEmpty()) {
      LinearLayout empty = item(list, null);
      LinearLayout col = column();
      col.addView(strong("No accounts yet", 16, INK));
      col.addView(
          text(
              "Add a bank account, cash wallet, or credit card. Enter the balance just before the"
                  + " first transactions you plan to import.",
              14,
              MUTED));
      weighted(empty, col);
    }
    Map<String, Long> balances = new HashMap<>(), typeTotals = new HashMap<>();
    for (String account : accounts) {
      long balance =
          db.scalar(
              "SELECT COALESCE(SUM(amount),0) FROM entries WHERE account=? AND date<=?",
              account,
              today);
      balances.put(account, balance);
      typeTotals.merge(db.accountSubtype(account), balance, Long::sum);
    }
    String previousType = null;
    for (String account : accounts) {
      String subtype = db.accountSubtype(account);
      if (!subtype.equals(previousType)) {
        LinearLayout heading = item(list, null);
        weighted(heading, eyebrow(AccountTypes.label(subtype), MUTED));
        long total = typeTotals.get(subtype);
        TextView sum = figure(money(total), 13, MUTED);
        sum.setContentDescription(AccountTypes.label(subtype) + " total " + money(total));
        heading.addView(sum);
        previousType = subtype;
      }
      long balance = balances.get(account);
      LinearLayout r = item(list, () -> accountActions(account));
      r.addView(monogram(account));
      LinearLayout accountLabel = column();
      accountLabel.addView(single(strong(account, 16, INK)));
      String accountType = db.accountKind(account);
      if (!accountType.equals("budget") && db.accountSubtype(account).equals("credit_card"))
        accountLabel.addView(
            text("Tracking only · purchases aren't budgeted. Tap to change.", 12, AMBER));
      else if (!accountType.equals("budget"))
        accountLabel.addView(text(accountType + " · tracking", 12, MUTED));
      accountLabel.addView(
          figure(money(balance), 18, balance < 0 ? RED : balance > 0 ? GREEN : INK),
          new LinearLayout.LayoutParams(-1, -2));
      weighted(r, accountLabel);
      r.addView(chevron(MUTED));
    }
    if (accounts.size() > 1)
      content.addView(button("Reorder accounts", -1, GHOST, this::reorderAccounts));
  }

  /** Up/down controls for accounts within a type, and for whole types. */
  private void reorderAccounts() {
    Map<String, List<String>> byType = new LinkedHashMap<>();
    for (String account : db.names("accounts"))
      byType.computeIfAbsent(db.accountSubtype(account), k -> new ArrayList<>()).add(account);
    List<String> types = new ArrayList<>(byType.keySet());
    LinearLayout form = column();
    Runnable[] draw = new Runnable[1];
    draw[0] =
        () -> {
          form.removeAllViews();
          form.addView(
              text(
                  "Accounts stay grouped by type. Move a type to change where its group appears.",
                  14,
                  MUTED));
          for (int t = 0; t < types.size(); t++) {
            int ti = t;
            String label = AccountTypes.label(types.get(t));
            LinearLayout header = row();
            header.setMinimumHeight(dp(48));
            weighted(header, eyebrow(label, MUTED));
            if (types.size() > 1) {
              header.addView(
                  arrow(Glyph.UP, "Move " + label + " group up", ti > 0, () -> {
                    Collections.swap(types, ti, ti - 1);
                    draw[0].run();
                  }));
              header.addView(
                  arrow(Glyph.DOWN, "Move " + label + " group down", ti < types.size() - 1,
                      () -> {
                        Collections.swap(types, ti, ti + 1);
                        draw[0].run();
                      }));
            }
            form.addView(header, margins(-1, -2, 12, 0));
            List<String> group = byType.get(types.get(t));
            for (int a = 0; a < group.size(); a++) {
              int ai = a;
              String account = group.get(a);
              LinearLayout r = row();
              r.setMinimumHeight(dp(48));
              weighted(r, single(strong(account, 16, INK)));
              if (group.size() > 1) {
                r.addView(
                    arrow(Glyph.UP, "Move " + account + " up", ai > 0, () -> {
                      Collections.swap(group, ai, ai - 1);
                      draw[0].run();
                    }));
                r.addView(
                    arrow(Glyph.DOWN, "Move " + account + " down", ai < group.size() - 1, () -> {
                      Collections.swap(group, ai, ai + 1);
                      draw[0].run();
                    }));
              }
              form.addView(r);
            }
          }
        };
    draw[0].run();
    dialog(
        "Reorder accounts",
        form,
        "Save",
        () -> {
          List<String> order = new ArrayList<>();
          for (String type : types) order.addAll(byType.get(type));
          db.reorderAccounts(order);
          render();
        });
  }

  private ImageButton arrow(int glyph, String description, boolean enabled, Runnable action) {
    ImageButton b = iconButton(glyph, description, false, action);
    b.setEnabled(enabled);
    b.setAlpha(enabled ? 1f : 0.25f);
    b.setImportantForAccessibility(
        enabled ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    b.setMinimumWidth(dp(48));
    b.setMinimumHeight(dp(48));
    return b;
  }

  private void budget() {
    monthPicker();
    long ready = db.ready(month.toString());
    LinearLayout hero = hero(content);
    hero.addView(eyebrow("Ready to assign", ON_DARK));
    TextView amount = bigFigure(money(ready), 34);
    if (ready < 0) amount.setTextColor(ON_DARK_RED);
    hero.addView(amount, margins(-1, -2, 4, 2));
    hero.addView(
        text(
            ready < 0
                ? "More money is assigned than you have. Reduce an allocation to cover the"
                    + " difference."
                : "Tap a category to set this month’s allocation. Leftovers and overspending"
                    + " roll forward.",
            13,
            ON_DARK));

    section("Categories", "Add category", this::addCategory);
    Map<String, String> groupOf = db.categoryGroups();
    if (groupOf.isEmpty()) {
      LinearLayout empty = item(group(content), null);
      weighted(empty, text("No categories yet. Add one to start assigning money.", 14, MUTED));
      return;
    }
    List<String> groups = db.groupNames();
    if (groups.isEmpty()) {
      LinearLayout list = group(content);
      for (String category : groupOf.keySet()) categoryRow(list, category);
      return;
    }
    if (groupOf.containsValue("")) groups.add("");
    for (String g : groups) {
      List<String> members = new ArrayList<>();
      long total = 0;
      for (Map.Entry<String, String> c : groupOf.entrySet())
        if (c.getValue().equals(g)) {
          members.add(c.getKey());
          total += db.available(month.toString(), c.getKey());
        }
      LinearLayout header = row();
      header.setMinimumHeight(dp(40));
      weighted(header, single(strong(g.isEmpty() ? "No group" : g, 15, INK)));
      TextView sum = text(money(total), 13, total < 0 ? RED : MUTED);
      sum.setFontFeatureSettings("tnum");
      sum.setContentDescription((g.isEmpty() ? "No group" : g) + " available " + money(total));
      header.addView(sum);
      content.addView(header, margins(-1, -2, 10, 0));
      LinearLayout list = group(content);
      for (String category : members) categoryRow(list, category);
    }
  }

  private void categoryRow(LinearLayout list, String category) {
    long available = db.available(month.toString(), category);
    long assigned = db.assigned(month.toString(), category);
    long activity = db.activity(month.toString(), category);
    LinearLayout r =
        item(
            list,
            () -> categoryActions(category, available));
    LinearLayout col = column();
    LinearLayout top = row();
    top.setOrientation(LinearLayout.VERTICAL);
    top.addView(strong(category, 16, INK));
    TextView availablePill =
        pill(
            money(available),
            available < 0 ? RED_SOFT : available == 0 ? BG : GREEN_SOFT,
            available < 0 ? RED : available == 0 ? MUTED : GREEN);
    availablePill.setContentDescription("Available " + money(available));
    LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
    pp.topMargin = dp(6);
    top.addView(availablePill, pp);
    col.addView(top);
    TextView meta =
        text("Assigned " + money(assigned) + "\nActivity " + money(activity), 13, MUTED);
    meta.setFontFeatureSettings("tnum");
    col.addView(meta, margins(-1, -2, 6, 0));
    long spent = Math.max(0, -activity);
    long pool = spent + Math.max(0, available);
    int permille = available < 0 ? 1000 : pool <= 0 ? 0 : (int) (spent * 1000 / pool);
    col.addView(meter(permille, available < 0 ? RED : ACCENT_BRIGHT), margins(-1, dp(6), 10, 2));
    weighted(r, col);
  }

  // ───────────────────────── Reports ─────────────────────────

  private static final int[] REPORT_RANGES = {3, 6, 12, 24};
  private int reportMonths = 6;
  private int reportPick = -1; // inspected month in the range; -1 means the latest
  private boolean reportTable;

  private void reports() {
    int rangeIndex = 0;
    for (int i = 0; i < REPORT_RANGES.length; i++)
      if (REPORT_RANGES[i] == reportMonths) rangeIndex = i;
    content.addView(
        Ui.segmented(
            this,
            new String[] {"3 months", "6 months", "1 year", "2 years"},
            rangeIndex,
            i -> {
              reportMonths = REPORT_RANGES[i];
              reportPick = -1;
              render();
            }),
        margins(-1, -2, 4, 6));
    LocalDate today = LocalDate.now();
    YearMonth now = YearMonth.from(today);
    Set<String> savings = CashFlowActivity.savingsAccounts(this, db);
    // As of today: transactions dated later this month haven't happened yet.
    ReportData.Result r = ReportData.compute(db.entries(), today, reportMonths, savings);
    YearMonth first = r.months.get(0).month;
    DateTimeFormatter shortMonth = DateTimeFormatter.ofPattern("MMM uuuu", Locale.getDefault());
    content.addView(
        text(
            first.format(shortMonth)
                + " – "
                + now.format(shortMonth)
                + " · "
                + now.format(DateTimeFormatter.ofPattern("MMMM", Locale.getDefault()))
                + " so far"
                + (r.trimmed ? ". Starts with your first month of records." : ""),
            13,
            MUTED),
        margins(-1, -2, 0, 8));
    if (r.empty()) {
      LinearLayout empty = item(group(content), null);
      LinearLayout col = column();
      col.addView(strong("Nothing to chart yet", 16, INK));
      col.addView(
          text(
              "Reports fill in as you add income and categorized spending. Try a longer range if"
                  + " your history is older.",
              14,
              MUTED));
      weighted(empty, col);
      moreReports();
      return;
    }
    int n = r.months.size();
    int pick = reportPick < 0 || reportPick >= n ? n - 1 : reportPick;

    // Headline figures for the whole range.
    LinearLayout tiles = row();
    tiles.setGravity(Gravity.TOP);
    statTile(tiles, "Income", money(r.income), "About " + money(r.income / n) + " a month", 0);
    statTile(
        tiles,
        "Spending",
        money(r.spending),
        "About "
            + money(r.spending / n)
            + " a month"
            + (r.refunds > 0 ? " · " + money(r.refunds) + " refunded" : ""),
        1);
    content.addView(tiles, margins(-1, -2, 0, 0));
    LinearLayout tiles2 = row();
    tiles2.setGravity(Gravity.TOP);
    Integer share = r.leftOverPercent();
    statTile(
        tiles2,
        "Left over",
        money(r.leftOver()),
        share == null ? "No income in this range" : share + "% of income",
        0);
    if (r.savingsChosen)
      statTile(
          tiles2,
          "Moved to savings",
          money(r.saved),
          r.income > 0 && r.saved > 0
              ? Math.round(r.saved * 100.0 / r.income) + "% of income"
              : "Net of withdrawals",
          1);
    else
      statTile(
          tiles2,
          "Moved to savings",
          "Not set up",
          "Choose savings accounts in Spending & saving",
          1);
    content.addView(tiles2, margins(-1, -2, 0, 4));

    String[] labels = new String[n];
    long[] income = new long[n], spending = new long[n], left = new long[n], saved = new long[n];
    for (int i = 0; i < n; i++) {
      ReportData.Month m = r.months.get(i);
      // Past six months the labels thin out, so each carries its year.
      labels[i] =
          m.month.format(DateTimeFormatter.ofPattern(n > 6 ? "MMM ''yy" : "MMM", Locale.getDefault()));
      income[i] = m.income;
      spending[i] = m.spending;
      left[i] = m.leftOver();
      saved[i] = m.saved;
    }

    // Income vs spending, side by side per month.
    chartCard(
        "Income and spending",
        "Money in against categorized spending, month by month.",
        labels,
        Arrays.asList(
            new ColumnChart.Series("Income", income, CHART_IN, CHART_IN),
            new ColumnChart.Series("Spending", spending, CHART_OUT, CHART_OUT)),
        pick,
        r,
        false,
        i ->
            r.months.get(i).refunds > 0
                ? new String[][] {
                  {money(r.months.get(i).income), "Income"},
                  {money(r.months.get(i).spending), "Spending"},
                  {money(r.months.get(i).refunds), "Refunded"},
                  {money(r.months.get(i).leftOver()), "Left over"}
                }
                : new String[][] {
                  {money(r.months.get(i).income), "Income"},
                  {money(r.months.get(i).spending), "Spending"},
                  {money(r.months.get(i).leftOver()), "Left over"}
                });

    // What was left each month: above zero kept, below zero overspent.
    chartCard(
        "Left over each month",
        r.refunds > 0
            ? "Income and refunds minus spending. Below the line, spending was more."
            : "Income minus spending. Below the line, spending was more than income.",
        labels,
        Collections.singletonList(
            new ColumnChart.Series("Left over", left, CHART_IN, CHART_OUT)),
        pick,
        r,
        !r.savingsChosen,
        i ->
            new String[][] {
              {money(r.months.get(i).leftOver()), r.months.get(i).leftOver() < 0 ? "Overspent" : "Left over"}
            });

    if (r.savingsChosen)
      chartCard(
          "Moved to savings",
          "Transfers into your savings accounts, net of withdrawals.",
          labels,
          Collections.singletonList(
              new ColumnChart.Series("Saved", saved, ACCENT_BRIGHT, CHART_OUT)),
          pick,
          r,
          true,
          i ->
              new String[][] {
                {money(r.months.get(i).saved), r.months.get(i).saved < 0 ? "Withdrawn" : "Saved"}
              });
    else {
      LinearLayout card = reportCard("Moved to savings");
      card.addView(
          text(
              "Choose which accounts are savings to see how much you put away each month.",
              14,
              MUTED));
      card.addView(
          button(
              "Choose savings accounts",
              -1,
              TONAL,
              () -> startActivity(new Intent(this, CashFlowActivity.class))),
          margins(-1, -2, 10, 0));
    }

    if (reportTable) numbersTable(r, labels);

    rankedCard(
        "Spending by category",
        "Total for the range, net of refunds within each month. Tap one to see its"
            + " transactions.",
        r.categories,
        r.spending,
        "of spending",
        n,
        category -> openReport(r, category, "", ReportData.SPENDING));
    refundsCard(
        "Refunds by category",
        "Money back that was more than the category's spending that month, such as a"
            + " return of an earlier purchase. Counted in Left over.",
        r.categoryRefunds,
        category -> openReport(r, category, "", ReportData.REFUNDS));
    planCard(now);
    rankedCard(
        "Where your money goes",
        "Payees you spent the most with in this range, net of their own refunds.",
        r.payees,
        r.payeeTotal(),
        "of spending with payees",
        n,
        payee -> openReport(r, "", payee, ReportData.ALL));
    refundsCard(
        "Money back from payees",
        "Payees that refunded more than you spent with them in this range.",
        r.payeeRefunds,
        payee -> openReport(r, "", payee, ReportData.ALL));
    moreReports();
  }

  private LinearLayout reportCard(String title) {
    LinearLayout card = column();
    card.setBackground(Ui.card(this));
    card.setPadding(dp(16), dp(14), dp(16), dp(14));
    TextView heading = strong(title, 17, INK);
    if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    card.addView(heading);
    content.addView(card, margins(-1, -2, 12, 0));
    return card;
  }

  private void statTile(LinearLayout parent, String label, String value, String caption, int index) {
    LinearLayout t = column();
    t.setBackground(Ui.card(this));
    t.setPadding(dp(14), dp(12), dp(14), dp(12));
    t.addView(eyebrow(label, MUTED));
    TextView v = figure(value, 22, INK);
    v.setFontFeatureSettings(""); // proportional digits read better at this size
    t.addView(v, margins(-1, -2, 4, 2));
    t.addView(text(caption, 12, MUTED));
    t.setFocusable(true);
    t.setContentDescription(label + ", " + value + ". " + caption);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
    p.setMargins(index == 0 ? 0 : dp(5), dp(5), index == 0 ? dp(5) : 0, dp(5));
    parent.addView(t, p);
  }

  /** The figures shown for the inspected month: {value, name} pairs, value first. */
  private interface Readout {
    String[][] at(int index);
  }

  private void chartCard(
      String title,
      String subtitle,
      String[] labels,
      List<ColumnChart.Series> series,
      int pick,
      ReportData.Result r,
      boolean tableToggle,
      Readout readout) {
    LinearLayout card = reportCard(title);
    card.addView(text(subtitle, 13, MUTED), margins(-1, -2, 2, 8));
    if (series.size() > 1) {
      LinearLayout legend = row();
      for (ColumnChart.Series s : series) {
        View swatch = new View(this);
        swatch.setBackground(bg(s.color, 3));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(12), dp(12));
        sp.rightMargin = dp(6);
        legend.addView(swatch, sp);
        TextView name = text(s.name, 13, MUTED);
        name.setPadding(0, 0, dp(16), 0);
        legend.addView(name);
      }
      legend.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      card.addView(legend, margins(-1, -2, 0, 8));
    }
    DateTimeFormatter full = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.getDefault());
    TextView when = strong("", 14, INK);
    LinearLayout values = row();
    values.setGravity(Gravity.BOTTOM);
    Runnable[] show = new Runnable[1];
    int[] current = {pick};
    show[0] =
        () -> {
          when.setText(r.months.get(current[0]).month.format(full));
          values.removeAllViews();
          String[][] figures = readout.at(current[0]);
          for (int i = 0; i < figures.length; i++) {
            LinearLayout f = column();
            TextView v = figure(figures[i][0], 18, INK);
            v.setFontFeatureSettings("");
            f.addView(v);
            f.addView(text(figures[i][1], 12, MUTED));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            values.addView(f, p);
          }
        };
    show[0].run();
    LinearLayout readoutBox = column();
    readoutBox.addView(when);
    readoutBox.addView(values, margins(-1, -2, 2, 6));
    readoutBox.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    card.addView(readoutBox);
    StringBuilder description = new StringBuilder(title).append(". ");
    for (int i = 0; i < labels.length; i++) {
      description.append(r.months.get(i).month.format(full)).append(": ");
      for (ColumnChart.Series s : series)
        description.append(s.name).append(' ').append(money(s.values[i])).append(", ");
      description.setLength(description.length() - 2);
      description.append(". ");
    }
    description.append("Tap or use the arrow keys to read one month.");
    ColumnChart chart =
        new ColumnChart(
            this,
            labels,
            series,
            pick,
            description.toString(),
            index -> {
              current[0] = index;
              reportPick = index;
              show[0].run();
            });
    card.addView(chart, new LinearLayout.LayoutParams(-1, dp(190)));
    if (!tableToggle) return;
    TextView toggle =
        text(reportTable ? "Hide the month-by-month table" : "Show month by month as a table", 14, ACCENT);
    toggle.setTypeface(medium());
    toggle.setPadding(0, dp(12), 0, dp(4));
    toggle.setMinHeight(dp(48));
    clickable(
        toggle,
        () -> {
          reportTable = !reportTable;
          render();
        });
    card.addView(toggle);
  }

  /** The same figures as the month charts, as a table: readable without the charts. */
  private void numbersTable(ReportData.Result r, String[] labels) {
    LinearLayout card = reportCard("Month by month");
    String[] heads = {"Month", "Income", "Spending", "Left over", "Saved"};
    int columns = r.savingsChosen ? 5 : 4;
    LinearLayout head = row();
    for (int c = 0; c < columns; c++) {
      TextView t = text(heads[c], 12, MUTED);
      t.setGravity(c == 0 ? Gravity.START : Gravity.END);
      head.addView(t, new LinearLayout.LayoutParams(0, -2, c == 0 ? 0.8f : 1));
    }
    card.addView(head, margins(-1, -2, 8, 4));
    for (int i = r.months.size() - 1; i >= 0; i--) {
      ReportData.Month m = r.months.get(i);
      long[] v = {m.income, m.spending, m.leftOver(), m.saved};
      LinearLayout line = row();
      line.setMinimumHeight(dp(36));
      line.addView(text(labels[i], 13, INK), new LinearLayout.LayoutParams(0, -2, 0.8f));
      for (int c = 0; c < columns - 1; c++) {
        TextView t = text(wholeMoney(v[c]), 13, c == 2 && v[c] < 0 ? RED : INK);
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        t.setFontFeatureSettings("tnum");
        t.setGravity(Gravity.END);
        line.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
      }
      StringBuilder said = new StringBuilder(m.month.toString());
      for (int c = 0; c < columns - 1; c++)
        said.append(", ").append(heads[c + 1]).append(' ').append(money(v[c]));
      line.setContentDescription(said);
      line.setFocusable(true);
      card.addView(line);
    }
    if (r.refunds > 0)
      card.addView(
          text("Left over includes " + money(r.refunds) + " of refunds.", 12, MUTED),
          margins(-1, -2, 8, 0));
  }

  private interface Pick {
    void open(String name);
  }

  /** Activity, showing only the transactions behind one category or payee figure on the report. */
  private void openReport(ReportData.Result r, String category, String payee, String part) {
    reportFrom = r.from;
    reportTo = r.to;
    reportCategory = category;
    reportPayee = payee;
    reportPart = part;
    categoryFilter = "";
    accountFilter = "";
    search = "";
    searchDraft = null;
    onlyUncategorized = false;
    filterMonth = false;
    tab = 2;
    render();
  }

  /**
   * How the listed transactions add up to the figure tapped, so a category with both spending and
   * refunds in the range can't look like it was counted twice.
   */
  private String reportReconciliation(long net) {
    if (reportCategory.isEmpty() || reportPart.equals(ReportData.ALL))
      return net <= 0
          ? "These add up to " + money(-net) + " spent. "
          : "These add up to " + money(net) + " back. ";
    if (reportPart.equals(ReportData.REFUNDS))
      return "Months where "
          + reportCategory
          + " got back more than it spent: "
          + money(net)
          + " back in all, as in Refunds by category. Months where it spent more are under"
          + " Spending by category. ";
    return "Months where "
        + reportCategory
        + " spent more than it got back: "
        + money(-net)
        + " spent in all, as in Spending by category. Months where refunds were larger are under"
        + " Refunds by category. ";
  }

  private void clearReportFilter() {
    reportFrom = reportTo = reportCategory = reportPayee = reportPart = "";
  }

  /** Refunds the report keeps apart from spending, so no amount is silently dropped. */
  private void refundsCard(String title, String subtitle, Map<String, Long> values, Pick pick) {
    if (values.isEmpty()) return;
    LinearLayout card = reportCard(title);
    card.addView(text(subtitle, 13, MUTED), margins(-1, -2, 2, 6));
    for (Map.Entry<String, Long> e : values.entrySet()) {
      String name = e.getKey();
      LinearLayout line = row();
      line.setPadding(0, dp(10), 0, dp(10));
      weighted(line, single(text(name, 14, INK)));
      TextView amount = figure("+" + money(e.getValue()), 14, INK);
      amount.setFontFeatureSettings("tnum");
      line.addView(amount);
      line.setContentDescription(
          name + ", " + money(e.getValue()) + " refunded. Opens its transactions.");
      line.setBackground(Ui.pressable(this, Color.TRANSPARENT, 10, false));
      clickable(line, () -> pick.open(name));
      card.addView(line);
    }
  }

  /** Ranked horizontal bars, one hue, largest first; the tail folds into one line. */
  private void rankedCard(
      String title,
      String subtitle,
      Map<String, Long> values,
      long total,
      String of,
      int months,
      Pick pick) {
    if (values.isEmpty()) return;
    LinearLayout card = reportCard(title);
    card.addView(text(subtitle, 13, MUTED), margins(-1, -2, 2, 6));
    long max = values.values().iterator().next();
    int shown = 0, limit = 8;
    long rest = 0;
    int restCount = 0;
    for (Map.Entry<String, Long> e : values.entrySet()) {
      if (shown >= limit) {
        rest += e.getValue();
        restCount++;
        continue;
      }
      shown++;
      String name = e.getKey();
      long value = e.getValue();
      String share =
          total > 0 ? Math.round(value * 100.0 / total) + "%" : "";
      LinearLayout line = column();
      line.setPadding(0, dp(8), 0, dp(8));
      LinearLayout top = row();
      weighted(top, single(text(name, 14, INK)));
      TextView amount = figure(money(value), 14, INK);
      amount.setFontFeatureSettings("tnum");
      top.addView(amount);
      line.addView(top);
      line.addView(bar(value, max, ACCENT_BRIGHT), margins(-1, dp(8), 6, 0));
      TextView detail =
          text(
              (share.isEmpty() ? "" : share + " " + of + " · ")
                  + "about "
                  + money(value / Math.max(1, months))
                  + " a month",
              12,
              MUTED);
      line.addView(detail, margins(-1, -2, 4, 0));
      line.setContentDescription(
          name + ", " + money(value) + ". " + detail.getText() + ". Opens its transactions.");
      line.setBackground(Ui.pressable(this, Color.TRANSPARENT, 10, false));
      clickable(line, () -> pick.open(name));
      card.addView(line);
    }
    if (restCount > 0)
      card.addView(
          text(
              restCount + " more · " + money(rest) + " together",
              13,
              MUTED),
          margins(-1, -2, 6, 0));
  }

  /** A bar from the left edge: square start, 4dp rounded end; length proportional to value. */
  private View bar(long value, long max, int color) {
    LinearLayout track = row();
    View fill = new View(this);
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    float r = dp(4);
    d.setCornerRadii(new float[] {0, 0, r, r, r, r, 0, 0});
    fill.setBackground(d);
    float share = max <= 0 ? 0 : Math.max(0.01f, Math.min(1f, value / (float) max));
    track.addView(fill, new LinearLayout.LayoutParams(0, -1, share));
    track.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1 - share));
    track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    return track;
  }

  /** This month's plan against actual spending, per category with either. */
  private void planCard(YearMonth now) {
    String m = now.toString();
    List<String[]> rows = new ArrayList<>();
    for (String category : db.names("categories")) {
      long assigned = db.assigned(m, category), spent = -db.activity(m, category);
      if (assigned <= 0 && spent <= 0) continue;
      rows.add(new String[] {category, Long.toString(assigned), Long.toString(Math.max(0, spent))});
    }
    if (rows.isEmpty()) return;
    // Most used first, so the categories that matter this month lead.
    rows.sort(
        (a, b) -> {
          double ra = Long.parseLong(a[1]) <= 0 ? 9 : Long.parseLong(a[2]) / (double) Long.parseLong(a[1]);
          double rb = Long.parseLong(b[1]) <= 0 ? 9 : Long.parseLong(b[2]) / (double) Long.parseLong(b[1]);
          return Double.compare(rb, ra);
        });
    LinearLayout card = reportCard("Plan vs spent this month");
    card.addView(
        text(
            "How much of each category's "
                + now.format(DateTimeFormatter.ofPattern("MMMM", Locale.getDefault()))
                + " assignment is spent.",
            13,
            MUTED),
        margins(-1, -2, 2, 6));
    for (String[] row : rows) {
      String category = row[0];
      long assigned = Long.parseLong(row[1]), spent = Long.parseLong(row[2]);
      boolean over = spent > assigned;
      LinearLayout line = column();
      line.setPadding(0, dp(8), 0, dp(8));
      LinearLayout top = row();
      weighted(top, single(text(category, 14, INK)));
      String status =
          assigned <= 0
              ? "Not planned"
              : over
                  ? "Over by " + money(spent - assigned)
                  : spent == assigned ? "All spent" : money(assigned - spent) + " left";
      TextView right = text(status, 13, over ? RED : MUTED);
      if (over) right.setTypeface(medium());
      top.addView(right);
      line.addView(top);
      LinearLayout track = row();
      track.setBackground(bg(LINE, 99));
      View fill = new View(this);
      fill.setBackground(bg(over ? RED : ACCENT_BRIGHT, 99));
      float share =
          assigned <= 0 ? 1f : Math.max(spent > 0 ? 0.02f : 0f, Math.min(1f, spent / (float) assigned));
      track.addView(fill, new LinearLayout.LayoutParams(0, -1, share));
      track.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1 - share));
      line.addView(track, margins(-1, dp(8), 6, 0));
      line.addView(
          text("Spent " + money(spent) + " of " + money(assigned), 12, MUTED),
          margins(-1, -2, 4, 0));
      line.setFocusable(true);
      line.setContentDescription(
          category + ". Spent " + money(spent) + " of " + money(assigned) + ". " + status + ".");
      card.addView(line);
    }
  }

  /** The existing deeper reports, one tap away. */
  private void moreReports() {
    section("More reports", null, null);
    LinearLayout more = group(content);
    action(
        more,
        Glyph.TRANSFER,
        ACCENT,
        "Spending & saving flow",
        "Where one month's money came from and where it went.",
        () -> startActivity(new Intent(this, CashFlowActivity.class)));
    action(
        more,
        Glyph.CHART,
        ACCENT,
        "Net worth over time",
        "Assets, debts and home equity, up to two years back.",
        () -> startActivity(new Intent(this, WealthActivity.class)));
  }

  private void addCategory() {
    LinearLayout form = column();
    EditText name = field(form, "Category name", "", false);
    AutoCompleteTextView grp = groupField(form, "");
    dialog(
        "New category",
        form,
        "Add",
        () -> {
          String added = name.getText().toString().trim();
          db.addName("categories", added);
          db.categoryGroup(added, grp.getText().toString());
          render();
        });
  }

  /** Optional group name, suggesting the groups that already exist. */
  private AutoCompleteTextView groupField(LinearLayout form, String current) {
    AutoCompleteTextView grp = new AutoCompleteTextView(this);
    field(form, "Group (optional)", current, false, grp);
    grp.setThreshold(0);
    grp.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, db.groupNames()));
    form.addView(
        text("Groups like Needs, Wants or Bills keep the Plan tab organized.", 13, MUTED));
    return grp;
  }

  private void changeGroup(String category) {
    LinearLayout form = column();
    AutoCompleteTextView grp = groupField(form, db.categoryGroups().getOrDefault(category, ""));
    dialog(
        "Group for " + category,
        form,
        "Save",
        () -> {
          db.categoryGroup(category, grp.getText().toString());
          render();
        });
  }

  private void activity() {
    if (!db.names("categories").contains(categoryFilter)) categoryFilter = "";
    boolean fromReport = !reportFrom.isEmpty();
    Set<String> reportIds = new HashSet<>();
    if (fromReport) {
      Set<String> savings = CashFlowActivity.savingsAccounts(this, db);
      long net = 0;
      for (Entry e :
          ReportData.behind(
              db.entries(),
              reportFrom,
              reportTo,
              savings,
              reportCategory,
              reportPayee,
              reportPart)) {
        reportIds.add(e.id);
        net = Math.addExact(net, e.amount);
      }
      boolean refunds = reportPart.equals(ReportData.REFUNDS);
      DateTimeFormatter day = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.getDefault());
      String range =
          LocalDate.parse(reportFrom).format(day) + " – " + LocalDate.parse(reportTo).format(day);
      content.addView(
          button(
              "Report: "
                  + (reportCategory.isEmpty() ? reportPayee : reportCategory)
                  + (refunds ? " refunds" : "")
                  + " · "
                  + range
                  + " · Clear",
              -1,
              TONAL,
              () -> {
                clearReportFilter();
                render();
              }));
      content.addView(
          text(
              (reportCategory.isEmpty() ? "Payee named exactly “" + reportPayee + "”. " : "")
                  + reportReconciliation(net)
                  + "Categorized spending and refunds in budget accounts"
                  + (savings.isEmpty() ? "" : ", not savings accounts")
                  + ", as the report counts them. Transfers and starting balances are left out.",
              13,
              MUTED),
          margins(-1, -2, 4, 4));
    }
    if (!categoryFilter.isEmpty()) {
      content.addView(
          button(
              "Category: " + categoryFilter + " · Clear",
              -1,
              TONAL,
              () -> {
                categoryFilter = "";
                render();
              }));
    }
    CheckBox monthOnly = new CheckBox(this);
    monthOnly.setText("Filter by month");
    monthOnly.setTextColor(INK);
    monthOnly.setButtonTintList(ColorStateList.valueOf(ACCENT));
    monthOnly.setMinHeight(dp(48));
    monthOnly.setChecked(filterMonth);
    monthOnly.setOnCheckedChangeListener(
        (b, on) -> {
          filterMonth = on;
          render();
        });
    content.addView(monthOnly);
    if (filterMonth) monthPicker();
    if (!db.names("accounts").contains(accountFilter)) accountFilter = "";
    List<String> accountChoices = new ArrayList<>();
    accountChoices.add("All accounts");
    accountChoices.addAll(db.names("accounts"));
    Spinner accountSelect =
        spinner(
            content,
            "Account filter",
            accountChoices,
            accountFilter.isEmpty() ? 0 : accountChoices.indexOf(accountFilter));
    accountSelect.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(android.widget.AdapterView<?> parent) {}

          public void onItemSelected(
              android.widget.AdapterView<?> parent, View v, int position, long id) {
            String selected = position == 0 ? "" : accountChoices.get(position);
            if (!selected.equals(accountFilter)) {
              accountFilter = selected;
              render();
            }
          }
        });
    LinearLayout searchRow = row();
    EditText query = new EditText(this);
    Ui.noLearning(query);
    query.setText(searchDraft != null ? searchDraft : search);
    query.setHint("Search transactions");
    query.setContentDescription("Search payee, account, category, or memo");
    query.setHintTextColor(MUTED);
    query.setTextColor(INK);
    query.setTextSize(15);
    query.setSingleLine(true);
    query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    query.setMinHeight(dp(48));
    query.setPadding(dp(12), dp(10), dp(12), dp(10));
    query.setCompoundDrawablesRelativeWithIntrinsicBounds(
        new Glyph(Glyph.SEARCH, MUTED, dp(20)), null, null, null);
    query.setCompoundDrawablePadding(dp(10));
    query.setBackground(inputBackground());
    Runnable runSearch =
        () -> {
          search = query.getText().toString().trim();
          searchDraft = null;
          render();
        };
    query.addTextChangedListener(
        new android.text.TextWatcher() {
          public void beforeTextChanged(CharSequence t, int a, int b, int c) {}

          public void onTextChanged(CharSequence t, int a, int b, int c) {}

          public void afterTextChanged(android.text.Editable t) {
            searchDraft = t.toString();
          }
        });
    query.setOnEditorActionListener(
        (v, id, ev) -> {
          if (id != EditorInfo.IME_ACTION_SEARCH) return false;
          runSearch.run();
          return true;
        });
    weighted(searchRow, query);
    searchRow.addView(gap(8));
    searchRow.addView(button("Search", -1, TONAL, runSearch));
    content.addView(searchRow, margins(-1, -2, 4, 4));

    LinearLayout filterRow = row();
    CheckBox unc = new CheckBox(this);
    unc.setText("Only uncategorized outflows");
    unc.setTextColor(INK);
    unc.setTextSize(14);
    unc.setButtonTintList(ColorStateList.valueOf(ACCENT));
    unc.setMinHeight(dp(48));
    unc.setChecked(onlyUncategorized);
    unc.setOnCheckedChangeListener(
        (b, on) -> {
          onlyUncategorized = on;
          search = query.getText().toString().trim();
          searchDraft = null;
          render();
        });
    weighted(filterRow, unc);
    content.addView(filterRow);
    if (!search.isEmpty()
        || !accountFilter.isEmpty()
        || !categoryFilter.isEmpty()
        || filterMonth
        || onlyUncategorized
        || fromReport)
      content.addView(
          button(
              "Clear filters",
              -1,
              GHOST,
              () -> {
                search = "";
                searchDraft = null;
                accountFilter = "";
                categoryFilter = "";
                clearReportFilter();
                filterMonth = false;
                onlyUncategorized = false;
                render();
              }));

    List<Entry> all = db.entries();
    Map<String, List<Entry>> splits = new HashMap<>();
    for (Entry e : all)
      if (!e.split.isEmpty()) splits.computeIfAbsent(e.split, k -> new ArrayList<>()).add(e);
    // Categories, and report figures, belong to the parts of a split rather than the whole.
    boolean showParts = !categoryFilter.isEmpty() || onlyUncategorized || fromReport;
    mergedRows.clear();
    splitSizes.clear();
    Set<String> shownSplits = new HashSet<>();
    List<Entry> filtered = new ArrayList<>();
    for (Entry part : all) {
      Entry e = part;
      String extra = "";
      if (!part.split.isEmpty()) {
        List<Entry> parts = splits.get(part.split);
        splitSizes.put(part.split, parts.size());
        if (!showParts) {
          if (!shownSplits.add(part.split)) continue;
          e = new Entry();
          e.id = part.id;
          e.split = part.split;
          e.account = part.account;
          e.accountKind = part.accountKind;
          e.date = part.date;
          e.payee = part.payee;
          e.cleared = true;
          StringBuilder words = new StringBuilder();
          for (Entry p : parts) {
            e.amount += p.amount;
            e.cleared &= p.cleared;
            words.append(' ').append(p.category).append(' ').append(p.memo);
          }
          extra = words.toString();
          mergedRows.add(e);
        }
      }
      if (fromReport && !reportIds.contains(e.id)) continue;
      if (!accountFilter.isEmpty() && !e.account.equals(accountFilter)) continue;
      if (!categoryFilter.isEmpty() && !e.category.equals(categoryFilter)) continue;
      if (filterMonth && !e.date.startsWith(month.toString())) continue;
      if (onlyUncategorized
          && (!e.category.isEmpty()
              || e.amount >= 0
              || !e.transfer.isEmpty()
              || !e.accountKind.equals("budget"))) continue;
      String hay =
          (e.payee + " " + e.account + " " + e.category + " " + e.memo + extra)
              .toLowerCase(Locale.ROOT);
      if (hay.contains(search.toLowerCase(Locale.ROOT))) filtered.add(e);
    }
    content.addView(
        text(
            (filtered.size() == 1 ? "1 transaction" : filtered.size() + " transactions")
                + (accountFilter.isEmpty() ? "" : " in " + accountFilter)
                + " · tap one to edit",
            13,
            MUTED),
        margins(-1, -2, 0, 2));

    if (filtered.isEmpty()) {
      LinearLayout empty = item(group(content), null);
      weighted(
          empty,
          text(
              !search.isEmpty()
                      || !accountFilter.isEmpty()
                      || !categoryFilter.isEmpty()
                      || filterMonth
                      || onlyUncategorized
                      || fromReport
                  ? "No transactions match these filters. Clear filters to see everything."
                  : "Nothing here yet. Add a transaction or import a bank CSV from Files.",
              14,
              MUTED));
    }
    String lastDate = null;
    LinearLayout list = null;
    int count = 0;
    for (Entry e : filtered) {
      if (count++ >= 300) break;
      if (!e.date.equals(lastDate)) {
        lastDate = e.date;
        content.addView(eyebrow(dayLabel(e.date), MUTED), margins(-1, -2, 14, 4));
        list = group(content);
      }
      ledgerRow(list, e);
    }
    if (filtered.size() > 300)
      content.addView(
          text(
              "Showing the newest 300 matches. Search to narrow results; exports always include"
                  + " everything.",
              13,
              MUTED),
          margins(-1, -2, 8, 0));
  }

  private String dayLabel(String iso) {
    try {
      LocalDate d = LocalDate.parse(iso), today = LocalDate.now();
      if (d.equals(today)) return "Today";
      if (d.equals(today.minusDays(1))) return "Yesterday";
      return d.format(
          DateTimeFormatter.ofPattern(
              d.getYear() == today.getYear() ? "EEE, MMM d" : "EEE, MMM d, yyyy",
              Locale.getDefault()));
    } catch (Exception ex) {
      return iso;
    }
  }

  private void ledgerRow(LinearLayout list, Entry e) {
    LinearLayout r = item(list, () -> entryActions(e));
    r.setMinimumHeight(dp(64));
    LinearLayout col = column();
    col.addView(single(strong(e.payee, 15, INK)));
    SpannableStringBuilder meta = new SpannableStringBuilder();
    boolean merged = mergedRows.contains(e);
    String kind =
        !e.transfer.isEmpty()
            ? "Transfer"
            : merged
                ? "Split · " + splitSizes.getOrDefault(e.split, 2) + " categories"
                : !e.accountKind.equals("budget")
                    ? e.category.isEmpty() ? "Tracking" : "Not in budget · " + e.category
                    : e.category.isEmpty() ? "Unassigned" : e.category;
    if (!merged && !e.split.isEmpty()) kind = "Split · " + kind;
    meta.append(kind);
    if (!merged
        && e.transfer.isEmpty()
        && e.category.isEmpty()
        && e.amount < 0
        && e.accountKind.equals("budget"))
      meta.setSpan(
          new ForegroundColorSpan(AMBER), 0, kind.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    meta.append("  ·  ").append(e.account);
    TextView metaView = single(text("", 13, MUTED));
    metaView.setText(meta);
    col.addView(metaView, margins(-1, -2, 2, 0));
    if (!e.memo.isEmpty()) {
      TextView memo = single(text(e.memo, 13, MUTED));
      memo.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
      col.addView(memo);
    }
    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1);
    cp.setMarginEnd(dp(12));
    r.addView(col, cp);
    // Second line: clearing status on the left, the full signed amount right-aligned. The amount
    // gets every remaining pixel so even very large figures fit on a 320dp screen.
    LinearLayout bottom = row();
    TextView status = text(e.cleared ? "Cleared" : "Uncleared", 11, e.cleared ? GREEN : MUTED);
    status.setTypeface(medium());
    status.setPadding(dp(8), dp(2), dp(8), dp(2));
    status.setBackground(bg(e.cleared ? GREEN_SOFT : BG, 99));
    bottom.addView(status);
    TextView amount = figure(signed(e.amount), 16, e.amount > 0 ? GREEN : INK);
    amount.setGravity(Gravity.END);
    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, -2, 1);
    ap.setMarginStart(dp(12));
    bottom.addView(amount, ap);
    r.setOrientation(LinearLayout.VERTICAL);
    r.setGravity(Gravity.NO_GRAVITY);
    col.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    r.addView(bottom, margins(-1, -2, 8, 0));
  }

  private void files() {
    section("Import", null, null);
    LinearLayout g = group(content);
    action(
        g,
        Glyph.IMPORT,
        ACCENT,
        "Choose CSV",
        "Map columns and formats, then review every row before saving. No bank login needed.",
        () -> pick(IMPORT, "*/*"));
    action(
        g,
        Glyph.IMPORT,
        ACCENT,
        "Import from YNAB",
        "Choose an exported ZIP, or Register and Plan CSV files. Review accounts before importing.",
        () -> startActivity(new Intent(this, YnabImportActivity.class)));

    section("Master CSV", null, null);
    g = group(content);
    action(
        g,
        Glyph.EXPORT,
        ACCENT,
        "Save master CSV",
        "Every transaction: opening balances, categories, notes, clearing status, transfers.",
        () -> export(EXPORT));
    action(
        g,
        Glyph.SYNC,
        ACCENT,
        "Update saved master CSV",
        "Replace the file you chose last time with a fresh copy.",
        this::updateMaster);
    Switch autoMaster = new Switch(this);
    autoMaster.setText("Update it automatically when you leave the app");
    autoMaster.setTextColor(INK);
    autoMaster.setMinHeight(dp(52));
    autoMaster.setPadding(dp(16), dp(8), dp(16), dp(8));
    autoMaster.setTextSize(15);
    Ui.onOff(autoMaster);
    autoMaster.setChecked(getPreferences(0).getBoolean("auto_master", false));
    g.addView(autoMaster, new LinearLayout.LayoutParams(-1, -2));
    autoMaster.setOnCheckedChangeListener(
        (view, on) -> {
          if (on && getPreferences(0).getString(MasterSave.URI, "").isEmpty()) {
            view.setChecked(false);
            notice("Choose where to save the master CSV first.");
            export(EXPORT);
            return;
          }
          getPreferences(0).edit().putBoolean("auto_master", on).apply();
          render();
        });
    masterStatus(g);

    section("Full backup", null, null);
    g = group(content);
    action(
        g,
        Glyph.ARCHIVE,
        ACCENT,
        "Save full backup",
        "JSON that also keeps account types, allocations, currency, and valuation history.",
        () -> export(BACKUP));
    action(
        g,
        Glyph.RESTORE,
        RED,
        "Restore a backup",
        "Replaces everything on this device after you confirm.",
        () -> pick(RESTORE, "*/*"));

    section("Automatic snapshots", null, null);
    g = group(content);
    action(
        g,
        Glyph.RESTORE,
        ACCENT,
        "Undo with a snapshot",
        "Saved daily and before every import or restore, on this phone only (last "
            + Snapshots.KEEP_DAILY
            + " days). Use one to undo a bad import.",
        this::restoreSnapshot);

    section("Settings", null, null);
    g = group(content);
    Switch night = new Switch(this);
    night.setText("Night mode");
    night.setTextColor(INK);
    night.setMinHeight(dp(52));
    night.setPadding(dp(16), dp(8), dp(16), dp(8));
    night.setTextSize(16);
    night.setTypeface(medium());
    Ui.onOff(night);
    night.setChecked(AppAppearance.night(this));
    g.addView(night, new LinearLayout.LayoutParams(-1, -2));
    night.setOnCheckedChangeListener(
        (view, enabled) -> {
          AppAppearance.night(this, enabled);
          recreate();
        });
    Switch lock = new Switch(this);
    lock.setText("App lock");
    lock.setTextColor(INK);
    lock.setMinHeight(dp(52));
    lock.setPadding(dp(16), dp(8), dp(16), dp(0));
    lock.setTextSize(16);
    lock.setTypeface(medium());
    Ui.onOff(lock);
    lock.setChecked(AppLock.enabled(this));
    g.addView(lock, new LinearLayout.LayoutParams(-1, -2));
    TextView lockNote =
        text(
            "Ask for your fingerprint or screen lock when the app opens, and after a minute"
                + " away.",
            13,
            MUTED);
    lockNote.setPadding(dp(16), 0, dp(64), dp(12));
    g.addView(lockNote);
    lock.setOnCheckedChangeListener(
        (view, on) -> {
          if (on && !AppLock.available(this)) {
            view.setChecked(false);
            notice("Set up a screen lock in Android settings first.");
            return;
          }
          AppLock.enabled(this, on);
          notice(on ? "App lock is on." : "App lock is off.");
        });
    LinearLayout cur =
        action(
            g,
            Glyph.COIN,
            ACCENT,
            "Currency",
            "One currency per budget. Changing it does not convert amounts.",
            this::editCurrency);
    cur.addView(pill(db.currency(), ACCENT_SOFT, ACCENT), cur.getChildCount() - 1);

    LinearLayout privacy = row();
    privacy.setGravity(Gravity.TOP);
    privacy.setPadding(dp(16), dp(16), dp(16), dp(16));
    GradientDrawable pd = bg(ACCENT_SOFT, Ui.RADIUS_CARD);
    privacy.setBackground(pd);
    privacy.addView(tile(Glyph.SHIELD, SURFACE, ACCENT));
    LinearLayout pc = column();
    pc.addView(strong("What is a privacy statement?", 15, INK));
    pc.addView(strong("Nothing collected. Nothing shared. Nothing kept anywhere but here.", 13, INK),
        margins(-1, -2, 4, 0));
    pc.addView(
        text(
            "No account, subscription, ads, analytics, or internet permission. Automatic Android"
                + " cloud backup is disabled. Turn on App lock above to ask for your fingerprint or"
                + " screen lock; exports are readable files. Choose local storage in the file picker to keep exports off"
                + " cloud services.",
            13,
            MUTED),
        margins(-1, -2, 4, 0));
    weighted(privacy, pc);
    content.addView(privacy, margins(-1, -2, 18, 8));
    TextView footer = text("Thank Me Later · Your future self will thank you", 12, MUTED);
    footer.setGravity(Gravity.CENTER);
    content.addView(footer, margins(-1, -2, 8, 0));
  }

  private LinearLayout action(
      LinearLayout group, int icon, int tone, String title, String detail, Runnable run) {
    LinearLayout r = item(group, run);
    r.addView(tile(icon, tone == RED ? RED_SOFT : ACCENT_SOFT, tone));
    LinearLayout col = column();
    col.addView(strong(title, 16, tone == RED ? RED : INK));
    col.addView(text(detail, 13, MUTED), margins(-1, -2, 2, 0));
    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1);
    cp.setMarginEnd(dp(8));
    r.addView(col, cp);
    r.addView(chevron(MUTED));
    return r;
  }

  private void snapshot(String reason) {
    try {
      Snapshots.take(this, db, reason);
    } catch (Exception ex) {
      notice("Couldn’t save an automatic snapshot first.");
    }
  }

  private void restoreSnapshot() {
    List<Snapshots.Snapshot> all = Snapshots.list(this);
    if (all.isEmpty()) {
      notice("No snapshots yet. One is saved each day you open the app.");
      return;
    }
    String[] labels = new String[all.size()];
    for (int i = 0; i < labels.length; i++) labels[i] = all.get(i).label;
    boolean[] restored = {true};
    new Ui.Alert(this)
        .setTitle("Restore a snapshot")
        .setItems(
            labels,
            (d, which) ->
                new Ui.Alert(this)
                    .setTitle("Go back to " + labels[which] + "?")
                    .setMessage(
                        "Everything changes back to how it was then. Your current data is saved"
                            + " as a new snapshot first, so you can switch back.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(
                        "Restore",
                        (d2, w) ->
                            attempt(
                                () -> {
                                  try {
                                    String json = Snapshots.read(all.get(which));
                                    Snapshots.take(this, db, "before-restore");
                                    restored[0] = db.restore(json);
                                  } catch (Exception ex) {
                                    throw new IllegalArgumentException(ex.getMessage(), ex);
                                  }
                                  render();
                                  notice("Snapshot restored." + savingsRestoreNote(restored[0]));
                                }))
                    .show())
        .show();
  }

  private void editCurrency() {
    LinearLayout form = column();
    form.addView(
        text("One currency per budget. Changing this label does not convert amounts.", 14, MUTED),
        margins(-1, -2, 0, 12));
    EditText code = field(form, "Three-letter code (USD, EUR, GBP…)", db.currency(), false);
    dialog(
        "Budget currency",
        form,
        "Save",
        () -> {
          db.currency(code.getText().toString().trim().toUpperCase(Locale.ROOT));
          render();
        });
  }

  // ───────────────────────── Forms ─────────────────────────

  private Drawable inputBackground() {
    GradientDrawable idle = bg(SURFACE, 12);
    idle.setStroke(dp(1), LINE);
    GradientDrawable focused = bg(SURFACE, 12);
    focused.setStroke(dp(2), ACCENT);
    StateListDrawable s = new StateListDrawable();
    s.addState(new int[] {android.R.attr.state_focused}, focused);
    s.addState(new int[0], idle);
    return s;
  }

  private TextView label(LinearLayout form, String value) {
    TextView l = strong(value, 13, MUTED);
    form.addView(l, margins(-1, -2, form.getChildCount() == 0 ? 4 : 12, 6));
    return l;
  }

  private EditText field(LinearLayout form, String hint, String value, boolean number) {
    return field(form, hint, value, number, new EditText(this));
  }

  private EditText field(
      LinearLayout form, String hint, String value, boolean number, EditText e) {
    Ui.noLearning(e);
    TextView l = label(form, hint);
    e.setId(View.generateViewId());
    l.setLabelFor(e.getId());
    e.setText(value);
    e.setTextSize(16);
    e.setTextColor(INK);
    e.setSingleLine(true);
    e.setMinHeight(dp(48));
    e.setPadding(dp(14), dp(10), dp(14), dp(10));
    e.setBackground(inputBackground());
    if (number) {
      e.setInputType(
          android.text.InputType.TYPE_CLASS_NUMBER
              | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
              | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
      e.setFontFeatureSettings("tnum");
    }
    form.addView(e, new LinearLayout.LayoutParams(-1, -2));
    return e;
  }

  /** A date shown as YYYY-MM-DD that opens the system calendar instead of the keyboard. */
  private EditText dateField(LinearLayout form, String value) {
    return dateField(form, "Date", value);
  }

  private EditText dateField(LinearLayout form, String label, String value) {
    EditText e = field(form, label, value, false);
    e.setFocusable(false);
    e.setCursorVisible(false);
    e.setContentDescription("Date, " + value + ". Tap to choose a date.");
    e.setOnClickListener(
        v -> {
          LocalDate current;
          try {
            current = LocalDate.parse(e.getText().toString());
          } catch (RuntimeException ignored) {
            current = LocalDate.now();
          }
          AppLock.guard(
                  new DatePickerDialog(
                  this,
                  (picker, y, m, d) -> {
                    String picked = LocalDate.of(y, m + 1, d).toString();
                    e.setText(picked);
                    e.setContentDescription("Date, " + picked + ". Tap to choose a date.");
                  },
                  current.getYear(),
                  current.getMonthValue() - 1,
                  current.getDayOfMonth()))
              .show();
        });
    return e;
  }

  private Spinner spinner(LinearLayout form, String label, List<String> values, int selected) {
    TextView l = label(form, label);
    Spinner s = new Spinner(this);
    s.setId(View.generateViewId());
    l.setLabelFor(s.getId());
    ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
    a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    s.setAdapter(a);
    s.setMinimumHeight(dp(48));
    if (selected >= 0 && selected < values.size()) s.setSelection(selected);
    form.addView(s, new LinearLayout.LayoutParams(-1, -2));
    return s;
  }

  private String choice(Spinner s) {
    return s.getSelectedItem() == null ? "" : s.getSelectedItem().toString();
  }

  private void dialog(String title, LinearLayout form, String positive, Runnable save) {
    dialog(title, form, positive, save, null, null);
  }

  /** {@code neutral}, when given, adds a third button that runs {@code other} and closes. */
  private void dialog(
      String title,
      LinearLayout form,
      String positive,
      Runnable save,
      String neutral,
      Runnable other) {
    ScrollView scroll = new ScrollView(this);
    form.setPadding(dp(24), dp(4), dp(24), dp(12));
    scroll.addView(form);
    AlertDialog.Builder builder =
        new Ui.Alert(this)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(positive, null);
    if (neutral != null) builder.setNeutralButton(neutral, null);
    AlertDialog d = builder.create();
    d.setOnShowListener(
        v -> {
          d.getButton(AlertDialog.BUTTON_POSITIVE)
              .setOnClickListener(
                  b -> {
                    try {
                      save.run();
                      d.dismiss();
                    } catch (Exception ex) {
                      error(ex);
                    }
                  });
          if (neutral != null)
            d.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(
                    b -> {
                      try {
                        other.run();
                        d.dismiss();
                      } catch (Exception ex) {
                        error(ex);
                      }
                    });
        });
    d.show();
  }

  private void addAccount() {
    LinearLayout form = column();
    EditText name = field(form, "Account name", "", false);
    Spinner type = spinner(form, "Account type", AccountTypes.LABELS, 1);
    AmountInput amount =
        new AmountInput(this, "Opening balance", 0L, true, "debt", "money available");
    form.addView(amount);
    EditText date = dateField(form, "Opening date", LocalDate.now().toString());
    form.addView(
        text(
            "Use the balance before the transactions you will import, so you don’t count them"
                + " twice.",
            14,
            MUTED));
    dialog(
        "Add account",
        form,
        "Create",
        () -> {
          String n = name.getText().toString().trim();
          long value = amount.cents();
          String day = Finance.date(date.getText().toString(), "uuuu-MM-dd");
          db.getWritableDatabase().beginTransaction();
          try {
            db.addName("accounts", n);
            String subtype = AccountTypes.IDS.get(type.getSelectedItemPosition());
            db.accountSubtype(n, subtype);
            db.accountKind(n, AccountTypes.defaultKind(subtype));
            Entry e = new Entry();
            e.account = n;
            e.date = day;
            e.payee = "Opening balance";
            e.amount = value;
            db.save(e, false);
            db.getWritableDatabase().setTransactionSuccessful();
          } finally {
            db.getWritableDatabase().endTransaction();
          }
          render();
        });
  }

  private void accountActions(String account) {
    List<String> options =
        new ArrayList<>(
            Arrays.asList(
                "View transactions",
                "Reconcile with bank balance",
                "Add transaction",
                "Rename account",
                "Edit account type"));
    String subtype = db.accountSubtype(account);
    boolean owes =
        subtype.equals("credit_card")
            || subtype.equals("loan")
            || subtype.equals("mortgage")
            || db.accountKind(account).equals("debt")
            || db.balance(account, LocalDate.now().toString()) < 0;
    if (owes && db.envelope(account).isEmpty()) options.add("Add payoff envelope");
    new Ui.Alert(this)
        .setTitle(account)
        .setItems(
            options.toArray(new String[0]),
            (d, which) -> {
              if (which == 5) {
                payoffEnvelope(account);
                return;
              }
              if (which == 0) {
                search = "";
                searchDraft = null;
                accountFilter = account;
                categoryFilter = "";
                clearReportFilter();
                filterMonth = false;
                onlyUncategorized = false;
                tab = 2;
                render();
              } else if (which == 1) reconcile(account);
              else if (which == 2) editEntry(null, account);
              else if (which == 3) renameAccount(account);
              else editAccountType(account);
            })
        .show();
  }

  private void payoffEnvelope(String account) {
    boolean budget = db.accountKind(account).equals("budget");
    LinearLayout form = column();
    // Offer a new category, or one the user already made for this debt (linked ones excluded).
    Set<String> linked = new HashSet<>();
    for (String a : db.names("accounts")) if (!db.envelope(a).isEmpty()) linked.add(db.envelope(a));
    List<String> choices = new ArrayList<>(), labels = new ArrayList<>();
    choices.add("");
    labels.add("New category: " + account);
    int preselect = 0;
    for (String c : db.names("categories"))
      if (!linked.contains(c)) {
        if (preselect == 0 && c.toLowerCase(Locale.ROOT).contains(account.toLowerCase(Locale.ROOT)))
          preselect = choices.size();
        choices.add(c);
        labels.add(c);
      }
    Spinner use = spinner(form, "Envelope", labels, preselect);
    form.addView(
        text(
            budget
                ? "The envelope goes under Credit Card Payments. The card's opening"
                    + " balance moves into it, so it shows the debt you still need to cover"
                    + " instead of lowering Ready to assign. Assign money to it, or use Cover"
                    + " overspending, until it reaches zero. New card spending still comes from"
                    + " the categories you buy with."
                : "The envelope goes under Debt Payments. Assign each month's"
                    + " payment to it. Transfers from your budget to " + account + " are paid"
                    + " from this envelope.",
            14,
            MUTED));
    dialog(
        "Payoff envelope",
        form,
        "Add",
        () -> {
          String name = db.addEnvelope(account, choices.get(use.getSelectedItemPosition()));
          long moved =
              db.scalar(
                  "SELECT COALESCE(SUM(amount),0) FROM entries WHERE account=? AND category=?",
                  account,
                  name);
          tab = 1;
          render();
          if (!budget) notice(name + " is ready. Assign this month's payment to it.");
          else if (moved < 0)
            notice("Moved the " + money(-moved) + " opening balance into " + name + ".");
          else
            new Ui.Alert(this)
                .setTitle(name + " is ready")
                .setMessage(
                    account
                        + " has no opening balance transaction to move, so the envelope starts at "
                        + money(0)
                        + ". If the debt came in another way, open that transaction in"
                        + " Activity and choose "
                        + name
                        + " as its category.")
                .setPositiveButton("OK", null)
                .show();
        });
  }

  private void reconcile(String account) {
    String today = LocalDate.now().toString();
    long cleared = db.clearedBalance(account, today), working = db.balance(account, today);
    LinearLayout form = column();
    form.addView(
        text(
            "Cleared balance "
                + money(cleared)
                + (working == cleared
                    ? "."
                    : " · with uncleared transactions " + money(working) + ".")
                + " Enter the current balance your bank shows.",
            14,
            MUTED));
    AmountInput bank =
        new AmountInput(this, "Bank balance", cleared, cleared >= 0, "owed", "available");
    form.addView(bank);
    dialog(
        "Reconcile " + account,
        form,
        "Check",
        () -> {
          long actual = bank.cents();
          if (actual == cleared) {
            notice("Matches your bank. Cleared transactions are correct.");
          } else if (actual == working) {
            db.clearAll(account, today);
            render();
            notice("Matches once uncleared transactions are included. They are now cleared.");
          } else {
            long difference = Math.subtractExact(actual, cleared);
            new Ui.Alert(this)
                .setTitle("Balances differ by " + money(difference))
                .setMessage(
                    "Look for missing or duplicate transactions first. If you can’t find the"
                        + " difference, add a cleared adjustment dated today so the cleared balance"
                        + " matches your bank. In a budget account it changes Ready to assign.")
                .setNegativeButton("Keep looking", null)
                .setPositiveButton(
                    "Add adjustment",
                    (d, w) ->
                        attempt(
                            () -> {
                              Entry adj = new Entry();
                              adj.account = account;
                              adj.date = LocalDate.now().toString();
                              adj.payee = "Reconciliation adjustment";
                              adj.amount = difference;
                              adj.cleared = true;
                              db.save(adj, false);
                              render();
                            }))
                .show();
          }
        });
  }

  private void editAccountType(String account) {
    LinearLayout form = column();
    Spinner type =
        spinner(
            form,
            "Account type",
            AccountTypes.LABELS,
            AccountTypes.IDS.indexOf(db.accountSubtype(account)));
    List<String> kinds = Arrays.asList("budget", "investment", "debt", "asset");
    Spinner treatment =
        spinner(
            form,
            "Budget treatment",
            Arrays.asList(
                "In my budget (counts toward Ready to assign)",
                "Tracking only: investment",
                "Tracking only: loan or mortgage",
                "Tracking only: other asset"),
            kinds.indexOf(db.accountKind(account)));
    // Picking a type moves budget treatment to that type's usual setting, so an investment stops
    // counting toward Ready to assign. The owner can still choose otherwise afterwards.
    int startType = type.getSelectedItemPosition();
    type.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(
              android.widget.AdapterView<?> parent, View view, int position, long id) {
            if (position == startType) return;
            treatment.setSelection(
                kinds.indexOf(AccountTypes.defaultKind(AccountTypes.IDS.get(position))));
          }

          @Override
          public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
    form.addView(
        text(
            "Checking, savings, cash and credit cards normally belong in your budget. Loans,"
                + " mortgages and investments normally use tracking: they count toward net worth"
                + " but not Ready to assign. Changing budget treatment recalculates available"
                + " money and spending reports.",
            14,
            MUTED));
    dialog(
        account,
        form,
        "Save",
        () -> {
          String subtype = AccountTypes.IDS.get(type.getSelectedItemPosition()),
              kind = kinds.get(treatment.getSelectedItemPosition());
          Runnable save =
              () -> {
                db.getWritableDatabase().beginTransaction();
                try {
                  db.accountSubtype(account, subtype);
                  db.accountKind(account, kind);
                  db.getWritableDatabase().setTransactionSuccessful();
                } finally {
                  db.getWritableDatabase().endTransaction();
                }
                render();
              };
          if (subtype.equals("credit_card") && !kind.equals("budget"))
            new Ui.Alert(this)
                .setTitle("Keep this card out of the budget?")
                .setMessage(
                    "As tracking, purchases on "
                        + account
                        + " won't come out of your categories and its debt won't show on the"
                        + " Budget tab. Most people keep credit cards in the budget.")
                .setNegativeButton("Keep in budget", (d, w) -> attempt(() -> {
                  db.accountSubtype(account, subtype);
                  db.accountKind(account, "budget");
                  render();
                }))
                .setPositiveButton("Use tracking", (d, w) -> attempt(save))
                .show();
          else save.run();
        });
  }

  private void renameAccount(String account) {
    LinearLayout form = column();
    EditText name = field(form, "Account name", account, false);
    form.addView(
        text("Transactions, transfers, balances and account settings are kept.", 14, MUTED));
    dialog(
        "Rename account",
        form,
        "Save",
        () -> {
          // Bring an older selection into the budget first, so the rename carries it along.
          CashFlowActivity.savingsAccounts(this, db);
          String renamed = name.getText().toString().trim();
          db.rename("accounts", account, renamed);
          if (accountFilter.equals(account)) accountFilter = renamed;
          render();
        });
  }

  private void categoryActions(String category, long available) {
    List<String> options = new ArrayList<>();
    if (available < 0) options.add("Cover overspending");
    options.addAll(
        Arrays.asList(
            "Set assigned amount",
            "Move money to another category",
            "View transactions",
            "Rename category",
            "Change group"));
    new Ui.Alert(this)
        .setTitle(category + " · " + money(available) + " available")
        .setItems(
            options.toArray(new String[0]),
            (d, which) -> {
              String op = options.get(which);
              if (op.equals("Cover overspending")) moveMoney(category, false, -available);
              else if (op.equals("Set assigned amount")) allocation(category);
              else if (op.startsWith("Move money")) moveMoney(category, true, Math.max(0, available));
              else if (op.equals("Rename category")) renameCategory(category);
              else if (op.equals("Change group")) changeGroup(category);
              else {
                categoryFilter = category;
                accountFilter = "";
                search = "";
                searchDraft = null;
                onlyUncategorized = false;
                clearReportFilter();
                filterMonth = true;
                tab = 2;
                render();
              }
            })
        .show();
  }

  /** {@code fixedIsSource}: money leaves {@code fixed}; otherwise it arrives there. */
  private void moveMoney(String fixed, boolean fixedIsSource, long suggested) {
    String m = month.toString();
    List<String> others = new ArrayList<>(), labels = new ArrayList<>();
    for (String c : db.names("categories"))
      if (!c.equals(fixed)) {
        others.add(c);
        labels.add(c + " · " + money(db.available(m, c)));
      }
    if (others.isEmpty()) {
      notice("Add another category first.");
      return;
    }
    LinearLayout form = column();
    form.addView(
        text(
            (fixedIsSource ? "From " + fixed : "To " + fixed)
                + " in "
                + month.format(DateTimeFormatter.ofPattern("MMMM uuuu", Locale.getDefault()))
                + ". Both assigned amounts change together.",
            14,
            MUTED));
    int best = 0;
    if (!fixedIsSource)
      for (int i = 1; i < others.size(); i++)
        if (db.available(m, others.get(i)) > db.available(m, others.get(best))) best = i;
    Spinner other =
        spinner(form, fixedIsSource ? "To category" : "Take from category", labels, best);
    EditText amount = field(form, "Amount", suggested > 0 ? Finance.decimal(suggested) : "", true);
    dialog(
        fixedIsSource ? "Move money" : "Cover overspending",
        form,
        "Move",
        () -> {
          String picked = others.get(other.getSelectedItemPosition());
          long cents = Finance.cents(amount.getText().toString(), false);
          if (fixedIsSource) db.moveMoney(m, fixed, picked, cents);
          else db.moveMoney(m, picked, fixed, cents);
          render();
          notice("Moved " + money(cents) + ".");
        });
  }

  private void allocation(String category) {
    LinearLayout form = column();
    long assigned = db.assigned(month.toString(), category);
    AmountInput amount =
        new AmountInput(
            this,
            "Total assigned in " + month,
            assigned,
            assigned >= 0,
            "release money",
            "assign money");
    form.addView(amount);
    form.addView(
        text(
            "Available now "
                + money(db.available(month.toString(), category))
                + " · Ready to assign "
                + money(db.ready(month.toString()))
                + ". This replaces this month’s assigned amount; a negative amount releases money"
                + " back to Ready to assign.",
            14,
            MUTED));
    dialog(
        category,
        form,
        "Save",
        () -> {
          db.allocate(month.toString(), category, amount.cents());
          render();
        });
  }

  private void renameCategory(String category) {
    LinearLayout form = column();
    EditText name = field(form, "Category name", category, false);
    form.addView(
        text("Past transactions and all monthly assigned amounts keep this category.", 14, MUTED));
    dialog(
        "Rename category",
        form,
        "Save",
        () -> {
          String renamed = name.getText().toString().trim();
          db.rename("categories", category, renamed);
          if (categoryFilter.equals(category)) categoryFilter = renamed;
          if (reportCategory.equals(category)) reportCategory = renamed;
          render();
        });
  }

  private void editEntry(Entry original) {
    editEntry(original, accountFilter);
  }

  /** {@code preferredAccount} preselects the account for a new transaction. */
  private void editEntry(Entry original, String preferredAccount) {
    List<String> accounts = db.names("accounts");
    if (accounts.isEmpty()) {
      addAccount();
      return;
    }
    Entry e = original == null ? new Entry() : original;
    LinearLayout form = column();
    AutoCompleteTextView payee = new AutoCompleteTextView(this);
    field(form, "Payee / description", e.payee, false, payee);
    payee.setThreshold(1);
    payee.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, db.payees()));
    Map<String, String> remembered = db.payeeCategories();
    AmountInput amount =
        new AmountInput(
            this,
            "Amount",
            original == null ? null : e.amount,
            original != null && e.amount >= 0,
            "money out",
            "money in");
    form.addView(amount);
    EditText date = dateField(form, e.date);
    Spinner account =
        spinner(
            form,
            "Account",
            accounts,
            Math.max(0, accounts.indexOf(original == null ? preferredAccount : e.account)));
    List<String> categories = new ArrayList<>();
    categories.add("Unassigned / income");
    categories.addAll(db.names("categories"));
    Spinner category =
        spinner(
            form,
            "Category",
            categories,
            e.category.isEmpty() ? 0 : categories.indexOf(e.category));
    TextView trackingHint = text("", 13, AMBER);
    form.addView(trackingHint, margins(-1, -2, 4, 0));
    Runnable showTracking =
        () -> {
          String picked = choice(account);
          boolean tracking = !picked.isEmpty() && !db.accountKind(picked).equals("budget");
          trackingHint.setVisibility(tracking ? View.VISIBLE : View.GONE);
          trackingHint.setText(
              picked
                  + " is a tracking account, so categories here don't change the budget. To"
                  + " budget its purchases, tap it on Overview → Edit account type → In my"
                  + " budget.");
        };
    showTracking.run();
    account.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(
              android.widget.AdapterView<?> parent, View view, int position, long id) {
            showTracking.run();
          }

          @Override
          public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
    // A new transaction gets the category last used for the same payee.
    Runnable recall =
        () -> {
          if (original != null || category.getSelectedItemPosition() != 0) return;
          String known =
              remembered.get(payee.getText().toString().trim().toLowerCase(Locale.ROOT));
          if (known != null && categories.contains(known))
            category.setSelection(categories.indexOf(known));
        };
    payee.setOnItemClickListener((parent, v, pos, id) -> recall.run());
    payee.setOnFocusChangeListener(
        (v, focused) -> {
          if (!focused) recall.run();
        });
    EditText memo = field(form, "Memo", e.memo, false);
    CheckBox cleared = new CheckBox(this);
    cleared.setText("Cleared at institution");
    cleared.setChecked(e.cleared);
    form.addView(cleared);
    Spinner repeat = null;
    if (original == null) {
      List<String> repeats = new ArrayList<>();
      repeats.add("Doesn’t repeat");
      repeats.addAll(Recurring.LABELS);
      repeat = spinner(form, "Repeat", repeats, 0);
    }
    Spinner repeatChoice = repeat;
    boolean canSplit = original == null || (e.transfer.isEmpty() && e.split.isEmpty());
    Runnable split =
        () -> {
          Entry seed = new Entry();
          seed.payee = payee.getText().toString().trim();
          seed.date = Finance.date(date.getText().toString(), "uuuu-MM-dd");
          seed.account = choice(account);
          seed.category = category.getSelectedItemPosition() == 0 ? "" : choice(category);
          seed.memo = memo.getText().toString();
          seed.cleared = cleared.isChecked();
          try {
            seed.amount = amount.cents();
          } catch (RuntimeException blank) {
            seed.amount = 0;
          }
          splitEditor(Collections.singletonList(seed), original == null ? null : original.id);
        };
    dialog(
        original == null ? "New transaction" : "Edit transaction",
        form,
        "Save",
        () -> {
          Entry saved = new Entry();
          saved.id = e.id;
          saved.amount = amount.cents();
          saved.date = Finance.date(date.getText().toString(), "uuuu-MM-dd");
          saved.payee = payee.getText().toString().trim();
          saved.account = choice(account);
          saved.category = category.getSelectedItemPosition() == 0 ? "" : choice(category);
          saved.memo = memo.getText().toString();
          saved.cleared = cleared.isChecked();
          if (repeatChoice != null && repeatChoice.getSelectedItemPosition() > 0) {
            Recurring r = new Recurring();
            r.every = Recurring.EVERY.get(repeatChoice.getSelectedItemPosition() - 1);
            r.start = saved.date;
            r.account = saved.account;
            r.category = saved.category;
            r.payee = saved.payee;
            r.memo = saved.memo;
            r.amount = saved.amount;
            db.saveRecurring(r);
            int entered = db.postDueRecurring(LocalDate.now().toString());
            render();
            notice(
                r.label()
                    + " from "
                    + r.start
                    + (entered > 0 ? ". Entered " + entered + " so far." : ". Find it in Recurring."));
            return;
          }
          db.save(saved, original != null);
          render();
        },
        canSplit ? "Split" : null,
        split);
  }

  /** One category line in the split editor. */
  private static final class SplitLine {
    Spinner category;
    EditText amount, memo;
  }

  private SplitLine splitLine(
      LinearLayout lines, List<String> categories, Entry part, Runnable changed) {
    SplitLine line = new SplitLine();
    LinearLayout box = column();
    box.setBackground(Ui.card(this));
    box.setPadding(dp(10), dp(6), dp(10), dp(10));
    LinearLayout top = row();
    line.category = new Spinner(this);
    ArrayAdapter<String> a =
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, categories);
    a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    line.category.setAdapter(a);
    line.category.setContentDescription("Category for line " + (lines.getChildCount() + 1));
    line.category.setMinimumHeight(dp(48));
    if (!part.category.isEmpty() && categories.contains(part.category))
      line.category.setSelection(categories.indexOf(part.category));
    weighted(top, line.category);
    line.amount = new EditText(this);
    Ui.noLearning(line.amount);
    line.amount.setHint("0.00");
    line.amount.setText(part.amount == 0 ? "" : Finance.decimal(Math.abs(part.amount)));
    line.amount.setInputType(
        android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
    line.amount.setFontFeatureSettings("tnum");
    line.amount.setGravity(Gravity.END);
    line.amount.setTextColor(INK);
    line.amount.setBackground(inputBackground());
    line.amount.setPadding(dp(12), dp(8), dp(12), dp(8));
    line.amount.setContentDescription("Amount for line " + (lines.getChildCount() + 1));
    line.amount.addTextChangedListener(
        new android.text.TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence t, int a, int b, int c) {}

          @Override
          public void onTextChanged(CharSequence t, int a, int b, int c) {}

          @Override
          public void afterTextChanged(android.text.Editable t) {
            changed.run();
          }
        });
    top.addView(line.amount, new LinearLayout.LayoutParams(dp(120), dp(48)));
    box.addView(top);
    line.memo = new EditText(this);
    Ui.noLearning(line.memo);
    line.memo.setHint("Memo (optional)");
    line.memo.setText(part.memo);
    line.memo.setSingleLine(true);
    line.memo.setTextSize(14);
    line.memo.setTextColor(INK);
    line.memo.setBackground(inputBackground());
    line.memo.setPadding(dp(12), dp(8), dp(12), dp(8));
    box.addView(line.memo, margins(-1, dp(44), 6, 0));
    lines.addView(box, margins(-1, -2, 0, 8));
    return line;
  }

  /**
   * Edits a transaction divided across categories, such as one store receipt covering groceries
   * and household items. {@code replaceId} is an ordinary transaction being turned into a split.
   */
  private void splitEditor(List<Entry> seed, String replaceId) {
    boolean hasOut = false, hasIn = false;
    for (Entry s : seed) {
      hasOut |= s.amount < 0;
      hasIn |= s.amount > 0;
    }
    if (hasOut && hasIn) {
      // The editor gives every line one direction, so saving would turn refund lines into
      // spending (or the reverse) and change the total. Such splits come from a backup or master
      // CSV; leave them exactly as they are.
      new Ui.Alert(this)
          .setTitle("This split can’t be edited here")
          .setMessage(
              "It has both money in and money out lines, like a purchase and a refund on one"
                  + " receipt. Editing it here would change its total, so it stays as it is. You"
                  + " can still mark it cleared or delete it.")
          .setPositiveButton("OK", null)
          .show();
      return;
    }
    Entry first = seed.get(0);
    List<String> accounts = db.names("accounts");
    List<String> categories = new ArrayList<>();
    categories.add("Unassigned / income");
    categories.addAll(db.names("categories"));
    long seedTotal = 0;
    for (Entry s : seed) seedTotal += s.amount;
    LinearLayout form = column();
    AutoCompleteTextView payee = new AutoCompleteTextView(this);
    field(form, "Payee / description", first.payee, false, payee);
    payee.setThreshold(1);
    payee.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, db.payees()));
    EditText date = dateField(form, first.date);
    Spinner account =
        spinner(form, "Account", accounts, Math.max(0, accounts.indexOf(first.account)));
    Spinner direction =
        spinner(
            form,
            "Direction",
            Arrays.asList("Money out (spending)", "Money in (income or refund)"),
            seedTotal > 0 ? 1 : 0);
    CheckBox cleared = new CheckBox(this);
    cleared.setText("Cleared at institution");
    boolean allCleared = true;
    for (Entry s : seed) allCleared &= s.cleared;
    cleared.setChecked(allCleared);
    form.addView(cleared);
    label(form, "Categories");
    form.addView(
        text("Enter each part as a positive amount. Leave a line blank to remove it.", 13, MUTED),
        margins(-1, -2, 0, 8));
    LinearLayout lines = column();
    form.addView(lines, new LinearLayout.LayoutParams(-1, -2));
    TextView total = strong("", 15, INK);
    List<SplitLine> all = new ArrayList<>();
    Runnable update =
        () -> {
          long sum = 0;
          boolean ok = true;
          for (SplitLine l : all) {
            String t = l.amount.getText().toString().trim();
            if (t.isEmpty()) continue;
            try {
              sum += Math.abs(Finance.cents(t, false));
            } catch (RuntimeException ex) {
              ok = false;
            }
          }
          total.setText(ok ? "Total " + money(sum) : "Check the amounts");
        };
    for (Entry s : seed) all.add(splitLine(lines, categories, s, update));
    if (all.size() < 2) all.add(splitLine(lines, categories, new Entry(), update));
    Button more =
        button(
            "Add another line",
            Glyph.PLUS,
            GHOST,
            () -> {
              all.add(splitLine(lines, categories, new Entry(), update));
              all.get(all.size() - 1).category.requestFocus();
            });
    form.addView(more, margins(-2, -2, 0, 4));
    form.addView(total, margins(-1, -2, 4, 0));
    update.run();
    dialog(
        "Split transaction",
        form,
        "Save",
        () -> {
          String day = Finance.date(date.getText().toString(), "uuuu-MM-dd");
          boolean in = direction.getSelectedItemPosition() == 1;
          List<Entry> parts = new ArrayList<>();
          for (SplitLine l : all) {
            String t = l.amount.getText().toString().trim();
            if (t.isEmpty()) continue;
            long c = Finance.cents(t, false);
            if (c <= 0)
              throw new IllegalArgumentException(
                  "Enter each part as a positive amount, and choose money in or out above.");
            Entry p = new Entry();
            p.date = day;
            p.account = choice(account);
            p.payee = payee.getText().toString().trim();
            p.category =
                l.category.getSelectedItemPosition() == 0 ? "" : l.category.getSelectedItem().toString();
            p.memo = l.memo.getText().toString();
            p.amount = in ? c : -c;
            p.cleared = cleared.isChecked();
            p.split = first.split;
            parts.add(p);
          }
          if (parts.isEmpty()) throw new IllegalArgumentException("Enter at least one amount.");
          if (parts.size() == 1) {
            // One line left: keep it as an ordinary transaction.
            Entry only = parts.get(0);
            only.split = "";
            if (replaceId != null) only.id = replaceId;
            // Delete the old split and save its replacement together: a rejected save (say, a
            // blank payee) must leave the original split in place.
            android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransaction();
            try {
              if (!first.split.isEmpty()) db.delete(first);
              db.save(only, replaceId != null);
              sql.setTransactionSuccessful();
            } finally {
              sql.endTransaction();
            }
          } else db.saveSplit(replaceId, parts);
          render();
        });
  }

  // ───────────────────────── Recurring ─────────────────────────

  private void recurringRow(LinearLayout group, Recurring r, Runnable action) {
    LinearLayout row = item(group, action);
    row.addView(tile(Glyph.SYNC, ACCENT_SOFT, ACCENT));
    LinearLayout col = column();
    col.addView(single(strong(r.payee, 15, INK)));
    col.addView(
        single(text(r.label() + " · next " + dayLabel(r.next().toString()), 13, MUTED)),
        margins(-1, -2, 2, 0));
    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1);
    cp.setMarginEnd(dp(8));
    row.addView(col, cp);
    row.addView(figure(signed(r.amount), 15, r.amount > 0 ? GREEN : INK));
  }

  private void recurringList() {
    LinearLayout form = column();
    List<Recurring> rules = db.recurring();
    AlertDialog[] shown = new AlertDialog[1];
    if (rules.isEmpty())
      form.addView(
          text(
              "Nothing repeats yet. Add rent, a paycheck or a subscription and it is entered on"
                  + " its date, uncleared, each time you open the app.",
              14,
              MUTED));
    else {
      LinearLayout g = group(form);
      for (Recurring r : rules)
        recurringRow(
            g,
            r,
            () -> {
              shown[0].dismiss();
              recurringActions(r);
            });
      form.addView(
          text("Each one is entered on its date, uncleared, when you open the app.", 13, MUTED),
          margins(-1, -2, 8, 0));
    }
    ScrollView sv = new ScrollView(this);
    form.setPadding(dp(16), dp(4), dp(16), dp(8));
    sv.addView(form);
    shown[0] =
        new Ui.Alert(this)
            .setTitle("Recurring")
            .setView(sv)
            .setNegativeButton("Close", null)
            .setPositiveButton("Add", (d, w) -> editRecurring(null))
            .show();
  }

  private void recurringActions(Recurring r) {
    String[] options = {"Edit", "Skip " + dayLabel(r.next().toString()), "Delete"};
    new Ui.Alert(this)
        .setTitle(r.payee)
        .setItems(
            options,
            (d, n) -> {
              if (n == 0) editRecurring(r);
              else if (n == 1)
                attempt(
                    () -> {
                      db.skipRecurring(r);
                      render();
                      notice("Skipped. Next: " + dayLabel(r.next().toString()) + ".");
                    });
              else
                new Ui.Alert(this)
                    .setTitle("Stop repeating " + r.payee + "?")
                    .setMessage("Transactions already entered are kept.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(
                        "Delete",
                        (a, b) ->
                            attempt(
                                () -> {
                                  db.deleteRecurring(r.id);
                                  render();
                                }))
                    .show();
            })
        .show();
  }

  private void editRecurring(Recurring existing) {
    List<String> accounts = db.names("accounts");
    if (accounts.isEmpty()) {
      addAccount();
      return;
    }
    Recurring r = existing == null ? new Recurring() : existing;
    // The schedule as saved, so a save that fails part way can be tried again from it.
    String savedStart = r.start, savedEvery = r.every;
    int savedPosted = r.posted, savedBase = r.base;
    LinearLayout form = column();
    AutoCompleteTextView payee = new AutoCompleteTextView(this);
    field(form, "Payee / description", r.payee, false, payee);
    payee.setThreshold(1);
    payee.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, db.payees()));
    AmountInput amount =
        new AmountInput(
            this,
            "Amount",
            existing == null ? null : r.amount,
            existing != null && r.amount > 0,
            "money out",
            "money in");
    form.addView(amount);
    Spinner every = spinner(form, "Repeat", Recurring.LABELS, Recurring.EVERY.indexOf(r.every));
    String nextDate = r.next().toString();
    EditText next = dateField(form, "Next date", nextDate);
    Spinner account =
        spinner(form, "Account", accounts, Math.max(0, accounts.indexOf(r.account)));
    List<String> categories = new ArrayList<>();
    categories.add("Unassigned / income");
    categories.addAll(db.names("categories"));
    Spinner category =
        spinner(
            form,
            "Category",
            categories,
            r.category.isEmpty() ? 0 : Math.max(0, categories.indexOf(r.category)));
    EditText memo = field(form, "Memo", r.memo, false);
    dialog(
        existing == null ? "New recurring transaction" : "Edit recurring",
        form,
        "Save",
        () -> {
          r.start = savedStart;
          r.every = savedEvery;
          r.posted = savedPosted;
          r.base = savedBase;
          String chosen = Finance.date(next.getText().toString(), "uuuu-MM-dd");
          String newEvery = Recurring.EVERY.get(every.getSelectedItemPosition());
          // Changing the date or the interval restarts the schedule from the chosen date; what was
          // already entered stays, and the next occurrence is still entered exactly once.
          if (existing == null) {
            r.start = chosen;
            r.every = newEvery;
          } else r.reschedule(chosen, newEvery);
          r.payee = payee.getText().toString().trim();
          r.amount = amount.cents();
          r.account = choice(account);
          r.category = category.getSelectedItemPosition() == 0 ? "" : choice(category);
          r.memo = memo.getText().toString();
          db.saveRecurring(r);
          int entered = db.postDueRecurring(LocalDate.now().toString());
          render();
          if (entered > 0) notice("Entered " + entered + " due so far.");
        });
  }

  private void entryActions(Entry e) {
    if (!e.split.isEmpty()) {
      String[] choices = {"Edit split", "Toggle cleared", "Delete split"};
      new Ui.Alert(this)
          .setTitle(e.payee)
          .setItems(
              choices,
              (d, n) -> {
                if (n == 0) splitEditor(db.splitParts(e.split), null);
                else if (n == 1)
                  attempt(
                      () -> {
                        Entry whole = e;
                        if (!mergedRows.contains(e)) {
                          // A single part was tapped: toggle the whole split from its state.
                          whole = new Entry();
                          whole.split = e.split;
                          whole.cleared = true;
                          for (Entry p : db.splitParts(e.split)) whole.cleared &= p.cleared;
                        }
                        db.cleared(whole);
                        render();
                      });
                else
                  new Ui.Alert(this)
                      .setTitle("Delete every part of this split?")
                      .setMessage("This cannot be undone.")
                      .setNegativeButton("Cancel", null)
                      .setPositiveButton(
                          "Delete",
                          (a, b) ->
                              attempt(
                                  () -> {
                                    db.delete(e);
                                    render();
                                  }))
                      .show();
              })
          .show();
      return;
    }
    String[] options =
        e.transfer.isEmpty()
            ? new String[] {"Edit", "Toggle cleared", "Delete"}
            : new String[] {"Edit transfer", "Toggle cleared", "Delete transfer pair"};
    new Ui.Alert(this)
        .setTitle(e.payee)
        .setItems(
            options,
            (d, n) -> {
              String op = options[n];
              if (op.equals("Edit")) editEntry(e);
              else if (op.equals("Edit transfer")) editTransfer(e);
              else if (op.equals("Toggle cleared"))
                attempt(
                    () -> {
                      db.cleared(e);
                      render();
                    });
              else
                new Ui.Alert(this)
                    .setTitle(
                        "Delete "
                            + (e.transfer.isEmpty()
                                ? "transaction?"
                                : "both sides of this transfer?"))
                    .setMessage("This cannot be undone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(
                        "Delete",
                        (a, b) ->
                            attempt(
                                () -> {
                                  db.delete(e);
                                  render();
                                }))
                    .show();
            })
        .show();
  }

  private void transfer() {
    List<String> accounts = db.names("accounts");
    if (accounts.size() < 2) {
      notice("Add at least two accounts first.");
      return;
    }
    LinearLayout form = column();
    Spinner from = spinner(form, "From", accounts, 0), to = spinner(form, "To", accounts, 1);
    EditText amount = field(form, "Amount to transfer", "", true),
        date = dateField(form, LocalDate.now().toString());
    dialog(
        "Move between accounts",
        form,
        "Transfer",
        () -> {
          if (choice(from).equals(choice(to)))
            throw new IllegalArgumentException("Choose different accounts.");
          long value = Finance.cents(amount.getText().toString(), false);
          if (value <= 0) throw new IllegalArgumentException("Enter a positive transfer amount.");
          Entry a = new Entry(), b = new Entry();
          a.account = choice(from);
          b.account = choice(to);
          a.date = b.date = Finance.date(date.getText().toString(), "uuuu-MM-dd");
          a.amount = -value;
          b.amount = value;
          a.payee = "Transfer to " + b.account;
          b.payee = "Transfer from " + a.account;
          a.transfer = b.transfer = UUID.randomUUID().toString();
          a.category = db.transferCategory(a.account, b.account);
          db.importEntries(Arrays.asList(a, b), false);
          render();
        });
  }

  private void editTransfer(Entry selected) {
    List<Entry> pair = new ArrayList<>();
    for (Entry e : db.entries()) if (e.transfer.equals(selected.transfer)) pair.add(e);
    if (pair.size() != 2) {
      notice("This transfer no longer exists.");
      return;
    }
    Entry outgoing = pair.get(0).amount < 0 ? pair.get(0) : pair.get(1);
    Entry incoming = pair.get(0).amount > 0 ? pair.get(0) : pair.get(1);
    List<String> accounts = db.names("accounts");
    LinearLayout form = column();
    Spinner from = spinner(form, "From", accounts, accounts.indexOf(outgoing.account));
    Spinner to = spinner(form, "To", accounts, accounts.indexOf(incoming.account));
    EditText amount = field(form, "Amount to transfer", Finance.decimal(incoming.amount), true);
    EditText date = dateField(form, outgoing.date);
    form.addView(
        text(
            "Both sides update together. Notes and cleared status are kept. Money sent to tracking"
                + " accounts leaves your budget.",
            14,
            MUTED));
    dialog(
        "Edit transfer",
        form,
        "Save",
        () -> {
          db.editTransfer(
              selected.transfer,
              choice(from),
              choice(to),
              Finance.date(date.getText().toString(), "uuuu-MM-dd"),
              Finance.cents(amount.getText().toString(), false));
          render();
        });
  }

  private void pick(int code, String mime) {
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    i.setType(mime);
    i.addCategory(Intent.CATEGORY_OPENABLE);
    startActivityForResult(i, code);
  }

  private void export(int code) {
    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    i.setType(code == EXPORT ? "text/csv" : "application/json");
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.putExtra(
        Intent.EXTRA_TITLE,
        code == EXPORT
            ? "thank-me-later-master.csv"
            : "thank-me-later-backup-" + LocalDate.now() + ".json");
    i.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    startActivityForResult(i, code);
  }

  static final int MAX_FILE_BYTES = 25 * 1024 * 1024;

  private String read(Uri uri) throws IOException {
    try (InputStream in = getContentResolver().openInputStream(uri);
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      if (in == null) throw new IOException("Could not open file.");
      byte[] chunk = new byte[8192];
      int count;
      while ((count = in.read(chunk)) != -1) {
        // Backups and master CSVs grow with history: 25 MB holds well over 50,000 transactions.
        if (out.size() + count > MAX_FILE_BYTES)
          throw new IOException("Choose a file smaller than 25 MB.");
        out.write(chunk, 0, count);
      }
      return YnabImport.decode(out.toByteArray());
    }
  }

  private boolean write(Uri uri, String value) throws IOException {
    return writeVerified(getApplicationContext(), uri, value);
  }

  /**
   * Writes the whole file, then reads it back and compares, so a provider that truncated or
   * mangled it is reported instead of silently leaving a bad backup. Returns false when the
   * location can't be read back, so the write could not be checked.
   */
  static boolean writeVerified(Context context, Uri uri, String value) throws IOException {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
      if (out == null) throw new IOException("Could not write file.");
      out.write(bytes);
    }
    try (InputStream in = context.getContentResolver().openInputStream(uri);
        ByteArrayOutputStream back = new ByteArrayOutputStream()) {
      if (in == null) return false; // Write-only providers can't be checked.
      byte[] chunk = new byte[8192];
      int n;
      while ((n = in.read(chunk)) != -1 && back.size() <= bytes.length) back.write(chunk, 0, n);
      if (!Arrays.equals(bytes, back.toByteArray()))
        throw new IOException(
            "The saved file doesn't match your data. Choose another location and save again.");
      return true;
    } catch (SecurityException noReadAccess) {
      // Some providers grant write access only; the write itself succeeded.
      return false;
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    try {
      if (request == IMPORT) {
        importText = read(uri);
        mapImport(null);
      } else if (request == RESTORE) {
        String json = read(uri);
        new org.json.JSONObject(json);
        new Ui.Alert(this)
            .setTitle("Replace your entire budget?")
            .setMessage(
                "This replaces all accounts, transactions, and allocations with the backup. Save a"
                    + " full backup first if you want to keep your current data.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Replace & restore",
                (d, w) -> {
                  try {
                    snapshot("before-restore");
                    boolean withSavings = db.restore(json);
                    render();
                    notice("Budget restored." + savingsRestoreNote(withSavings));
                  } catch (Exception ex) {
                    error(ex);
                  }
                })
            .show();
      } else if (request == BACKUP) {
        boolean checked = write(uri, db.backup());
        savedOffDevice();
        notice(savedMessage(checked));
      } else if (request == EXPORT) {
        exportMaster(uri);
      }
    } catch (Exception ex) {
      error(ex);
    }
  }

  /**
   * Saves the master CSV to a newly chosen file, once, and makes it the file kept updated. When
   * the provider won't let the app write there later, the file is still saved once, but the app
   * stops updating any master file rather than keep quietly updating the old one.
   */
  private void exportMaster(Uri uri) {
    String csv = db.masterCsv();
    android.content.SharedPreferences prefs = getPreferences(0);
    boolean lasting;
    try {
      getContentResolver()
          .takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
      lasting = true;
    } catch (SecurityException ex) {
      lasting = false;
    }
    if (lasting) {
      // A new file: forget everything known about the old one, then record this write.
      MasterSave.choose(prefs, uri.toString());
      MasterSave.request(
          prefs,
          uri.toString(),
          csv,
          masterWriter(),
          System.currentTimeMillis(),
          onScreen(
              outcome -> {
                render();
                if (outcome.failure != null) error(outcome.failure);
                else if (!outcome.current)
                  notice("A newer save of the master CSV replaced this one.");
                else notice(savedMessage(MasterSave.SAVED.equals(outcome.status)));
              }));
      render();
      return;
    }
    boolean wasUpdating = !prefs.getString(MasterSave.URI, "").isEmpty();
    MasterSave.forget(prefs);
    prefs.edit().putBoolean("auto_master", false).commit();
    render();
    MasterSave.once(
        uri.toString(),
        csv,
        masterWriter(),
        onScreen(
            outcome -> {
              if (outcome.failure != null) {
                error(outcome.failure);
                return;
              }
              notice(
                  savedMessage(MasterSave.SAVED.equals(outcome.status))
                      + " This location can't be updated later, so "
                      + (wasUpdating
                          ? "your earlier master CSV is no longer updated either, and automatic"
                              + " updates are off."
                          : "automatic updates are off.")
                      + " Choose another location to keep a master CSV up to date.");
            }));
  }

  /** Backups before 0.15.1 didn't say which accounts are savings; say so instead of guessing. */
  private String savingsRestoreNote(boolean backupHadSavings) {
    return backupHadSavings || db.names("accounts").isEmpty()
        ? ""
        : " This older backup doesn't say which accounts are savings. Choose them again in"
            + " Spending & saving.";
  }

  /** How the last update of the saved master CSV went, with a way to fix it when it failed. */
  private void masterStatus(LinearLayout g) {
    android.content.SharedPreferences prefs = getPreferences(0);
    if (prefs.getString(MasterSave.URI, "").isEmpty()) return;
    String status = MasterSave.status(prefs);
    long when = prefs.getLong(MasterSave.WHEN, 0);
    String at =
        when == 0
            ? ""
            : " "
                + java.time.Instant.ofEpochMilli(when)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()));
    String message;
    boolean problem = true;
    switch (status) {
      case MasterSave.SAVED:
        message = "Saved file last updated" + at + " and checked.";
        problem = false;
        break;
      case MasterSave.UNVERIFIED:
        message =
            "Saved file last updated"
                + at
                + ", but this location can't be read back to check it. Choose another location"
                + " if you can.";
        break;
      case MasterSave.FAILED:
        String why = prefs.getString(MasterSave.ERROR, "");
        message =
            "The saved file couldn't be updated"
                + (at.isEmpty() ? "" : " on" + at)
                + (why.isEmpty() ? "" : ": " + why)
                + ". It may be out of date. Retry, or choose a new file.";
        break;
      case MasterSave.WRITING:
        message = "Updating the saved file…";
        problem = false;
        break;
      case MasterSave.INTERRUPTED:
        message =
            "An update of the saved file started"
                + (at.isEmpty() ? "" : " on" + at)
                + " but didn't finish, so the file may be out of date or incomplete. Retry, or"
                + " choose a new file.";
        break;
      case MasterSave.EMPTY:
        message =
            "Not updated: your budget has no transactions, so the saved file still has the older"
                + " ones. Update it yourself to replace them.";
        break;
      default:
        if (!prefs.getBoolean("auto_master", false)) return;
        message =
            "Updates when you leave the app. Android can stop an update early, so check here.";
        problem = false;
        break;
    }
    TextView note = text(message, 13, problem ? RED : MUTED);
    note.setPadding(dp(16), 0, dp(16), dp(problem ? 4 : 12));
    g.addView(note);
    if (!problem) return;
    LinearLayout fixes = row();
    fixes.setPadding(dp(16), 0, dp(16), dp(12));
    fixes.addView(button("Retry", -1, TONAL, this::updateMaster));
    fixes.addView(gap(8));
    fixes.addView(button("Choose a new file", -1, GHOST, () -> export(EXPORT)));
    g.addView(fixes);
  }

  private void updateMaster() {
    String uri = getPreferences(0).getString(MasterSave.URI, "");
    if (uri.isEmpty()) {
      export(EXPORT);
      return;
    }
    new Ui.Alert(this)
        .setTitle("Update the saved master CSV?")
        .setMessage(
            "Replace that file with a fresh copy of all transactions. Turn on automatic updates"
                + " in Files to skip this step.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Update",
            (d, w) -> {
              MasterSave.request(
                  getPreferences(0),
                  uri,
                  db.masterCsv(),
                  masterWriter(),
                  System.currentTimeMillis(),
                  onScreen(
                      outcome -> {
                        render();
                        if (outcome.failure != null) error(outcome.failure);
                        else if (!outcome.current)
                          notice("A newer save of the master CSV replaced this one.");
                        else
                          notice(
                              MasterSave.SAVED.equals(outcome.status)
                                  ? "Master CSV updated and checked."
                                  : "Master CSV updated, but this location can't be read back"
                                      + " to check it.");
                      }));
              render();
            })
        .show();
  }

  /** A large master CSV is your own data: import every new transaction without row-by-row review. */
  private void masterSummary(CsvImport.Preview preview) {
    List<Entry> fresh = new ArrayList<>();
    for (Entry e : preview.entries) if (!preview.existingIds.contains(e.id)) fresh.add(e);
    int known = preview.entries.size() - fresh.size();
    if (fresh.isEmpty()) {
      notice("Every transaction in this file is already in your budget.");
      return;
    }
    new Ui.Alert(this)
        .setTitle("Import master CSV?")
        .setMessage(
            fresh.size()
                + " new transactions will be added"
                + (known > 0 ? " and " + known + " already in your budget skipped" : "")
                + ". Accounts and categories are created as needed. A snapshot is saved first.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Import",
            (d, w) ->
                attempt(
                    () -> {
                      snapshot("before-import");
                      Collections.reverse(fresh); // oldest first, as in the reviewed import
                      db.importEntries(fresh, true);
                      tab = 2;
                      render();
                      notice("Imported " + fresh.size() + " transactions.");
                    }))
        .show();
  }

  /** Saved column mappings, keyed by the file's header row, so each bank is mapped once. */
  private static String profileKey(List<String> headers) {
    StringBuilder b = new StringBuilder("profile:");
    for (String h : headers) b.append(h.trim().toLowerCase(Locale.ROOT)).append('\u001f');
    return b.toString();
  }

  private void saveProfile(List<String> headers, CsvImport.Mapping m) {
    try {
      org.json.JSONObject o = new org.json.JSONObject();
      o.put("date", m.date).put("payee", m.payee).put("amount", m.amount);
      o.put("debit", m.debit).put("credit", m.credit).put("memo", m.memo);
      o.put("reverse", m.reverse).put("decimalComma", m.decimalComma);
      o.put("pattern", m.pattern).put("account", m.account).put("category", m.category);
      o.put("accountType", m.accountType).put("newAccount", m.newAccount);
      getSharedPreferences("import_profiles", 0)
          .edit()
          .putString(profileKey(headers), o.toString())
          .apply();
    } catch (org.json.JSONException ignored) {
      // A mapping that cannot be remembered still imports normally.
    }
  }

  private CsvImport.Mapping loadProfile(List<String> headers) {
    String json = getSharedPreferences("import_profiles", 0).getString(profileKey(headers), null);
    if (json == null) return null;
    try {
      org.json.JSONObject o = new org.json.JSONObject(json);
      CsvImport.Mapping m = new CsvImport.Mapping();
      m.date = o.getInt("date");
      m.payee = o.getInt("payee");
      m.amount = o.getInt("amount");
      m.debit = o.getInt("debit");
      m.credit = o.getInt("credit");
      m.memo = o.getInt("memo");
      m.reverse = o.getBoolean("reverse");
      m.decimalComma = o.getBoolean("decimalComma");
      m.pattern = o.getString("pattern");
      m.account = o.getString("account");
      m.category = o.getString("category");
      m.accountType = o.optString("accountType", "");
      m.newAccount = o.optBoolean("newAccount", false);
      return m;
    } catch (org.json.JSONException ex) {
      return null;
    }
  }

  private static int pick(List<String> values, String value, int fallback) {
    int i = values.indexOf(value);
    return i >= 0 ? i : fallback;
  }

  /** Fills blank categories from the category each payee was last given. */
  private void rememberCategories(CsvImport.Preview preview) {
    Map<String, String> remembered = db.payeeCategories();
    Set<String> categories = new HashSet<>(db.names("categories"));
    for (Entry e : preview.entries)
      if (e.category.isEmpty() && e.amount < 0) {
        String known = remembered.get(e.payee.trim().toLowerCase(Locale.ROOT));
        if (known != null && categories.contains(known)) e.category = known;
      }
  }

  private void mapImport(CsvImport.Mapping prefill) {
    List<List<String>> rows = Finance.parseCsv(importText, Finance.delimiter(importText));
    if (rows.isEmpty()) throw new IllegalArgumentException("CSV is empty.");
    if (CsvImport.isMaster(rows.get(0))) {
      review(CsvImport.preview(rows, new CsvImport.Mapping(), db.entries()), null);
      return;
    }
    boolean saved = prefill == null && loadProfile(rows.get(0)) != null;
    if (prefill == null) prefill = loadProfile(rows.get(0));
    CsvImport.Mapping pre = prefill;
    List<String> accounts = new ArrayList<>(db.names("accounts"));
    String newLabel = "New account…";
    boolean startNew =
        accounts.isEmpty() || (pre != null && pre.newAccount && !accounts.contains(pre.account));
    accounts.add(newLabel);
    LinearLayout form = column();
    form.addView(
        text(
            (saved ? "Using the settings saved for this file layout. " : "")
                + (rows.size() - 1)
                + " rows detected. The first row must contain column names. Amounts and preview use"
                + " your budget’s "
                + db.currency()
                + " currency.",
            14,
            MUTED));
    Spinner account =
        spinner(
            form,
            "Import into account",
            accounts,
            startNew ? accounts.size() - 1 : pre == null ? 0 : pick(accounts, pre.account, 0));
    LinearLayout newBox = column();
    form.addView(newBox, new LinearLayout.LayoutParams(-1, -2));
    EditText newName =
        field(newBox, "New account name", startNew && pre != null ? pre.account : "", false);
    AmountInput opening =
        new AmountInput(
            this,
            "Balance before these transactions",
            startNew && pre != null ? pre.opening : 0L,
            !(startNew && pre != null && pre.opening < 0),
            "debt",
            "money available");
    newBox.addView(opening);
    Spinner accountType = spinner(form, "Account type", AccountTypes.LABELS, 1);
    TextView typeNote = text("", 13, MUTED);
    form.addView(typeNote);
    Runnable showAccount =
        () -> {
          boolean isNew = account.getSelectedItemPosition() == accounts.size() - 1;
          newBox.setVisibility(isNew ? View.VISIBLE : View.GONE);
          String current = isNew ? null : db.accountSubtype(choice(account));
          int type =
              isNew
                  ? (pre != null && AccountTypes.IDS.contains(pre.accountType)
                      ? AccountTypes.IDS.indexOf(pre.accountType)
                      : 1)
                  : AccountTypes.IDS.indexOf(current);
          accountType.setSelection(Math.max(0, type));
          typeNote.setText(
              isNew
                  ? "The account is created when you import. Loans, mortgages and investments are"
                      + " tracked outside your budget."
                  : "Changing the type here also updates the account.");
        };
    showAccount.run();
    account.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(
              android.widget.AdapterView<?> parent, View view, int position, long id) {
            showAccount.run();
          }

          @Override
          public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
    List<String> categories = new ArrayList<>();
    categories.add("Unassigned / income");
    categories.addAll(db.names("categories"));
    Spinner category =
        spinner(
            form,
            "Category for these transactions",
            categories,
            pre == null || pre.category.isEmpty() ? 0 : pick(categories, pre.category, 0));
    form.addView(
        text(
            "With Unassigned, payees you have categorized before get their usual category.",
            13,
            MUTED));
    List<String> headers = rows.get(0), columns = new ArrayList<>();
    columns.add("Not mapped");
    columns.addAll(headers);
    Spinner
        date =
            spinner(
                form,
                "Date column",
                columns,
                (pre == null ? CsvImport.guess(headers, "Date", "Transaction Date", "Posting Date", "Posted Date") : pre.date)
                    + 1),
        payee =
            spinner(
                form,
                "Payee column",
                columns,
                (pre == null ? CsvImport.guess(headers, "Payee", "Description", "Merchant", "Name") : pre.payee) + 1),
        amount =
            spinner(
                form,
                "Signed amount (takes priority over debit/credit)",
                columns,
                (pre == null ? CsvImport.guess(headers, "Amount", "Transaction Amount") : pre.amount) + 1),
        debit =
            spinner(
                form,
                "Debit / withdrawal (positive values)",
                columns,
                (pre == null ? CsvImport.guess(headers, "Debit", "Withdrawal", "Withdrawals", "Outflow") : pre.debit) + 1),
        credit =
            spinner(
                form,
                "Credit / deposit (positive values)",
                columns,
                (pre == null ? CsvImport.guess(headers, "Credit", "Deposit", "Deposits", "Inflow") : pre.credit) + 1),
        memo =
            spinner(
                form,
                "Memo column (optional)",
                columns,
                (pre == null ? CsvImport.guess(headers, "Memo", "Notes") : pre.memo) + 1);
    List<String> formats =
        Arrays.asList("M/d/uuuu", "d/M/uuuu", "uuuu-MM-dd", "M-d-uuuu", "d-M-uuuu", "d.M.uuuu");
    Spinner format =
        spinner(form, "Date format", formats, pre == null ? 0 : pick(formats, pre.pattern, 0));
    CheckBox reverse = new CheckBox(this);
    reverse.setText("Reverse signed amounts (positive = spending)");
    reverse.setChecked(pre != null && pre.reverse);
    form.addView(reverse);
    CheckBox comma = new CheckBox(this);
    comma.setText("Decimal comma (1.234,56)");
    comma.setChecked(pre != null && pre.decimalComma);
    form.addView(comma);
    dialog(
        "Map your CSV",
        form,
        "Review",
        () -> {
          CsvImport.Mapping m = new CsvImport.Mapping();
          m.newAccount = account.getSelectedItemPosition() == accounts.size() - 1;
          if (m.newAccount) {
            m.account = BudgetDb.cleanName(newName.getText().toString());
            for (String existing : db.names("accounts"))
              if (existing.equalsIgnoreCase(m.account))
                throw new IllegalArgumentException(
                    existing + " already exists. Choose it in “Import into account”.");
            m.opening = opening.cents();
          } else m.account = choice(account);
          m.accountType = AccountTypes.IDS.get(accountType.getSelectedItemPosition());
          m.category = category.getSelectedItemPosition() == 0 ? "" : choice(category);
          m.date = date.getSelectedItemPosition() - 1;
          m.payee = payee.getSelectedItemPosition() - 1;
          m.amount = amount.getSelectedItemPosition() - 1;
          m.debit = debit.getSelectedItemPosition() - 1;
          m.credit = credit.getSelectedItemPosition() - 1;
          m.memo = memo.getSelectedItemPosition() - 1;
          m.pattern = choice(format);
          m.reverse = reverse.isChecked();
          m.decimalComma = comma.isChecked();
          CsvImport.Preview preview = CsvImport.preview(rows, m, db.bankView());
          if (!preview.headerLooksLikeData) saveProfile(headers, m);
          if (m.category.isEmpty()) rememberCategories(preview);
          review(preview, m);
        });
  }

  /**
   * Creates the account chosen during mapping, or applies a new type to an existing one. A new
   * account's opening balance is dated the day before the earliest imported transaction.
   */
  private void prepareAccount(CsvImport.Mapping m, List<Entry> selected) {
    if (m.newAccount) {
      db.addName("accounts", m.account);
      db.accountSubtype(m.account, m.accountType);
      db.accountKind(m.account, AccountTypes.defaultKind(m.accountType));
      String earliest = selected.get(0).date;
      for (Entry e : selected) if (e.date.compareTo(earliest) < 0) earliest = e.date;
      Entry open = new Entry();
      open.account = m.account;
      open.date = LocalDate.parse(earliest).minusDays(1).toString();
      open.payee = "Opening balance";
      open.amount = m.opening;
      open.cleared = true;
      db.save(open, false);
    } else if (!m.accountType.isEmpty() && !m.accountType.equals(db.accountSubtype(m.account))) {
      db.accountSubtype(m.account, m.accountType);
      db.accountKind(m.account, AccountTypes.defaultKind(m.accountType));
    }
  }

  /** {@code mapping} is null for a master CSV, which has no column mapping to go back to. */
  private void review(CsvImport.Preview preview, CsvImport.Mapping mapping) {
    LinearLayout form = column();
    form.addView(
        text(
            preview.entries.size()
                + " valid rows · "
                + preview.duplicates.size()
                + " possible duplicates · "
                + preview.errors.size()
                + " invalid rows",
            16,
            INK));
    if (!preview.errors.isEmpty()) {
      form.addView(
          text(
              "These rows can’t be read. Go back and check the date format and amount columns,"
                  + " or skip them and review the rest.",
              14,
              RED));
      for (String err : preview.errors.subList(0, Math.min(20, preview.errors.size())))
        form.addView(text(err, 13, RED));
      if (preview.errors.size() > 20)
        form.addView(text("…and " + (preview.errors.size() - 20) + " more.", 13, RED));
      ScrollView errorScroll = new ScrollView(this);
      form.setPadding(dp(24), dp(4), dp(24), dp(12));
      errorScroll.addView(form);
      AlertDialog.Builder b =
          new Ui.Alert(this).setTitle("Some rows can’t be imported").setView(errorScroll);
      if (mapping != null)
        b.setNegativeButton("Back to mapping", (d, w) -> attempt(() -> mapImport(mapping)));
      else b.setNegativeButton("Close", null);
      if (!preview.entries.isEmpty())
        b.setPositiveButton(
            "Skip " + preview.errors.size() + " and continue",
            (d, w) ->
                attempt(
                    () -> {
                      preview.errors.clear();
                      review(preview, mapping);
                    }));
      b.show();
      return;
    }
    if (preview.master && preview.entries.size() > 1500) {
      masterSummary(preview);
      return;
    }
    if (preview.entries.size() > 1500)
      throw new IllegalArgumentException(
          "Please split this file into batches of at most 1,500 transactions for review.");
    form.addView(
        text(
            preview.master
                ? "Master CSV: accounts and categories will be created as needed. Existing"
                    + " transaction IDs are skipped. Select both sides of any transfer."
                    + " Allocations require a full backup."
                : "Possible duplicates start unchecked. Compare them before importing: two genuine"
                    + " transactions can have the same date, payee, and amount.",
            14,
            MUTED));
    if (preview.headerLooksLikeData)
      form.addView(
          text(
              "The first row looks like a transaction, not column names. It is listed first and"
                  + " unticked; tick it if it is a real transaction.",
              14,
              RED));
    List<CheckBox> boxes = new ArrayList<>();
    for (Entry e : preview.entries) {
      CheckBox b = new CheckBox(this);
      b.setText(
          e.date
              + " · "
              + e.payee
              + "\n"
              + money(e.amount)
              + " · "
              + e.account
              + " · "
              + (e.category.isEmpty() ? "Unassigned / income" : e.category)
              + (preview.duplicates.contains(e.id) ? " · Possible duplicate" : "")
              + (e.id.equals(preview.firstRowId) ? " · First row" : ""));
      b.setChecked(!preview.duplicates.contains(e.id) && !e.id.equals(preview.firstRowId));
      b.setEnabled(!preview.existingIds.contains(e.id));
      form.addView(b);
      boxes.add(b);
    }
    TextView importTotal = strong("", 16, INK);
    form.addView(importTotal, 1);
    Runnable updateTotal =
        () -> {
          long total = 0;
          int selectedCount = 0;
          for (int i = 0; i < boxes.size(); i++)
            if (boxes.get(i).isChecked()) {
              total = Math.addExact(total, preview.entries.get(i).amount);
              selectedCount++;
            }
          importTotal.setText(selectedCount + " selected · Net change " + money(total));
        };
    for (CheckBox box : boxes) box.setOnCheckedChangeListener((b, on) -> updateTotal.run());
    updateTotal.run();
    dialog(
        "Review import",
        form,
        "Import selected",
        () -> {
          List<Entry> selected = new ArrayList<>();
          for (int i = 0; i < boxes.size(); i++)
            if (boxes.get(i).isChecked()) selected.add(preview.entries.get(i));
          if (selected.isEmpty())
            throw new IllegalArgumentException("Select at least one new transaction.");
          snapshot("before-import");
          db.getWritableDatabase().beginTransaction();
          try {
            if (mapping != null) prepareAccount(mapping, selected);
            // A master CSV lists newest first; add oldest first to keep same-day order.
            if (preview.master) Collections.reverse(selected);
            db.importEntries(selected, preview.master);
            db.getWritableDatabase().setTransactionSuccessful();
          } finally {
            db.getWritableDatabase().endTransaction();
          }
          tab = 2;
          search = "";
          searchDraft = null;
          accountFilter = "";
          categoryFilter = "";
          clearReportFilter();
          filterMonth = false;
          onlyUncategorized = false;
          render();
          notice(
              "Imported "
                  + selected.size()
                  + " transactions. To undo, use Files › Undo with a snapshot.");
        });
  }
}
