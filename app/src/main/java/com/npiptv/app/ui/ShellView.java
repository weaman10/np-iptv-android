package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Util;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Root layout: left navigation rail + content area.
 * Remote: the rail unfolds over the content while it has focus. OK/RIGHT enters the marked
 * section where the user last was; BACK goes content -> rail -> Hem -> exit.
 */
public class ShellView extends FrameLayout {
    private static final String[] IDS = {"home", "favorites", "live", "health", "movies", "series", "guide", "search", "settings"};
    private static final String[] LABELS = {Lang.t("Home"), Lang.t("Favourites"), Lang.t("Live TV"), Lang.t("Channel test"), Lang.t("Movies"), Lang.t("Series"), Lang.t("Sports guide"), Lang.t("Search"), Lang.t("Settings")};
    private static final int[] NAV_ICONS = {
            R.drawable.ic_home, R.drawable.ic_star, R.drawable.ic_live,
            R.drawable.ic_health, R.drawable.ic_movie, R.drawable.ic_series,
            R.drawable.ic_guide, R.drawable.ic_search, R.drawable.ic_settings
    };

    private final FrameLayout content;
    private final LinearLayout nav;
    private LinearLayout rootRow;
    private TextView brandText, profileName, profileKind, hintView, toggleLabel;
    private ImageView toggleIcon;
    private View rail;
    private LinearLayout toggle;
    /** Icons only while the focus is in the content. */
    private boolean collapsed;
    private boolean navFocused;
    /** Where the focus was in each section. */
    private final Map<String, Spot> spots = new HashMap<>();

    private static final class Spot {
        View view;
        RecyclerView list;
        int pos;
    }

    private final android.view.ViewTreeObserver.OnTouchModeChangeListener touchMode =
            new android.view.ViewTreeObserver.OnTouchModeChangeListener() {
        @Override public void onTouchModeChanged(boolean touch) {
            toggle.setVisibility(touch ? View.VISIBLE : View.GONE);
            showSide();
        }
    };
    private final List<LinearLayout> navItems = new ArrayList<>();
    private final Map<String, Screen> screens = new HashMap<>();
    private final TextView clock;
    private final Handler h = new Handler(Looper.getMainLooper());

