package io.github.yumiao_dev.toybypass;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Settings UI. Toggles are written to SharedPreferences("toy_cfg") and read by
 * ConfigProvider from the hooked Bilibili process.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "toy_cfg";

    private SharedPreferences sp;
    private Switch swEnabled, swFollow, swLike, swCoin, swFav, swCharge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences(PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Toy 三连伪造");
        title.setTextSize(22f);
        title.setPadding(0, 0, 0, dp(6));
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("在 B 站 Toy 页面里伪造互动状态，让页面的“关注 / 三连”校验直接通过。\n"
                + "只影响页面内的判断，不会真的点赞、投币、收藏或关注，也不会改动账号数据。\n"
                + "修改后重新打开 Toy 页面即可生效。");
        desc.setTextSize(14f);
        desc.setPadding(0, 0, 0, dp(18));
        root.addView(desc);

        swEnabled = addSwitch(root, "总开关", "关闭后所有伪造都不生效", "enabled", true);
        swFollow = addSwitch(root, "伪造“关注作者”", "让 getAuthorRelation 返回 isFollowing=true", "follow", true);
        swLike = addSwitch(root, "伪造“点赞”", "liked=true", "like", true);
        swCoin = addSwitch(root, "伪造“投币”", "coinCount=2（满足 ×2 的要求）", "coin", true);
        swFav = addSwitch(root, "伪造“收藏”", "favorited=true", "fav", true);
        swCharge = addSwitch(root, "伪造“包月充电”", "isCharging=true（默认关闭）", "charge", false);

        TextView note = new TextView(this);
        note.setText("\n提示：\n"
                + "· 需要先在 LSPosed 里启用本模块并勾选「哔哩哔哩」。\n"
                + "· 首次使用请强行停止 B 站后重新打开。\n"
                + "· 仅对 bilibili.com/toy/ 与 bilibilitoy.com/toy/ 页面注入，其他页面不受影响。");
        note.setTextSize(13f);
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note);

        setContentView(scroll);
    }

    private Switch addSwitch(LinearLayout parent, String label, String sub, final String key, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, dp(10));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        texts.setLayoutParams(lp);

        TextView t1 = new TextView(this);
        t1.setText(label);
        t1.setTextSize(16f);
        texts.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(sub);
        t2.setTextSize(12f);
        texts.addView(t2);

        final Switch sw = new Switch(this);
        sw.setChecked(sp.getBoolean(key, def));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                sp.edit().putBoolean(key, isChecked).apply();
            }
        });
        row.addView(texts);
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
