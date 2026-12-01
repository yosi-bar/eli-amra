package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

/**
 * A "links" category: a list of big buttons. Each item is either a direct website
 * ("url") or a Telegram bot / channel ("telegram"). The list comes from the "items"
 * of the tile in eliamra-home.json.
 */
public class EliAmraLinks extends BaseFragment {

    private final String screenTitle;
    private final JSONArray items;

    public EliAmraLinks(String title, JSONArray items) {
        this.screenTitle = title;
        this.items = items != null ? items : new JSONArray();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(screenTitle);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(12);
        list.setPadding(pad, pad, pad, pad);
        scroll.addView(list);
        fragmentView = scroll;

        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null || o.optBoolean("hidden", false)) {
                continue;
            }
            String url = o.optString("url", "").trim();
            String tg = o.optString("telegram", "").trim();
            if (url.isEmpty() && tg.isEmpty()) {
                continue;
            }
            list.addView(createButton(context, o, url, tg));
        }
        return fragmentView;
    }

    private View createButton(Context context, JSONObject o, String url, String tg) {
        TextView b = new TextView(context);
        String emoji = o.optString("emoji", "");
        String title = o.optString("title", !url.isEmpty() ? url : tg);
        b.setText(emoji.isEmpty() ? title : emoji + "  " + title);
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(19);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        int p = AndroidUtilities.dp(18);
        b.setPadding(p, p, p, p);
        int color;
        try {
            color = Color.parseColor(o.optString("color", "#1E88E5"));
        } catch (Throwable e) {
            color = 0xFF1E88E5;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(14));
        bg.setColor(color);
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(6));
        b.setLayoutParams(lp);

        if (!tg.isEmpty()) {
            String text = o.optString("text", "");
            b.setOnClickListener(v -> EliAmraHome.openUsername(this, tg, text));
        } else {
            b.setOnClickListener(v -> {
                if (getParentActivity() != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                    Browser.openUrl(getParentActivity(), url);
                }
            });
        }
        return b;
    }
}