    private Screen current;
    private String activeId = "home";

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            clock.setText(Util.clock());
            h.postDelayed(this, 15000);
        }
    };

    public ShellView(Context c) {
        super(c);
        setBackgroundColor(Ui.BG);

        rootRow = new LinearLayout(c);
        rootRow.setOrientation(LinearLayout.HORIZONTAL);
        addView(rootRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        nav = Ui.col(c);
        nav.setBackgroundColor(Ui.BG_SOFT);
        Ui.pad(nav, 14, 14, 14, 12);
        // Swallow taps between the items so they never reach the content underneath.
        nav.setClickable(true);
        nav.setFocusable(false);
        rail = new View(c);
        rootRow.addView(rail, new LinearLayout.LayoutParams(
                Ui.dp(c, navWidth(false)), LayoutParams.MATCH_PARENT));

        Models.Profile p = null;
        try { p = App.get().store.active(); } catch (Exception ignored) {}
        LinearLayout brand = Ui.row(c, 8);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.addView(Ui.icon(c, R.drawable.ic_logo, 24, Ui.accent(c)));
        brandText = Ui.text(c, "NP IPTV", 22, Ui.TEXT, true);
        brand.addView(brandText);
        nav.addView(brand);
        Ui.margins(brand, 0, 0, 0, 10);

        android.widget.ScrollView menuScroll = new android.widget.ScrollView(c);
        menuScroll.setVerticalScrollBarEnabled(false);
        menuScroll.setClipToPadding(false);
        LinearLayout menu = Ui.col(c);
        menuScroll.addView(menu, new android.widget.ScrollView.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        nav.addView(menuScroll, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1));

        for (int i = 0; i < IDS.length; i++) {
            final String id = IDS[i];
            LinearLayout item = Ui.row(c, 12);
            item.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(item, 12, lying() ? 5 : 7, 12, lying() ? 5 : 7);
            ImageView icon = Ui.icon(c, NAV_ICONS[i], 16, Ui.DIM);
            icon.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(c, 18), Ui.dp(c, 18)));
            item.addView(icon);
            item.addView(Ui.text(c, LABELS[i], 15, Ui.DIM, false));
            // Focus must be visible on a TV remote, otherwise the app looks dead.
            item.setBackground(Ui.stateBg(c, 0x00000000,
                    Ui.alpha(Ui.accent(c), 0x33), 10, Ui.LINE, 1));
            Ui.focusable(item);
            Ui.focusScale(item);
            item.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    tintNav((LinearLayout) v, v.isSelected());
                }
            });
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { select(id); }
            });
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            ilp.topMargin = Ui.dp(c, 2);
            menu.addView(item, ilp);
            navItems.add(item);
        }

        toggle = Ui.row(c, 8);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(toggle, 12, 7, 12, 7);
        toggleIcon = Ui.icon(c, R.drawable.ic_menu, 16, Ui.DIM);
        toggleIcon.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(c, 18), Ui.dp(c, 18)));
        toggle.addView(toggleIcon);
        toggleLabel = Ui.text(c, Lang.t("Hide menu"), 13, Ui.DIM, false);
        toggle.addView(toggleLabel);
        toggle.setBackground(Ui.stateBg(c, 0x00000000,
                Ui.alpha(Ui.accent(c), 0x33), 10, Ui.LINE, 1));
        // Touch only: with a remote the rail folds and unfolds by itself.
        toggle.setClickable(true);
        toggle.setFocusable(false);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { applyCollapsed(!collapsed); }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(c, 4);
        nav.addView(toggle, tlp);

        if (p != null) {
            profileName = Ui.text(c, p.name == null || p.name.isEmpty() ? Lang.t("My account") : p.name, 13, Ui.TEXT, true);
            profileName.setSingleLine(true);
            profileName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nav.addView(profileName);
            profileKind = Ui.text(c, p.isXtream() ? "XTREAM CODES" : "M3U / M3U8", 10, Ui.accent(c), true);
            profileKind.setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 8));
            nav.addView(profileKind);
        }

        clock = Ui.text(c, Util.clock(), 23, Ui.TEXT, true);
        if (!App.get().store.showClock()) clock.setVisibility(View.GONE);
        nav.addView(clock);
        hintView = Ui.text(c, Ui.isTelevision(c) ? Lang.t("Hold OK or MENU: more choices") : Lang.t("Press and hold: more choices"), 10, Ui.DIM, false);
        hintView.setPadding(0, Ui.dp(c, 2), 0, 0);
        nav.addView(hintView);

        View divider = new View(c);
        divider.setBackgroundColor(Ui.LINE);
        rootRow.addView(divider, new LinearLayout.LayoutParams(Ui.dp(c, 1), LayoutParams.MATCH_PARENT));

        content = new FrameLayout(c);
        content.setBackgroundColor(Ui.BG);
        rootRow.addView(content, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        addView(nav, new LayoutParams(Ui.dp(c, navWidth(false)), LayoutParams.MATCH_PARENT));

        layoutNav();
        select("home");
    }

    /** Opens a section and moves into it. */
    public void select(String id) { select(id, true); }

    private void select(String id, final boolean enter) {
        if (id == null) id = "home";
        boolean changed = !id.equals(activeId);
        if (!changed && current != null && current.view().getParent() == content) {
            if (enter) { current.onReselect(); enterContent(); }
            return;
        }
        if (changed) saveSpot();
        if (changed) MatchActions.cancelOpen();
        activeId = id;
        for (int i = 0; i < IDS.length; i++) highlight(navItems.get(i), IDS[i].equals(id));
        if (current != null && current.view().getParent() != null) {
            ((ViewGroup) current.view().getParent()).removeView(current.view());
        }
        Screen s = screens.get(id);
        if (s == null) {
            s = create(id);
            if (s == null) s = create("home");
            screens.put(id, s);
        }
        current = s;
        showSide();
        content.removeAllViews();
        content.addView(s.view(), new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        if (changed) {   // the new section glides in
            s.view().setAlpha(0f);
            s.view().animate().alpha(1f).setDuration(180).start();
        }
        s.onResume();
        if (changed) applyCollapsed(shouldCollapse(id));
        final View focusRoot = s.view();
        // The rail item first: a screen that is still loading leaves the focus there, and
        // Android would otherwise park it on "Hem" when the old screen is removed.
        focusNav(id);
        if (!enter) return;
        // After layout: a screen shown for the first time has no size to focus yet.
        focusRoot.post(new Runnable() {
            @Override public void run() {
                if (current == null || current.view() != focusRoot) return;
                View f = getRootView().findFocus();
                if (f == null || !isInside(focusRoot, f)) enterContent();
            }
        });
        focusRoot.postDelayed(new Runnable() {
            @Override public void run() {
                if (current == null || current.view() != focusRoot) return;
                if (getRootView().findFocus() == null) Ui.focusFirst(focusRoot);
            }
        }, 220);
    }

    /** Gives focus to the current screen's content. Returns true when something took focus. */
    public boolean focusContent() {
        if (current == null) return false;
        View v = current.view();
        if (v.getParent() == null) return false;
        View f = v.findFocus();
        if (f != null) return true;
        return Ui.focusFirst(v);
    }

    /** Moves the remote into the section: where it last was, otherwise where the screen starts. */
    private void enterContent() {
        if (current == null || isInTouchMode()) return;
        if (current.onEnter()) return;
        Spot s = spots.get(activeId);
        if (s != null && s.list != null && s.list.isShown() && s.list.getAdapter() != null
                && s.pos < s.list.getAdapter().getItemCount()) {
            ListPager.focusRow(s.list, s.pos);
            return;
        }
        if (s != null && s.view.isShown() && isInside(content, s.view) && s.view.requestFocus()) return;
        if (!Ui.focusFirst(current.start())) Ui.focusFirst(current.view());
    }

    /** Remembers the focused row (by position, rows are recycled) or control in the section. */
    private void saveSpot() {
        View f = content.findFocus();
        if (f == null) return;
        Spot s = new Spot();
        s.view = f;
        View child = f;
        while (child != content && child.getParent() instanceof View) {
            View parent = (View) child.getParent();
            if (parent instanceof RecyclerView && ((RecyclerView) parent).getLayoutManager() != null
                    && ((RecyclerView) parent).getLayoutManager().canScrollVertically()) {
                int pos = ((RecyclerView) parent).getChildAdapterPosition(child);
                if (pos >= 0) { s.list = (RecyclerView) parent; s.pos = pos; }
                break;
            }
            child = parent;
        }
        spots.put(activeId, s);
    }

    /** Called for every focus change below this view. */
    @Override public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        boolean in = isInside(nav, focused);
        if (in == navFocused) return;
        navFocused = in;
        layoutNav();
    }

    /** Opens Live-TV with the given category and marks the channel in the list. */
    public void openLive(final String categoryId, final String channelId) {
        select("live");
        if (!(current instanceof LiveScreen)) return;
        final LiveScreen live = (LiveScreen) current;
        live.view().post(new Runnable() {
            @Override public void run() { live.focusChannel(categoryId, channelId); }
        });
    }

    private boolean shouldCollapse(String id) {
        return "live".equals(id) || "movies".equals(id) || "series".equals(id)
                || "guide".equals(id) || "health".equals(id)
                || "settings".equals(id);
    }

    private void applyCollapsed(boolean value) {
        collapsed = value;
        ViewGroup.LayoutParams rp = rail.getLayoutParams();
        rp.width = Ui.dp(getContext(), navWidth(value));
        rail.setLayoutParams(rp);
        layoutNav();
    }

    private int navWidth(boolean icons) {
        return icons ? 64 : (Ui.isCompact(getContext()) ? 178 : 232);
    }

    /**
     * The unfolded rail covers all but the edge of the groups, where cut-off numbers stuck out.
     * Transparent, not INVISIBLE: the remote must be able to go back into them.
     */
    private void showSide() {
        View side = current == null ? null : current.side();
        if (side != null) side.setAlpha(collapsed && navFocused && !isInTouchMode() ? 0f : 1f);
    }

    /** The content keeps its place: an unfolded rail lies on top of it. */
    private void layoutNav() {
        boolean value = collapsed && !navFocused;
        showSide();
        ViewGroup.LayoutParams lp = nav.getLayoutParams();
        lp.width = Ui.dp(getContext(), navWidth(value));
        nav.setLayoutParams(lp);
        nav.setElevation(collapsed && navFocused ? Ui.dp(getContext(), 16) : 0);
        nav.setPadding(Ui.dp(getContext(), value ? 8 : 14), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), value ? 8 : 14), Ui.dp(getContext(), 12));
        if (brandText != null) brandText.setVisibility(value ? View.GONE : View.VISIBLE);
        for (LinearLayout item : navItems) {
            View label = item.getChildAt(1);
            label.setVisibility(value ? View.GONE : View.VISIBLE);
            item.setGravity(value ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
            Ui.pad(item, value ? 6 : 12, lying() ? 5 : 7, value ? 6 : 12, lying() ? 5 : 7);
        }
        // A phone lying down has no room for more than the menu itself.
        boolean bare = value || lying();
        if (profileName != null) profileName.setVisibility(bare ? View.GONE : View.VISIBLE);
        if (profileKind != null) profileKind.setVisibility(bare ? View.GONE : View.VISIBLE);
        if (hintView != null) hintView.setVisibility(bare ? View.GONE : View.VISIBLE);
        if (clock != null) {
            boolean show = !bare && App.get().store.showClock();
            clock.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (toggleLabel != null) toggleLabel.setVisibility(value ? View.GONE : View.VISIBLE);
        if (toggleIcon != null) {
            toggleIcon.setImageResource(value ? R.drawable.ic_menu_open : R.drawable.ic_menu);
            toggleIcon.setColorFilter(value ? Ui.accent(getContext()) : Ui.DIM);
        }
    }

    private void highlight(LinearLayout item, boolean on) {
        item.setSelected(on);
        tintNav(item, on);
    }

    /** Selected (current section) or focused rows are lit; the rest stay dim. */
    private void tintNav(LinearLayout item, boolean selected) {
        if (item == null || item.getChildCount() < 2) return;
        View icon = item.getChildAt(0);
        View label = item.getChildAt(1);
        boolean lit = selected || item.hasFocus();
        int accent = Ui.accent(getContext());
        if (icon instanceof ImageView) ((ImageView) icon).setColorFilter(lit ? accent : Ui.DIM);
        if (label instanceof TextView) ((TextView) label).setTextColor(lit ? Ui.TEXT : Ui.DIM);
    }

    /** Loads the sport guide in the background once the start has calmed down, never during playback. */
    void warmGuide() {
        postDelayed(new Runnable() {
            @Override public void run() {
                if (!isAttachedToWindow() || screens.containsKey("guide")) return;
                if (!App.foreground || App.playerOpen || App.multiOpen) {
                    postDelayed(this, 30_000L);
                    return;
                }
                GuideScreen guide = new GuideScreen(getContext());
                screens.put("guide", guide);
                guide.warm();
            }
        }, 6_000L);
    }

    private Screen create(String id) {
        switch (id) {
            case "favorites": return new FavoritesScreen(getContext());
            case "health": return new HealthScreen(getContext(), new HealthScreen.Listener() {
                @Override public void close() { select("home"); }
            });
            case "live": return new LiveScreen(getContext());
            case "movies": return new MovieScreen(getContext());
            case "series": return new SeriesScreen(getContext());
            case "guide": return new GuideScreen(getContext());
            case "search": return new SearchScreen(getContext());
            case "settings": return new SettingsScreen(getContext(), new SettingsScreen.Listener() {
                @Override public void onAppearanceChanged() {
                    MainActivity a = (MainActivity) getContext();
                    a.showShell();
                    a.open("settings");
                }
                @Override public void onOpenSetup() {
                    MainActivity a = (MainActivity) getContext();
                    a.showSetup();
                }
            });
            default: return new HomeScreen(getContext(), new HomeScreen.Listener() {
                @Override public void open(String target) { select(target); }
            });
        }
    }

    /** UP/DOWN goes round, RIGHT enters the marked section, LEFT stays. */
    private boolean navKey(android.view.KeyEvent e) {
        int at = -1;
        for (int i = 0; i < navItems.size(); i++) if (navItems.get(i).isFocused()) at = i;
        if (at < 0) return false;
        int n = navItems.size();
        switch (e.getKeyCode()) {
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                int to = at + (e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                // A held key stops at the end instead of spinning round.
                if ((to < 0 || to >= n) && e.getRepeatCount() > 0) return true;
                navItems.get((to + n) % n).requestFocus();
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                if (e.getRepeatCount() == 0) select(IDS[at]);
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                return true;
            default:
                return false;
        }
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && nav.hasFocus() && navKey(e)) return true;
        if (current != null && current.onKey(e)) return true;
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                && e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
            View focused = findFocus();
            if (focused != null && isInside(content, focused)) {
                View left = focused.focusSearch(View.FOCUS_LEFT);
                // Grids and RecyclerViews can swallow LEFT at the first column. Send the
                // remote into the section list instead of doing nothing.
                if (left == null || !isInside(content, left)) {
                    // Live-TV has its own left column (categories): use it before
                    // jumping all the way out to the section rail.
                    View panel = findFocusableToLeft(content, focused);
                    if (panel != null) {
                        panel.requestFocus();
                        return true;
                    }
                    focusNav(activeId);
                    return true;
                }
            }
        }
        if (super.dispatchKeyEvent(e)) return true;
        // UP/DOWN at the end of a list stays there; only LEFT leads out to the section rail.
        int code = e.getKeyCode();
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                && (code == android.view.KeyEvent.KEYCODE_DPAD_UP
                || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN)) {
            View focused = findFocus();
            if (focused != null && isInside(content, focused)) {
                int dir = code == android.view.KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN;
                View next = focused.focusSearch(dir);
                if (next == null || isInside(content, next)) return false;
                // The rail or the mini player was closest: take what is straight above or below
                // in the page instead, or a lone control at the top would be a dead end.
                View own = android.view.FocusFinder.getInstance().findNextFocus(content, focused, dir);
                android.graphics.Rect a = new android.graphics.Rect(), b = new android.graphics.Rect();
                if (own != null && focused.getGlobalVisibleRect(a) && own.getGlobalVisibleRect(b)
                        && b.left < a.right && a.left < b.right) own.requestFocus(dir);
                return true;
            }
        }
        return false;
    }

    /** Closest focusable view inside {@code root} that sits left of {@code from}. */
    private View findFocusableToLeft(View root, View from) {
        if (root == null || from == null) return null;
        android.graphics.Rect anchor = new android.graphics.Rect();
        if (!from.getGlobalVisibleRect(anchor)) return null;
        final java.util.List<View> found = new java.util.ArrayList<>();
        collectFocusable(root, anchor, found);
        View best = null;
        android.graphics.Rect r = new android.graphics.Rect();
        int bestRight = -1;
        for (View v : found) {
            if (!v.getGlobalVisibleRect(r)) continue;
            if (r.right <= anchor.left && r.bottom > anchor.top && r.top < anchor.bottom) {
                if (r.right > bestRight) {
                    bestRight = r.right;
                    best = v;
                }
            }
        }
        return best;
    }

    private static void collectFocusable(View v, android.graphics.Rect anchor,
                                         java.util.List<View> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v.isFocusable() && v.getWidth() > 0 && v.getHeight() > 0) out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectFocusable(g.getChildAt(i), anchor, out);
            }
        }
    }

    private static boolean isInside(View ancestor, View child) {
        View v = child;
        while (v != null) {
            if (v == ancestor) return true;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    /** False in touch mode, where the rail takes no focus. */
    private boolean focusNav(String id) {
        saveSpot();
        return navItems.get(Math.max(0, java.util.Arrays.asList(IDS).indexOf(id))).requestFocus();
    }

    /** A phone lying down: nine menu rows have to fit in very little height. */
    private boolean lying() { return getResources().getConfiguration().screenHeightDp < 480; }

    public boolean handleBack() {
        boolean inNav = nav.hasFocus();
        if (!inNav && current != null && current.onBack()) return true;
        if ("home".equals(activeId)) return false;
        if (inNav || !focusNav(activeId)) select("home", !inNav);
        return true;
    }

    public void onResume() {
        h.removeCallbacks(tick);
        h.post(tick);
        if (current != null) current.onResume();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnTouchModeChangeListener(touchMode);
        touchMode.onTouchModeChanged(isInTouchMode());
        h.removeCallbacks(tick);
        h.post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        h.removeCallbacks(tick);
        getViewTreeObserver().removeOnTouchModeChangeListener(touchMode);
        super.onDetachedFromWindow();
    }
}
