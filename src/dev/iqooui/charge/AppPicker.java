package dev.iqooui.charge;

import android.app.Dialog;
import android.app.DialogFragment;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The public no-argument fragment is recreated by the platform after rotation. */
@SuppressWarnings("deprecation") // Platform fragments keep this picker dependency-free.
public final class AppPicker extends DialogFragment {
    private static final String TAG = "charge_app_picker";
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private Runnable onSaved;
    private PickerView picker;

    static void show(SettingsActivity activity, Runnable onSaved) {
        FragmentManager manager = activity.getFragmentManager();
        if (manager.isStateSaved()) return;
        Fragment existing = manager.findFragmentByTag(TAG);
        if (existing instanceof AppPicker) {
            ((AppPicker) existing).onSaved = onSaved;
            return;
        }
        AppPicker fragment = new AppPicker();
        fragment.onSaved = onSaved;
        fragment.show(manager, TAG);
    }

    /** Reattaches the activity callback when the fragment manager restores the dialog. */
    static void rebind(SettingsActivity activity, Runnable onSaved) {
        Fragment fragment = activity.getFragmentManager().findFragmentByTag(TAG);
        if (fragment instanceof AppPicker) ((AppPicker) fragment).onSaved = onSaved;
    }

    @Override public Dialog onCreateDialog(Bundle state) {
        SettingsActivity activity = (SettingsActivity) getActivity();
        boolean dark = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        Dialog dialog = new Dialog(activity, dark ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle("选择联动应用");
        dialog.setCanceledOnTouchOutside(false);
        picker = new PickerView(dialog.getContext(), state, dark);
        dialog.setContentView(picker.root);
        picker.root.requestFocus();

        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(picker.colors.bg));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setStatusBarContrastEnforced(false);
        window.setNavigationBarContrastEnforced(false);
        window.setNavigationBarDividerColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            WindowManager.LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(params);
        } else {
            // API 29 uses normal decor fitting and adjustResize, with opaque matching bars.
            window.setStatusBarColor(picker.colors.bg);
            window.setNavigationBarColor(picker.colors.bg);
        }
        return dialog;
    }

    @Override public void onStart() {
        super.onStart();
        Window window = getDialog().getWindow();
        window.setLayout(MATCH, MATCH);
        if (Build.VERSION.SDK_INT >= 30) {
            int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (window.getInsetsController() != null) {
                window.getInsetsController().setSystemBarsAppearance(picker.colors.dark ? 0 : mask, mask);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(picker.colors.dark ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        picker.root.requestApplyInsets();
    }

    @Override public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (picker != null) picker.saveDraft(out);
    }

    @Override public void onDestroyView() {
        super.onDestroyView();
        picker = null;
    }

    @Override public void onDetach() {
        onSaved = null;
        super.onDetach();
    }

    private void commit(Set<String> draft) {
        SettingsActivity activity = (SettingsActivity) getActivity();
        if (activity == null || getFragmentManager().isStateSaved()) return;
        if (!ChargeSettings.setApps(activity, draft)) {
            Toast.makeText(activity, "未写入设置，请重试", Toast.LENGTH_LONG).show();
            return;
        }
        dismiss();
        if (onSaved != null) onSaved.run();
    }

    private final class PickerView {
        private final Context context;
        private final Palette colors;
        private final FrameLayout root;
        private final Set<String> draft;
        private final List<Entry> entries;
        private final List<Entry> visible = new ArrayList<>();
        private final LruCache<String, Drawable> icons = new LruCache<>(48);
        private final EditText search;
        private final ListView list;
        private final TextView count, emptyTitle, emptyHint;
        private final Button filter, clearDraft, clearQuery;
        private final BaseAdapter adapter;
        private boolean onlySelected, imeVisible;

        PickerView(Context context, Bundle state, boolean dark) {
            this.context = context;
            colors = new Palette(dark);
            Set<String> saved = ChargeSettings.read(context).apps;
            List<String> restored = state == null ? null : state.getStringArrayList("draft");
            draft = new HashSet<>(restored == null ? saved : restored);
            onlySelected = state != null && state.getBoolean("selected");
            Set<String> knownSelection = new HashSet<>(saved);
            knownSelection.addAll(draft);
            entries = queryApps(knownSelection);

            root = new FrameLayout(context);
            root.setFocusableInTouchMode(true);
            root.setBackgroundColor(colors.bg);
            root.setAccessibilityPaneTitle("选择联动应用");
            LinearLayout page = new LinearLayout(context) {
                @Override protected void onMeasure(int width, int height) {
                    int size = Math.min(dp(640), MeasureSpec.getSize(width));
                    super.onMeasure(MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY), height);
                }
            };
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPaddingRelative(dp(16), 0, dp(16), 0);
            root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER_HORIZONTAL));

            LinearLayout heading = row();
            heading.setPaddingRelative(dp(2), dp(8), dp(2), dp(10));
            Glyph emblem = new Glyph(Glyph.GRID, colors.accent);
            emblem.setBackground(shape(colors.tint, 15, Color.TRANSPARENT));
            heading.addView(emblem, new LinearLayout.LayoutParams(dp(44), dp(44)));
            LinearLayout headingText = column();
            LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, WRAP, 1f);
            headingParams.setMarginStart(dp(12));
            heading.addView(headingText, headingParams);
            TextView title = text("选择联动应用", 24, colors.ink, true);
            title.setAccessibilityHeading(true);
            headingText.addView(title);
            TextView subtitle = text("仅在所选应用处于前台时联动", 13, colors.muted, false);
            headingText.addView(subtitle);
            page.addView(heading);

            LinearLayout searchBar = row();
            searchBar.setBackground(shape(colors.surface, 18, colors.line));
            Glyph magnifier = new Glyph(Glyph.SEARCH, colors.muted);
            searchBar.addView(magnifier, new LinearLayout.LayoutParams(dp(44), dp(48)));
            search = new EditText(context);
            search.setBackground(null);
            search.setPadding(0, dp(6), 0, dp(6));
            search.setMinHeight(dp(50));
            search.setTextSize(16);
            search.setTextColor(colors.ink);
            search.setHintTextColor(colors.muted);
            Drawable cursor = search.getTextCursorDrawable();
            if (cursor != null) {
                cursor = cursor.mutate();
                cursor.setTint(colors.accent);
                search.setTextCursorDrawable(cursor);
            }
            search.setSingleLine(true);
            search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            search.setHint("搜索名称或包名");
            search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            searchBar.addView(search, new LinearLayout.LayoutParams(0, WRAP, 1f));
            clearQuery = button("×", colors.muted, Color.TRANSPARENT, Color.TRANSPARENT);
            clearQuery.setTextSize(24);
            clearQuery.setPadding(0, 0, 0, 0);
            clearQuery.setContentDescription("清除搜索");
            clearQuery.setOnClickListener(v -> search.setText(""));
            searchBar.addView(clearQuery, new LinearLayout.LayoutParams(dp(48), WRAP));
            searchBar.setOnClickListener(v -> {
                search.requestFocus();
                InputMethodManager ime = context.getSystemService(InputMethodManager.class);
                if (ime != null) ime.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            });
            searchBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            page.addView(searchBar, new LinearLayout.LayoutParams(MATCH, WRAP));

            LinearLayout controls = row();
            controls.setPaddingRelative(dp(4), dp(4), 0, dp(3));
            count = text("", 14, colors.accent, true);
            count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            controls.addView(count, new LinearLayout.LayoutParams(0, WRAP, 1f));
            filter = button("仅看已选", colors.muted, colors.surface, colors.line);
            filter.setOnClickListener(v -> { onlySelected = !onlySelected; refresh(true); });
            controls.addView(filter);
            page.addView(controls);

            FrameLayout results = new FrameLayout(context);
            list = new ListView(context);
            list.setDivider(null);
            list.setDividerHeight(0);
            list.setSelector(new ColorDrawable(Color.TRANSPARENT));
            list.setItemsCanFocus(true);
            list.setPaddingRelative(0, dp(3), 0, dp(3));
            list.setClipToPadding(false);
            results.addView(list, new FrameLayout.LayoutParams(MATCH, MATCH));
            LinearLayout empty = column();
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), 0, dp(12), 0);
            Glyph emptyEmblem = new Glyph(Glyph.SEARCH, colors.accent);
            emptyEmblem.setBackground(shape(colors.tint, 17, Color.TRANSPARENT));
            empty.addView(emptyEmblem, new LinearLayout.LayoutParams(dp(48), dp(48)));
            emptyTitle = text("", 16, colors.ink, true);
            emptyTitle.setGravity(Gravity.CENTER);
            emptyTitle.setPadding(0, dp(8), 0, 0);
            empty.addView(emptyTitle);
            emptyHint = text("", 13, colors.muted, false);
            emptyHint.setGravity(Gravity.CENTER);
            empty.addView(emptyHint);
            results.addView(empty, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
            page.addView(results, new LinearLayout.LayoutParams(MATCH, 0, 1f));
            adapter = new BaseAdapter() {
                @Override public int getCount() { return visible.size(); }
                @Override public Entry getItem(int position) { return visible.get(position); }
                @Override public long getItemId(int position) { return getItem(position).id; }
                @Override public boolean hasStableIds() { return true; }
                @Override public View getView(int position, View recycled, ViewGroup parent) {
                    AppRow row = recycled == null ? new AppRow() : (AppRow) recycled;
                    row.bind(getItem(position));
                    return row;
                }
            };
            list.setAdapter(adapter);
            list.setEmptyView(empty);

            LinearLayout footer = row();
            footer.setPadding(0, dp(6), 0, dp(8));
            clearDraft = button("清空", colors.accent, Color.TRANSPARENT, Color.TRANSPARENT);
            clearDraft.setContentDescription("清空已选应用，保存后生效");
            clearDraft.setOnClickListener(v -> { draft.clear(); refresh(true); });
            footer.addView(clearDraft);
            footer.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1f));
            Button cancel = button("取消", colors.ink, colors.surface, colors.line);
            cancel.setOnClickListener(v -> dismissAllowingStateLoss());
            footer.addView(cancel);
            Button save = button("保存", colors.onAccent, colors.accent, Color.TRANSPARENT);
            save.setOnClickListener(v -> commit(draft));
            LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(WRAP, WRAP);
            saveParams.setMarginStart(dp(8));
            footer.addView(save, saveParams);
            page.addView(footer);

            if (Build.VERSION.SDK_INT >= 30) {
                root.setOnApplyWindowInsetsListener((v, insets) -> {
                    Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                    imeVisible = insets.isVisible(WindowInsets.Type.ime());
                    root.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                    return WindowInsets.CONSUMED;
                });
            }
            page.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                int height = bottom - top;
                // A landscape keyboard can leave very little height. Keep search and results usable;
                // filtering and actions return when the keyboard is closed.
                boolean typing = Build.VERSION.SDK_INT >= 30 ? imeVisible : search.hasFocus();
                boolean compactIme = typing && height < dp(240);
                heading.setVisibility(height < dp(300) ? View.GONE : View.VISIBLE);
                subtitle.setVisibility(height < dp(410) ? View.GONE : View.VISIBLE);
                controls.setVisibility(compactIme ? View.GONE : View.VISIBLE);
                footer.setVisibility(compactIme ? View.GONE : View.VISIBLE);
                emptyEmblem.setVisibility(height < dp(300) ? View.GONE : View.VISIBLE);
            });

            if (state != null) {
                search.setText(state.getString("query", ""));
                search.setSelection(search.length());
            }
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refresh(true); }
                @Override public void afterTextChanged(Editable s) { }
            });
            search.setOnEditorActionListener((v, action, event) -> {
                if (action != EditorInfo.IME_ACTION_SEARCH) return false;
                InputMethodManager ime = context.getSystemService(InputMethodManager.class);
                if (ime != null) ime.hideSoftInputFromWindow(search.getWindowToken(), 0);
                return true;
            });
            refresh(true);
            if (state != null) {
                String anchor = state.getString("anchor");
                for (int i = 0; i < visible.size(); i++) {
                    if (visible.get(i).pkg.equals(anchor)) {
                        list.setSelectionFromTop(i, state.getInt("offset"));
                        break;
                    }
                }
            }
        }

        void saveDraft(Bundle state) {
            state.putStringArrayList("draft", new ArrayList<>(draft));
            state.putString("query", search.getText().toString());
            state.putBoolean("selected", onlySelected);
            int first = list.getFirstVisiblePosition();
            View firstRow = list.getChildAt(0);
            if (firstRow != null && first >= 0 && first < visible.size()) {
                state.putString("anchor", visible.get(first).pkg);
                state.putInt("offset", firstRow.getTop() - list.getPaddingTop());
            }
        }

        private List<Entry> queryApps(Set<String> knownSelection) {
            PackageManager pm = context.getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Map<String, Entry> packages = new LinkedHashMap<>();
            for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
                if (info.activityInfo == null || info.activityInfo.applicationInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (!ChargePolicy.validPackage(pkg) || pkg.equals(context.getPackageName())
                        || pkg.equals(ChargeSettings.HOST_PACKAGE) || packages.containsKey(pkg)) continue;
                ApplicationInfo app = info.activityInfo.applicationInfo;
                CharSequence label = app.loadLabel(pm);
                String name = label == null ? "" : label.toString().trim();
                packages.put(pkg, new Entry(packages.size(), pkg, name.isEmpty() ? pkg : name, app));
            }
            for (String pkg : knownSelection) {
                if (!packages.containsKey(pkg)) packages.put(pkg, new Entry(packages.size(), pkg, "当前列表不可见", null));
            }
            List<Entry> result = new ArrayList<>(packages.values());
            Collator order = Collator.getInstance(context.getResources().getConfiguration().getLocales().get(0));
            result.sort((a, b) -> {
                int cmp = order.compare(a.label, b.label);
                return cmp != 0 ? cmp : a.pkg.compareTo(b.pkg);
            });
            return result;
        }

        private void refresh(boolean resetPosition) {
            String term = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            visible.clear();
            // Selected matches first, then alphabetical. A plain tap does not reorder the list.
            addMatches(term, true);
            if (!onlySelected) addMatches(term, false);
            emptyTitle.setText(!term.isEmpty() ? "没有匹配的应用" : onlySelected ? "还没有选中的应用" : "没有可选应用");
            emptyHint.setText(!term.isEmpty() ? "试试其他名称或包名，或切换筛选。"
                    : onlySelected ? "关闭筛选即可浏览应用。" : "仅显示可启动的应用及已保存的项目。");
            clearQuery.setVisibility(search.length() == 0 ? View.INVISIBLE : View.VISIBLE);
            filter.setSelected(onlySelected);
            if (Build.VERSION.SDK_INT >= 30) filter.setStateDescription(onlySelected ? "已开启" : "已关闭");
            filter.setTextColor(onlySelected ? colors.accent : colors.muted);
            filter.setBackground(ripple(onlySelected ? colors.tint : colors.surface, 16, colors.line));
            updateCount();
            adapter.notifyDataSetChanged();
            if (resetPosition) list.setSelection(0);
        }

        private void addMatches(String term, boolean selected) {
            for (Entry entry : entries) {
                if (draft.contains(entry.pkg) == selected
                        && (entry.normalizedLabel.contains(term) || entry.normalizedPackage.contains(term))) {
                    visible.add(entry);
                }
            }
        }

        private void updateCount() {
            count.setText("已选 " + draft.size() + " 个");
            clearDraft.setEnabled(!draft.isEmpty());
            clearDraft.setAlpha(draft.isEmpty() ? 0.5f : 1f);
        }

        private Drawable icon(Entry entry) {
            if (entry.app == null) return null;
            Drawable drawable = icons.get(entry.pkg);
            if (drawable == null) {
                drawable = entry.app.loadIcon(context.getPackageManager());
                if (drawable != null) icons.put(entry.pkg, drawable);
            }
            return drawable;
        }

        private final class AppRow extends LinearLayout {
            private final LinearLayout card;
            private final TextView name, pkg;
            private final ImageView icon;
            private final Glyph fallback, check;
            private Entry entry;
            private boolean checked;

            AppRow() {
                super(context);
                setOrientation(VERTICAL);
                setPadding(0, 0, 0, dp(6));
                setFocusable(true);
                setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                setOnClickListener(view -> {
                    if (checked) draft.remove(entry.pkg); else draft.add(entry.pkg);
                    if (onlySelected) refresh(false);
                    else { renderSelection(); updateCount(); }
                });

                card = row();
                card.setDuplicateParentStateEnabled(true);
                card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                card.setMinimumHeight(dp(68));
                card.setPaddingRelative(dp(10), dp(10), dp(12), dp(10));
                addView(card, new LinearLayout.LayoutParams(MATCH, WRAP));
                FrameLayout iconHolder = new FrameLayout(context);
                iconHolder.setBackground(shape(colors.iconBg, 13, Color.TRANSPARENT));
                icon = new ImageView(context);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iconHolder.addView(icon, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
                fallback = new Glyph(Glyph.GRID, colors.muted);
                iconHolder.addView(fallback, new FrameLayout.LayoutParams(MATCH, MATCH));
                card.addView(iconHolder, new LinearLayout.LayoutParams(dp(44), dp(44)));
                LinearLayout labels = column();
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, WRAP, 1f);
                labelParams.setMarginStart(dp(11));
                labelParams.setMarginEnd(dp(10));
                card.addView(labels, labelParams);
                name = text("", 16, colors.ink, true);
                name.setMaxLines(1);
                name.setEllipsize(TextUtils.TruncateAt.END);
                labels.addView(name);
                pkg = text("", 12, colors.muted, false);
                pkg.setTextDirection(View.TEXT_DIRECTION_LTR);
                pkg.setMaxLines(1);
                pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                labels.addView(pkg);
                check = new Glyph(Glyph.CHECK, colors.onAccent);
                card.addView(check, new LinearLayout.LayoutParams(dp(26), dp(26)));
            }

            void bind(Entry item) {
                entry = item;
                name.setText(item.label);
                pkg.setText(item.pkg);
                setContentDescription(item.label.equals(item.pkg) ? item.pkg : item.label + "，" + item.pkg);
                Drawable drawable = icon(item);
                icon.setImageDrawable(drawable);
                fallback.setVisibility(drawable == null ? View.VISIBLE : View.GONE);
                renderSelection();
            }

            void renderSelection() {
                checked = draft.contains(entry.pkg);
                card.setBackground(ripple(checked ? colors.tint : colors.surface, 17, colors.line));
                check.setBackground(shape(checked ? colors.accent : Color.TRANSPARENT, 9,
                        checked ? Color.TRANSPARENT : colors.muted));
                check.setAlpha(checked ? 1f : 0.65f);
                check.setDrawMark(checked);
            }

            @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setClassName("android.widget.CheckBox");
                info.setCheckable(true);
                info.setChecked(checked);
            }
        }

        private LinearLayout column() {
            LinearLayout v = new LinearLayout(context);
            v.setOrientation(LinearLayout.VERTICAL);
            return v;
        }

        private LinearLayout row() {
            LinearLayout v = new LinearLayout(context);
            v.setOrientation(LinearLayout.HORIZONTAL);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setBaselineAligned(false);
            return v;
        }

        private TextView text(String value, int sp, int color, boolean medium) {
            TextView view = new TextView(context);
            view.setText(value);
            view.setTextSize(sp);
            view.setTextColor(color);
            if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            return view;
        }

        private Button button(String value, int fg, int bg, int stroke) {
            Button view = new Button(context);
            view.setAllCaps(false);
            view.setText(value);
            view.setTextSize(14);
            view.setTextColor(fg);
            view.setMinWidth(dp(48));
            view.setMinHeight(dp(48));
            view.setMinimumWidth(dp(48));
            view.setMinimumHeight(dp(48));
            view.setPadding(dp(14), dp(4), dp(14), dp(4));
            view.setStateListAnimator(null);
            view.setBackgroundTintList(null);
            view.setBackground(ripple(bg, 16, stroke));
            return view;
        }

        private GradientDrawable shape(int fill, int radius, int stroke) {
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(fill);
            shape.setCornerRadius(dp(radius));
            if (stroke != Color.TRANSPARENT) shape.setStroke(dp(1), stroke);
            return shape;
        }

        private RippleDrawable ripple(int fill, int radius, int stroke) {
            int rgb = (fill == colors.accent ? colors.onAccent : colors.accent) & 0x00FFFFFF;
            ColorStateList overlay = new ColorStateList(new int[][]{
                    {android.R.attr.state_focused}, {}}, new int[]{0x36000000 | rgb, 0x26000000 | rgb});
            return new RippleDrawable(overlay, shape(fill, radius, stroke), shape(Color.WHITE, radius, Color.TRANSPARENT));
        }

        private int dp(float value) {
            return Math.round(value * context.getResources().getDisplayMetrics().density);
        }

        private final class Glyph extends View {
            static final int SEARCH = 0, GRID = 1, CHECK = 2;
            private final int kind;
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private boolean drawMark = true;

            Glyph(int kind, int color) {
                super(context);
                this.kind = kind;
                paint.setColor(color);
                paint.setStrokeWidth(1.9f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStyle(Paint.Style.STROKE);
                setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }

            void setDrawMark(boolean value) { drawMark = value; invalidate(); }

            @Override protected void onDraw(Canvas canvas) {
                if (!drawMark) return;
                canvas.save();
                canvas.translate(getWidth() / 2f, getHeight() / 2f);
                float unit = dp(24) / 24f;
                canvas.scale(unit, unit);
                if (kind == SEARCH) {
                    canvas.drawCircle(-1.5f, -1.5f, 5.5f, paint);
                    canvas.drawLine(2.6f, 2.6f, 7.7f, 7.7f, paint);
                } else if (kind == GRID) {
                    for (int y = -8; y <= 1; y += 9) {
                        for (int x = -8; x <= 1; x += 9) canvas.drawRoundRect(x, y, x + 7, y + 7, 2, 2, paint);
                    }
                } else {
                    canvas.drawLine(-5.5f, 0, -1.7f, 3.6f, paint);
                    canvas.drawLine(-1.7f, 3.6f, 5.8f, -4.2f, paint);
                }
                canvas.restore();
            }
        }
    }

    private static final class Entry {
        final int id;
        final String pkg, label, normalizedPackage, normalizedLabel;
        final ApplicationInfo app;

        Entry(int id, String pkg, String label, ApplicationInfo app) {
            this.id = id;
            this.pkg = pkg;
            this.label = label;
            this.app = app;
            normalizedPackage = pkg.toLowerCase(Locale.ROOT);
            normalizedLabel = label.toLowerCase(Locale.ROOT);
        }
    }

    private static final class Palette {
        final boolean dark;
        final int bg, surface, ink, muted, accent, tint, line, iconBg, onAccent;

        Palette(boolean dark) {
            this.dark = dark;
            bg = dark ? 0xFF101A17 : 0xFFF2F7F5;
            surface = dark ? 0xFF172521 : 0xFFFFFFFF;
            ink = dark ? 0xFFECF8F3 : 0xFF142B25;
            muted = dark ? 0xFFA7BDB4 : 0xFF546760;
            accent = dark ? 0xFF90E9CB : 0xFF00695A;
            tint = dark ? 0xFF203D33 : 0xFFD9F3E8;
            line = dark ? 0xFF345048 : 0xFFD7E6E0;
            iconBg = dark ? 0xFF2B443A : 0xFFECF5F0;
            onAccent = dark ? 0xFF102A22 : 0xFFFFFFFF;
        }
    }
}
