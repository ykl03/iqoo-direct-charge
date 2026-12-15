package dev.iqooui.charge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SettingsActivity extends Activity {
    private Switch enabled;
    private Button appsButton, percentButton;
    private TextView summary;
    private boolean rendering;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView screen = new ScrollView(this);
        screen.setBackgroundColor(Color.rgb(246, 250, 248));
        screen.setFillViewport(true);
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        setContentView(screen);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(20), dp(20), dp(24));
        screen.addView(page);

        TextView title = text("iQOO 直驱供电", 28);
        title.setTextColor(Color.rgb(21, 74, 59));
        page.addView(title);
        page.addView(text("默认跟随原厂游戏助手的游戏识别，也可仅对选中的应用联动。", 15));

        enabled = new Switch(this);
        enabled.setText("启用直驱联动");
        enabled.setTextSize(17);
        enabled.setMinHeight(dp(54));
        page.addView(enabled);
        enabled.setOnCheckedChangeListener((button, checked) -> {
            if (!rendering) saved(ChargeSettings.setEnabled(this, checked));
        });

        appsButton = new Button(this);
        appsButton.setOnClickListener(v -> chooseAppMode());
        page.addView(appsButton);
        summary = text("", 14);
        page.addView(summary);

        percentButton = new Button(this);
        percentButton.setOnClickListener(v -> choosePercent());
        page.addView(percentButton);
        page.addView(text("门槛可设 20%～100%。首次进入应用或插入有线电源时检查；仅电量上涨不会重新尝试。", 14));
        page.addView(text("在 LSPosed 中启用本模块，作用域只选「游戏魔盒」。应用还须被原厂游戏助手识别；如系统支持，请先将它添加到游戏魔盒。", 14));
        page.addView(text("如果装有 iqooui 动图，请先退出游戏，再关闭旧模块里的直驱联动。更改设置后建议退出目标应用再进入。", 14));
        page.addView(text("原厂确认与温控策略保持不变。诊断日志：IqoouiDirectCharge。" + version(), 13));
    }

    @Override protected void onResume() { super.onResume(); render(); }

    private void render() {
        ChargeSettings settings = ChargeSettings.read(this);
        rendering = true;
        try {
            enabled.setChecked(settings.enabled);
            appsButton.setText(settings.customApps ? "联动范围：仅选中的应用（" + settings.apps.size() + " 个）"
                    : "联动范围：游戏魔盒识别的游戏（默认）");
            summary.setText(!settings.customApps ? "无需逐个选择游戏，与旧版联动范围一致。"
                    : settings.apps.isEmpty() ? "自定义名单为空，不会触发联动。" : "仅勾选且被游戏魔盒识别的应用可联动。");
            percentButton.setText("最低启用电量：" + settings.percent + "%");
        } finally { rendering = false; }
    }

    private void choosePercent() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(Integer.toString(ChargeSettings.read(this).percent));
        input.setSelectAllOnFocus(true);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("最低启用电量（%）")
                .setMessage("请输入 20 到 100 之间的整数。原厂直驱限制仍然有效。")
                .setView(input).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int percent;
            try { percent = Integer.parseInt(input.getText().toString().trim()); }
            catch (NumberFormatException e) { percent = -1; }
            if (!ChargePolicy.validThreshold(percent)) { input.setError("请输入 20～100 的整数"); return; }
            if (saved(ChargeSettings.setPercent(this, percent))) dialog.dismiss();
        });
    }

    private void chooseAppMode() {
        new AlertDialog.Builder(this).setTitle("联动范围").setItems(
                new String[]{"游戏魔盒识别的游戏（默认）", "仅选中的应用…"}, (dialog, choice) -> {
                    if (choice == 0) saved(ChargeSettings.useStockGames(this));
                    else chooseApps();
                }).setNegativeButton("取消", null).show();
    }

    private void chooseApps() {
        Set<String> draft = new HashSet<>(ChargeSettings.read(this).apps);
        List<AppRow> all = listApps(draft);
        List<AppRow> visible = new ArrayList<>();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), 0, dp(16), 0);
        EditText search = new EditText(this);
        search.setHint("搜索应用名称或包名");
        search.setSingleLine(true);
        panel.addView(search);
        TextView count = text("", 14);
        panel.addView(count);
        ListView list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        panel.addView(list, new LinearLayout.LayoutParams(-1, dp(280)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选择联动应用")
                .setView(panel).setNegativeButton("取消", null).setNeutralButton("清空", null)
                .setPositiveButton("保存", null).create();

        Runnable updateCount = () -> count.setText("已选 " + draft.size() + " 个"
                + (visible.isEmpty() ? " · 没有匹配的应用" : ""));
        Runnable refresh = () -> {
            String term = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            visible.clear();
            List<String> labels = new ArrayList<>();
            for (AppRow app : all) {
                if (!app.label.toLowerCase(Locale.ROOT).contains(term)
                        && !app.pkg.toLowerCase(Locale.ROOT).contains(term)) continue;
                visible.add(app);
                labels.add(app.label + "\n" + app.pkg);
            }
            list.clearChoices();
            list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_multiple_choice, labels));
            for (int i = 0; i < visible.size(); i++) list.setItemChecked(i, draft.contains(visible.get(i).pkg));
            updateCount.run();
        };
        list.setOnItemClickListener((parent, row, position, id) -> {
            String pkg = visible.get(position).pkg;
            if (list.isItemChecked(position)) draft.add(pkg); else draft.remove(pkg);
            updateCount.run();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refresh.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        refresh.run();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { draft.clear(); refresh.run(); });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (saved(ChargeSettings.setApps(this, draft))) dialog.dismiss();
        });
    }

    private List<AppRow> listApps(Set<String> selected) {
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, AppRow> byPackage = new HashMap<>();
        for (ResolveInfo app : pm.queryIntentActivities(launcher, 0)) {
            if (app.activityInfo == null) continue;
            String pkg = app.activityInfo.packageName;
            if (!ChargePolicy.validPackage(pkg) || pkg.equals(getPackageName()) || pkg.equals(ChargeSettings.HOST_PACKAGE)) continue;
            CharSequence label = app.activityInfo.applicationInfo.loadLabel(pm);
            byPackage.putIfAbsent(pkg, new AppRow(pkg, label == null ? pkg : label.toString()));
        }
        for (String pkg : selected) byPackage.putIfAbsent(pkg, new AppRow(pkg, "已选（当前列表不可见）"));
        List<AppRow> entries = new ArrayList<>(byPackage.values());
        Collator col = Collator.getInstance();
        entries.sort((a, b) -> {
            int compare = Boolean.compare(selected.contains(b.pkg), selected.contains(a.pkg));
            if (compare == 0) compare = col.compare(a.label, b.label);
            return compare == 0 ? a.pkg.compareTo(b.pkg) : compare;
        });
        return entries;
    }

    private boolean saved(boolean result) {
        render();
        if (!result) Toast.makeText(this, "未写入设置，请重试", Toast.LENGTH_LONG).show();
        return result;
    }

    private String version() {
        try { return " 版本 " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return ""; }
    }

    private TextView text(String value, int size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setPadding(0, dp(4), 0, dp(8));
        return text;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static final class AppRow {
        final String pkg, label;
        AppRow(String pkg, String label) { this.pkg = pkg; this.label = label; }
    }
}
