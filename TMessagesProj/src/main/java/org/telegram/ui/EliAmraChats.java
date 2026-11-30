package org.telegram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

/**
 * Closed mode: instead of the user's personal Telegram chat list, show only the
 * bots / channels / groups the admin approved in eliamra-home.json ("allowed").
 */
public class EliAmraChats extends BaseFragment {

    private static final String DEFAULT_ALLOWED = "[{\"title\":\"הבוט של אלי עמרה\",\"emoji\":\"🤖\",\"telegram\":\"eliamra111bot\"}]";

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("צ'אטים");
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
        int pad = AndroidUtilities.dp(8);
        list.setPadding(pad, pad, pad, pad);
        scroll.addView(list);
        fragmentView = scroll;

        JSONArray allowed = EliAmraHome.currentConfig().optJSONArray("allowed");
        if (allowed == null) {
            try {
                allowed = new JSONArray(DEFAULT_ALLOWED);
            } catch (Throwable e) {
                allowed = new JSONArray();
            }
        }
        for (int i = 0; i < allowed.length(); i++) {
            JSONObject o = allowed.optJSONObject(i);
            if (o == null || o.optBoolean("hidden", false) || o.optString("telegram", "").trim().isEmpty()) {
                continue;
            }
            list.addView(createRow(context, o));
        }
        return fragmentView;
    }

    private View createRow(Context context, JSONObject o) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = AndroidUtilities.dp(14);
        row.setPadding(p, p, p, p);
        row.setBackground(Theme.getSelectorDrawable(false));

        TextView emoji = new TextView(context);
        emoji.setText(o.optString("emoji", "💬"));
        emoji.setTextSize(30);
        row.addView(emoji);

        TextView title = new TextView(context);
        title.setText(o.optString("title", o.optString("telegram")));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setPadding(AndroidUtilities.dp(14), 0, 0, 0);
        row.addView(title);

        String user = o.optString("telegram").trim();
        row.setOnClickListener(v -> EliAmraHome.openUsername(this, user, o.optString("text", "")));
        return row;
    }
}
