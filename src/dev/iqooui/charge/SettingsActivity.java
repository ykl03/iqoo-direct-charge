package dev.iqooui.charge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import io.github.ykl03.iqoo_direct_charge.R;

public final class SettingsActivity extends Activity {
    private static final int HERO_INK = 0xfff1fbf7, HERO_MUTED = 0xffb7d9cc;
    private static final int LIME = 0xffc9f68d, HERO_TINT = 0xff245447;
    private int bg, surface, ink, muted, accent, tint, border, ripple;
    private Switch enabled;
    private TextView status, rangeValue, rangeHint, batteryValue;
    private boolean rendering;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? 0xff101a17 : 0xfff2f7f5;
        surface = dark ? 0xff172521 : Color.WHITE;
        ink = dark ? 0xffecf8f3 : 0xff142b25;
        muted = dark ? 0xffa7bdb4 : 0xff546760;
        accent = dark ? 0xff90e9cb : 0xff00695a;
        tint = dark ? 0xff203d33 : 0xffd9f3e8;
        border = dark ? 0xff2c443a : 0xffdce9e3;
        ripple = dark ? 0x2890e9cb : 0x1a00695a;

        ScrollView screen = new ScrollView(this);
        screen.setBackgroundColor(bg);
        screen.setFillViewport(true);
        screen.setClipToPadding(false);
        screen.setVerticalScrollBarEnabled(false);
        setContentView(screen);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            int flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            screen.setOnApplyWindowInsetsListener((view, insets) -> {
                WindowInsetsController bars = view.getWindowInsetsController();
                if (bars != null) bars.setSystemBarsAppearance(dark ? 0 : flags, flags);
                Insets barsInset = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(barsInset.left, barsInset.top, barsInset.right, barsInset.bottom);
                return insets;
            });
        }
        getWindow().setStatusBarColor(Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT : bg);
        getWindow().setNavigationBarColor(Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT : bg);

        FrameLayout shell = new FrameLayout(this);
        screen.addView(shell, new ScrollView.LayoutParams(-1, -2));
        LinearLayout page = vertical();
        page.setPadding(dp(20), dp(20), dp(20), dp(24));
        shell.addView(page, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL));
        shell.addOnLayoutChangeListener((view, left, topEdge, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = Math.min(dp(580), right - left);
            if (width > 0 && page.getLayoutParams().width != width) {
                page.getLayoutParams().width = width;
                page.requestLayout();
            }
        });

        LinearLayout brand = horizontal();
        brand.setGravity(Gravity.CENTER_VERTICAL);
        TextView wordmark = text("iQOO  /  DIRECT CHARGE", 11, accent, true);
        wordmark.setLetterSpacing(0.08f);
        weight(brand, wordmark);
        TextView version = pill(version(), bg, muted);
        brand.addView(version);
        page.addView(brand);
        TextView title = text("直驱供电", 34, ink, true);
        title.setAccessibilityHeading(true);
        page.addView(title);
        TextView lead = text("管理有线供电的自动联动", 14, muted, false);
        page.addView(lead);
        append(page, masterCard(), 20);

        append(page, section("联动规则"), 24);
        LinearLayout rules = card();
        append(page, rules, 8);
        LinearLayout scope = row("联动范围", 0, this::chooseAppMode);
        rangeValue = (TextView) scope.findViewWithTag("value");
        rangeHint = (TextView) scope.findViewWithTag("hint");
        rules.addView(scope);
        View divider = new View(this);
        divider.setBackgroundColor(border);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.setMargins(dp(62), 0, dp(16), 0);
        rules.addView(divider, dividerParams);
        LinearLayout battery = row("最低启用电量", 1, this::choosePercent);
        batteryValue = (TextView) battery.findViewWithTag("value");
        ((TextView) battery.findViewWithTag("hint")).setText("达到门槛后才请求原厂直驱");
        rules.addView(battery);

        append(page, section("使用指南"), 24);
        LinearLayout guide = card();
        LinearLayout details = vertical();
        details.setPadding(dp(16), dp(2), dp(16), dp(14));
        guide.addView(row("兼容性与使用提示", 2, () -> {
            details.setVisibility(details.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        }));
        details.setVisibility(View.GONE);
        for (String line : new String[]{"LSPosed 作用域只选「游戏魔盒」。自选应用无需加入游戏魔盒，但设备须支持原厂全局直驱。",
                "重启后未生效，可先打开一次原厂游戏魔盒。更改设置后建议退出目标应用再进入；仅电量上涨不会重试。",
                "若同时使用 iqooui 动图，先关闭旧模块的直驱联动。原厂确认与温控策略保持不变。",
                "诊断日志：IqoouiDirectCharge"}) append(details, text(line, 13, muted, false), 6);
        guide.addView(details);
        LinearLayout export = row("导出诊断日志", 3, this::exportLog);
        ((TextView) export.findViewWithTag("hint")).setText("保存到 Download，反馈时附上");
        guide.addView(export);
        append(page, guide, 8);
        AppPicker.rebind(this, this::render);
    }

    private LinearLayout masterCard() {
        LinearLayout box = vertical();
        GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff102c26, 0xff1c5040});
        gradient.setCornerRadius(dp(26));
        box.setBackground(gradient);
        box.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout top = horizontal();
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_launcher);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(mark, new LinearLayout.LayoutParams(dp(42), dp(42)));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        status = pill("已关闭", HERO_TINT, HERO_MUTED);
        top.addView(status);
        box.addView(top);

        enabled = new Switch(this);
        enabled.setText("启用直驱联动");
        enabled.setTextColor(HERO_INK);
        enabled.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        enabled.setTextSize(20);
        enabled.setMinHeight(dp(56));
        enabled.setSwitchPadding(dp(16));
        enabled.setShowText(false);
        int[][] states = {{android.R.attr.state_checked}, {}};
        enabled.setThumbTintList(new ColorStateList(states, new int[]{LIME, 0xffe1e9e4}));
        enabled.setTrackTintList(new ColorStateList(states, new int[]{0xff589777, 0xff61786f}));
        enabled.setOnCheckedChangeListener((button, checked) -> {
            if (!rendering) saved(ChargeSettings.setEnabled(this, checked));
        });
        append(box, enabled, 6);
        box.addView(text("满足联动条件时，向原厂请求直驱供电。", 13, HERO_MUTED, false));
        return box;
    }

    @Override protected void onResume() { super.onResume(); render(); }

    private void render() {
        ChargeSettings settings = ChargeSettings.read(this);
        rendering = true;
        try {
            enabled.setChecked(settings.enabled);
            status.setText(settings.enabled ? "联动已启用" : "联动已关闭");
            status.setTextColor(settings.enabled ? LIME : HERO_MUTED);
            rangeValue.setText(settings.customApps ? "已选 " + settings.apps.size() + " 个" : "默认游戏");
            rangeHint.setText(!settings.customApps ? "跟随游戏魔盒识别"
                    : settings.apps.isEmpty() ? "名单为空，不会触发" : "仅联动选中的前台应用");
            batteryValue.setText(settings.percent + "%");
        } finally { rendering = false; }
    }

    private void chooseAppMode() {
        ChargeSettings settings = ChargeSettings.read(this);
        LinearLayout panel = panel();
        panel.addView(heading("联动范围", "选择哪些前台应用可触发直驱"));
        AlertDialog dialog = createDialog(panel);
        append(panel, modeTile("默认游戏", "跟随游戏魔盒识别，不用逐个添加", !settings.customApps, () -> {
            if (saved(ChargeSettings.useStockGames(this))) dialog.dismiss();
        }), 18);
        append(panel, modeTile("自选应用", "按名单联动，无需加入游戏魔盒", settings.customApps, () -> {
            dialog.dismiss();
            AppPicker.show(this, this::render);
        }), 8);
        Button cancel = button("取消", false);
        cancel.setOnClickListener(v -> dialog.dismiss());
        append(panel, cancel, 14);
        dialog.show();
    }

    private void choosePercent() {
        LinearLayout panel = panel();
        panel.addView(heading("最低启用电量", "电量达标时才会向原厂请求直驱"));
        TextView value = text("", 42, accent, true);
        value.setGravity(Gravity.CENTER_HORIZONTAL);
        append(panel, value, 10);
        final int min = ChargePolicy.MIN_PERCENT, max = ChargePolicy.MAX_PERCENT;
        int[] draft = {ChargeSettings.read(this).percent};
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(draft[0] - min);
        bar.setMinHeight(dp(48));
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(border));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        Runnable label = () -> {
            value.setText(draft[0] + "%");
            bar.setContentDescription("最低启用电量，" + draft[0] + "%");
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seek, int progress, boolean fromUser) {
                draft[0] = min + progress; label.run();
            }
            @Override public void onStartTrackingTouch(SeekBar seek) { }
            @Override public void onStopTrackingTouch(SeekBar seek) { }
        });
        label.run();
        panel.addView(bar);
        LinearLayout limits = horizontal();
        weight(limits, text(min + "%", 12, muted, true));
        limits.addView(text(max + "%", 12, muted, true));
        panel.addView(limits);
        LinearLayout steps = horizontal();
        Button minus = button("−", false), plus = button("+", false), preset = button("恢复默认", false);
        minus.setContentDescription("降低电量门槛一个百分点");
        plus.setContentDescription("提高电量门槛一个百分点");
        minus.setOnClickListener(v -> bar.setProgress(Math.max(0, bar.getProgress() - 1)));
        plus.setOnClickListener(v -> bar.setProgress(Math.min(max - min, bar.getProgress() + 1)));
        preset.setOnClickListener(v -> bar.setProgress(ChargePolicy.DEFAULT_PERCENT - min));
        steps.addView(minus, new LinearLayout.LayoutParams(dp(48), -2));
        weight(steps, preset);
        steps.addView(plus, new LinearLayout.LayoutParams(dp(48), -2));
        append(panel, steps, 10);
        AlertDialog dialog = createDialog(panel);
        Button cancel = button("取消", false), save = button("保存门槛", true);
        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> { if (saved(ChargeSettings.setPercent(this, draft[0]))) dialog.dismiss(); });
        LinearLayout actions = horizontal();
        weight(actions, cancel);
        weight(actions, save);
        append(panel, actions, 14);
        dialog.show();
    }

    private LinearLayout row(String name, int symbol, Runnable click) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(72));
        row.setPadding(dp(14), dp(10), dp(12), dp(10));
        row.setBackground(press(Color.TRANSPARENT, 20));
        row.setFocusable(true);
        row.setOnClickListener(v -> click.run());
        int[] icons = {R.drawable.ic_scope, R.drawable.ic_battery, R.drawable.ic_info, R.drawable.ic_export};
        ImageView icon = new ImageView(this);
        icon.setImageResource(icons[symbol]);
        icon.setColorFilter(accent);
        icon.setPadding(dp(8), dp(8), dp(8), dp(8));
        icon.setBackground(shape(tint, 13));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout words = vertical();
        words.setPadding(dp(10), 0, dp(5), 0);
        words.addView(text(name, 16, ink, true));
        TextView hint = text("", 12, muted, false);
        hint.setTag("hint");
        if (symbol == 2) hint.setVisibility(View.GONE);
        words.addView(hint);
        weight(row, words);
        TextView value = pill("", tint, accent);
        value.setTag("value");
        if (symbol == 2 || symbol == 3) value.setVisibility(View.GONE);
        row.addView(value);
        TextView arrow = text("›", 22, muted, false);
        arrow.setGravity(Gravity.CENTER);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(18), -2));
        return row;
    }

    private LinearLayout modeTile(String title, String hint, boolean active, Runnable click) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(12), dp(12));
        row.setMinimumHeight(dp(64));
        row.setBackground(press(active ? tint : bg, 17));
        row.setFocusable(true);
        row.setOnClickListener(v -> click.run());
        LinearLayout words = vertical();
        words.addView(text(title, 16, ink, true));
        words.addView(text(hint, 12, muted, false));
        weight(row, words);
        if (active) row.addView(pill("当前", surface, accent));
        return row;
    }

    private LinearLayout heading(String title, String desc) {
        LinearLayout heading = vertical();
        TextView label = text(title, 23, ink, true);
        label.setAccessibilityHeading(true);
        heading.addView(label);
        append(heading, text(desc, 13, muted, false), 4);
        return heading;
    }

    private AlertDialog createDialog(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(shape(surface, 26));
        });
        return dialog;
    }

    private LinearLayout panel() {
        LinearLayout panel = vertical();
        panel.setPadding(dp(20), dp(20), dp(20), dp(16));
        return panel;
    }

    private LinearLayout card() {
        LinearLayout card = vertical();
        GradientDrawable shape = shape(surface, 22);
        shape.setStroke(dp(1), border);
        card.setBackground(shape);
        return card;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setTextColor(primary ? (bg == 0xff101a17 ? 0xff102c26 : Color.WHITE) : accent);
        button.setBackground(press(primary ? accent : Color.TRANSPARENT, 14));
        return button;
    }

    private TextView section(String title) {
        TextView label = text(title, 13, accent, true);
        label.setAccessibilityHeading(true);
        label.setPadding(dp(3), 0, 0, 0);
        return label;
    }

    private TextView pill(String value, int fill, int color) {
        TextView pill = text(value, 12, color, true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(9), dp(4), dp(9), dp(4));
        pill.setBackground(shape(fill, 24));
        return pill;
    }

    private TextView text(String value, int size, int color, boolean strong) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (strong) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private RippleDrawable press(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape(fill, radius), shape(Color.WHITE, radius));
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() { return new LinearLayout(this); }

    private void append(LinearLayout layout, View view, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(gap);
        layout.addView(view, lp);
    }

    private void weight(LinearLayout layout, View view) {
        layout.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private boolean saved(boolean result) {
        render();
        if (!result) Toast.makeText(this, "未写入设置，请重试", Toast.LENGTH_LONG).show();
        return result;
    }

    private void exportLog() {
        final String name = "iqoo-direct-charge-log-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
        new Thread(() -> {
            String message;
            try {
                saveReport(name, buildDiagnosticReport());
                message = "日志已导出到 Download/" + name;
            } catch (Exception e) {
                message = "导出失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            final String shown = message;
            runOnUiThread(() -> Toast.makeText(SettingsActivity.this, shown, Toast.LENGTH_LONG).show());
        }, "DirectChargeExport").start();
    }

    private String buildDiagnosticReport() {
        StringBuilder report = new StringBuilder();
        report.append("iQOO 直驱供电诊断日志\n");
        report.append("导出时间: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
                .format(new Date())).append('\n');
        PackageManager pm = getPackageManager();
        try {
            PackageInfo info = pm.getPackageInfo(getPackageName(), 0);
            report.append("模块版本: ").append(info.versionName).append(" (").append(info.getLongVersionCode()).append(")\n");
        } catch (PackageManager.NameNotFoundException e) {
            report.append("模块版本: 未知\n");
        }
        report.append("系统: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" / Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        try {
            PackageInfo host = pm.getPackageInfo(ChargeSettings.HOST_PACKAGE, 0);
            report.append("游戏魔盒: ").append(host.versionName).append(" (").append(host.getLongVersionCode()).append(")\n");
        } catch (PackageManager.NameNotFoundException e) {
            report.append("游戏魔盒: 未安装或不可见\n");
        }
        ChargeSettings settings = ChargeSettings.read(this);
        report.append("设置: 总开关=").append(settings.enabled ? "开" : "关")
                .append(", 联动范围=").append(settings.customApps ? "自选应用" : "默认游戏")
                .append(", 最低启用电量=").append(settings.percent).append("%\n");
        if (settings.customApps) {
            List<String> packages = new ArrayList<>(settings.apps);
            Collections.sort(packages);
            report.append("已选应用: ").append(packages.isEmpty() ? "（空）" : android.text.TextUtils.join(", ", packages)).append('\n');
        }
        report.append("----- 模块日志（最多保留最近约 64 KB）-----\n");
        String log = ConfigProvider.readLog(this);
        report.append(log.isEmpty() ? "（暂无日志；可先复现一次问题再导出）\n" : log);
        report.append("----- 日志结束 -----\n");
        return report.toString();
    }

    private void saveReport(String name, String report) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("无法创建导出文件");
        try {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("无法写入导出文件");
                out.write(report.getBytes(StandardCharsets.UTF_8));
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
        } catch (IOException | RuntimeException e) {
            try { getContentResolver().delete(uri, null, null); } catch (RuntimeException ignored) { }
            throw e;
        }
    }

    private String version() {
        try { return "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "LSPosed"; }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
