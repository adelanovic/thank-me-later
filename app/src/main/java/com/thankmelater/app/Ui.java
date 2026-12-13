package com.thankmelater.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

/**
 * Small, shared view kit for the secondary screens (net worth, cash flow, YNAB import) so they
 * match the main tabs: same radii, outlines, ripples, back bar and segmented controls. Colors are
 * read from the live palette in {@link MainActivity}, so night mode applies everywhere.
 */
final class Ui {
  static final int RADIUS_CARD = 20, RADIUS_CONTROL = 14;

  private Ui() {}

  /**
   * Builds alert dialogs that follow the app lock and release screenshot blocking (see {@link
   * AppLock#guard}). Use it for every alert dialog instead of {@code AlertDialog.Builder}.
   */
  static final class Alert extends android.app.AlertDialog.Builder {
    Alert(Context c) {
      super(c);
    }

    @Override
    public android.app.AlertDialog create() {
      return AppLock.guard(super.create());
    }
  }

  static int dp(Context c, float n) {
    return Math.round(n * c.getResources().getDisplayMetrics().density);
  }

  static Typeface medium() {
    return Typeface.create("sans-serif-medium", Typeface.NORMAL);
  }

  static GradientDrawable fill(Context c, int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(c, radius));
    return d;
  }

  /** Outlined surface used for every card and grouped list. */
  static GradientDrawable card(Context c) {
    GradientDrawable d = fill(c, MainActivity.SURFACE, RADIUS_CARD);
    d.setStroke(dp(c, 1), MainActivity.LINE);
    return d;
  }

  /** Background behind every headline figure: flat black (a card in day mode). */
  static GradientDrawable hero(Context c) {
    GradientDrawable d =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {MainActivity.HERO, MainActivity.INK_2});
    d.setCornerRadius(dp(c, 24));
    return d;
  }

  static int ripple(boolean onDark) {
    return onDark ? 0x33ffffff : (MainActivity.ACCENT & 0x00ffffff) | 0x24000000;
  }

  /** Ripple that shows on {@code fill}: dark on a light opaque fill, light on a dark one. */
  static int ripple(int fill, boolean onDark) {
    if ((fill >>> 24) < 0xc0) return ripple(onDark);
    int r = (fill >> 16) & 0xff, g = (fill >> 8) & 0xff, b = fill & 0xff;
    return r * 299 + g * 587 + b * 114 > 128_000 ? 0x24000000 : 0x33ffffff;
  }

  static Drawable pressable(Context c, int fill, int radius, boolean onDark) {
    return new RippleDrawable(
        ColorStateList.valueOf(ripple(fill, onDark)), fill(c, fill, radius), fill(c, Color.BLACK, radius));
  }

  /** Text field background: hairline at rest, accent ring when focused. */
  static Drawable input(Context c) {
    GradientDrawable idle = fill(c, MainActivity.SURFACE, 12);
    idle.setStroke(dp(c, 1), MainActivity.LINE);
    GradientDrawable focused = fill(c, MainActivity.SURFACE, 12);
    focused.setStroke(dp(c, 2), MainActivity.ACCENT);
    StateListDrawable s = new StateListDrawable();
    s.addState(new int[] {android.R.attr.state_focused}, focused);
    s.addState(new int[0], idle);
    return s;
  }

  static TextView eyebrow(Context c, String value, int color) {
    TextView t = new TextView(c);
    t.setText(value.toUpperCase(java.util.Locale.getDefault()));
    t.setTextSize(11);
    t.setTextColor(color);
    t.setTypeface(medium());
    t.setLetterSpacing(0.09f);
    return t;
  }

  /** Top app bar: an accent back affordance with a drawn chevron and a real 48dp target. */
  static LinearLayout backBar(Activity a, String label, Runnable action) {
    LinearLayout bar = new LinearLayout(a);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setPadding(dp(a, 8), dp(a, 4), dp(a, 16), dp(a, 0));
    Button back = new Button(a);
    back.setText(label);
    back.setAllCaps(false);
    back.setTextSize(15);
    back.setTypeface(medium());
    back.setTextColor(MainActivity.ACCENT);
    back.setStateListAnimator(null);
    back.setBackground(pressable(a, Color.TRANSPARENT, RADIUS_CONTROL, false));
    back.setCompoundDrawablesRelativeWithIntrinsicBounds(
        new MainActivity.Glyph(MainActivity.Glyph.LEFT, MainActivity.ACCENT, dp(a, 18)),
        null,
        null,
        null);
    back.setCompoundDrawablePadding(dp(a, 4));
    back.setMinHeight(dp(a, 48));
    back.setMinimumHeight(dp(a, 48));
    back.setPadding(dp(a, 8), 0, dp(a, 14), 0);
    back.setContentDescription("Back to " + label);
    back.setOnClickListener(v -> action.run());
    bar.addView(back, new LinearLayout.LayoutParams(-2, dp(a, 48)));
    return bar;
  }

  /**
   * A single-row segmented control on a tonal track. Each segment is a real {@link Button} whose
   * text is the visible label, so it stays accessible and testable.
   */
  static LinearLayout segmented(Context c, String[] labels, int selected, IntConsumer pick) {
    LinearLayout track = new LinearLayout(c);
    track.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
    track.setBackground(fill(c, MainActivity.ACCENT_SOFT, RADIUS_CONTROL + 2));
    for (int i = 0; i < labels.length; i++) {
      final int index = i;
      boolean on = i == selected;
      Button b = new Button(c);
      b.setText(labels[i]);
      b.setAllCaps(false);
      b.setTextSize(14);
      b.setTypeface(medium());
      b.setMaxLines(2);
      b.setStateListAnimator(null);
      b.setTextColor(on ? MainActivity.ON_ACCENT : MainActivity.ACCENT);
      b.setBackground(
          pressable(c, on ? MainActivity.ACCENT_FILL : Color.TRANSPARENT, RADIUS_CONTROL - 2, on));
      b.setMinHeight(dp(c, 40));
      b.setMinimumHeight(dp(c, 40));
      b.setMinWidth(0);
      b.setMinimumWidth(0);
      b.setPadding(dp(c, 4), 0, dp(c, 4), 0);
      b.setSelected(on);
      b.setOnClickListener(v -> pick.accept(index));
      track.addView(b, new LinearLayout.LayoutParams(0, -1, 1));
    }
    track.setMinimumHeight(dp(c, 48));
    return track;
  }

  /**
   * High-contrast on/off switch for settings: a solid green track when on, a clearly visible grey
   * track when off, and a white knob that stands out on both. Platform switches draw their track
   * at low opacity, which nearly disappears on true black and on white.
   */
  static void onOff(android.widget.Switch s) {
    Context c = s.getContext();
    boolean night = AppAppearance.night(c);
    GradientDrawable on = fill(c, MainActivity.GREEN, 16);
    on.setSize(dp(c, 52), dp(c, 32));
    GradientDrawable off = fill(c, night ? 0xff4a4a4a : 0xffb8b8b8, 16);
    off.setSize(dp(c, 52), dp(c, 32));
    StateListDrawable track = new StateListDrawable();
    track.addState(new int[] {android.R.attr.state_checked}, on);
    track.addState(new int[0], off);
    GradientDrawable knob = new GradientDrawable();
    knob.setShape(GradientDrawable.OVAL);
    knob.setColor(Color.WHITE);
    knob.setSize(dp(c, 32), dp(c, 32));
    // A transparent ring insets the knob inside the track.
    knob.setStroke(dp(c, 4), Color.TRANSPARENT);
    s.setTrackDrawable(track);
    s.setThumbDrawable(knob);
    s.setTrackTintList(null);
    s.setThumbTintList(null);
    s.setSwitchMinWidth(dp(c, 52));
  }

  /**
   * Asks the keyboard not to learn what is typed (payees, memos, amounts), so the words don't end
   * up in the keyboard's suggestions or any cloud sync it does. Keyboards are expected, though
   * not forced, to honour this.
   */
  static void noLearning(TextView t) {
    t.setImeOptions(t.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
  }

  static View hairline(Context c) {
    View v = new View(c);
    v.setBackgroundColor(MainActivity.LINE);
    return v;
  }
}
