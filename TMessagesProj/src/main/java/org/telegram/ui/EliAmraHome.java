package org.telegram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.EliAmraBot;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Eli Amra home screen: big tiles shown when the app opens.
 * The tiles come from eliamra-home.json in the GitHub repo, so admins can add or
 * remove categories without building a new APK. Built-in defaults are used offline.
 */
public class EliAmraHome extends BaseFragment {

    public static final String CONFIG_URL = "https://raw.githubusercontent.com/yosi-bar/eli-amra/master/eliamra-home.json";
    private static final String PREFS = "eliamra_home";
    private static final String KEY_CONFIG = "config";

    private static final String DEFAULT_CONFIG = "{\"title\":\"אלי עמרה\",\"tiles\":["
            + "{\"title\":\"חדשות ועדכונים\",\"emoji\":\"📰\",\"color\":\"#1E88E5\",\"type\":\"links\",\"items\":["
            + "{\"title\":\"ynet\",\"color\":\"#D32F2F\",\"url\":\"https://www.ynet.co.il/\"},"
            + "{\"title\":\"חדשות 12 - mako\",\"color\":\"#7B1FA2\",\"url\":\"https://www.mako.co.il/news\"},"
            + "{\"title\":\"כאן חדשות\",\"color\":\"#0091EA\",\"url\":\"https://www.kan.org.il/\"},"
            + "{\"title\":\"וואלה חדשות\",\"color\":\"#00897B\",\"url\":\"https://news.walla.co.il/\"},"
            + "{\"title\":\"הבוט של אלי עמרה\",\"color\":\"#1E88E5\",\"telegram\":\"eliamra111bot\"}]},"
            + "{\"title\":\"סרטים וסדרות\",\"emoji\":\"🎬\",\"color\":\"#E53935\",\"type\":\"movies\"},"
            + "{\"title\":\"שופינג\",\"emoji\":\"🛍\",\"color\":\"#FB8C00\",\"type\":\"links\",\"items\":["
            + "{\"title\":\"AliExpress\",\"color\":\"#E53935\",\"url\":\"https://he.aliexpress.com/\"},"
            + "{\"title\":\"Amazon\",\"color\":\"#FB8C00\",\"url\":\"https://www.amazon.com/\"},"
            + "{\"title\":\"KSP\",\"color\":\"#1E88E5\",\"url\":\"https://ksp.co.il/\"},"
            + "{\"title\":\"zap - השוואת מחירים\",\"color\":\"#43A047\",\"url\":\"https://www.zap.co.il/\"}]},"
            + "{\"title\":\"צ'אטים\",\"emoji\":\"💬\",\"color\":\"#43A047\",\"type\":\"chats\"}"
            + "]}";

    private static boolean shownThisLaunch;

    private LinearLayout grid;

    /** Called from the chat list: shows the home screen once per app launch. */
    public static void showOnLaunch(BaseFragment dialogs) {
        if (dialogs == null || dialogs.getParentLayout() == null || !dialogs.getUserConfig().isClientActivated()) {
            return;
        }
        boolean closed = isClosedMode();
        // Normal mode: once per launch. Closed mode: every time the raw chat list shows up, go back to the home screen.
        if (shownThisLaunch && !closed) {
            return;
        }
        if (presenting) {
            return;
        }
        shownThisLaunch = true;
        presenting = true;
        AndroidUtilities.runOnUIThread(() -> {
            presenting = false;
            if (dialogs.getParentLayout() != null && dialogs.getParentActivity() != null) {
                dialogs.presentFragment(new EliAmraHome(), false, true);
            }
        });
    }

    private static boolean presenting;

    /** Closed mode (default): the raw Telegram chat list and personal chats are hidden. */
    public static boolean isClosedMode() {
        return currentConfig().optBoolean("closed", true);
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (isClosedMode()) {
            if (invoked && getParentActivity() != null) {
                getParentActivity().moveTaskToBack(true);
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    @Override
    public boolean isSwipeBackEnabled(android.view.MotionEvent event) {
        return !isClosedMode();
    }

    @Override
    public boolean canBeginSlide() {
        return !isClosedMode();
    }

    /** Opens a bot/channel by username and optionally sends it a text. */
    public static void openUsername(BaseFragment from, String username, String text) {
        if (username.startsWith("@")) {
            username = username.substring(1);
        }
        MessagesController controller = from.getMessagesController();
        int account = from.getCurrentAccount();
        controller.getUserNameResolver().resolve(username, peerId -> {
            if (peerId == null || peerId == Long.MAX_VALUE || peerId == 0 || from.getParentLayout() == null) {
                return;
            }
            from.presentFragment(ChatActivity.of(peerId));
            if (!TextUtils.isEmpty(text)) {
                SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(text, peerId));
            }
        });
    }

    /** The latest admin config (downloaded or built-in). */
    public static JSONObject currentConfig() {
        try {
            return new JSONObject(prefs().getString(KEY_CONFIG, DEFAULT_CONFIG));
        } catch (Throwable e) {
            try {
                return new JSONObject(DEFAULT_CONFIG);
            } catch (Throwable e2) {
                return new JSONObject();
            }
        }
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override
    public View createView(Context context) {
        if (!isClosedMode()) {
            actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        }
        actionBar.setAllowOverlayTitle(true);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        ScrollView scroll = new ScrollView(context);
        grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(12);
        grid.setPadding(pad, pad, pad, pad);
        scroll.addView(grid);
        root.addView(scroll, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        fragmentView = root;

        render(prefs().getString(KEY_CONFIG, DEFAULT_CONFIG));
        fetchConfig();
        return fragmentView;
    }

    private void fetchConfig() {
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(CONFIG_URL + "?t=" + (System.currentTimeMillis() / 60000)).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setUseCaches(false);
                if (conn.getResponseCode() != 200) {
                    return;
                }
                InputStream in = conn.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                in.close();
                String json = out.toString("UTF-8");
                new JSONObject(json).getJSONArray("tiles"); // validate
                String old = prefs().getString(KEY_CONFIG, DEFAULT_CONFIG);
                if (!json.equals(old)) {
                    prefs().edit().putString(KEY_CONFIG, json).apply();
                    AndroidUtilities.runOnUIThread(() -> {
                        if (grid != null) {
                            render(json);
                        }
                    });
                }
            } catch (Throwable e) {
                FileLog.e(e);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });
    }

    private void render(String json) {
        JSONObject config;
        JSONArray tiles;
        try {
            config = new JSONObject(json);
            tiles = config.getJSONArray("tiles");
        } catch (Throwable e) {
            FileLog.e(e);
            if (DEFAULT_CONFIG.equals(json)) {
                return;
            }
            render(DEFAULT_CONFIG);
            return;
        }
        actionBar.setTitle(config.optString("title", "אלי עמרה"));
        grid.removeAllViews();
        Context context = grid.getContext();
        LinearLayout row = null;
        int count = 0;
        for (int i = 0; i < tiles.length(); i++) {
            JSONObject tile = tiles.optJSONObject(i);
            if (tile == null || tile.optBoolean("hidden", false)) {
                continue;
            }
            if (count % 2 == 0) {
                row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(160)));
            }
            View v = createTile(context, tile);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            int m = AndroidUtilities.dp(6);
            lp.setMargins(m, m, m, m);
            row.addView(v, lp);
            count++;
        }
        if (row != null && count % 2 == 1) {
            View spacer = new View(context);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            int m = AndroidUtilities.dp(6);
            lp.setMargins(m, m, m, m);
            row.addView(spacer, lp);
        }
    }

    private View createTile(Context context, JSONObject tile) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = AndroidUtilities.dp(8);
        box.setPadding(pad, pad, pad, pad);

        int color;
        try {
            color = Color.parseColor(tile.optString("color", "#1E88E5"));
        } catch (Throwable e) {
            color = 0xFF1E88E5;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(18));
        bg.setColor(color);
        box.setBackground(bg);

        TextView emoji = new TextView(context);
        emoji.setText(tile.optString("emoji", ""));
        emoji.setTextSize(44);
        emoji.setGravity(Gravity.CENTER);
        box.addView(emoji);

        TextView title = new TextView(context);
        title.setText(tile.optString("title", ""));
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, AndroidUtilities.dp(8), 0, 0);
        box.addView(title);

        box.setOnClickListener(v -> openTile(tile));
        return box;
    }

    private void openTile(JSONObject tile) {
        String type = tile.optString("type", "chats");
        String target = tile.optString("target", "").trim();
        if (target.startsWith("@")) {
            target = target.substring(1);
        }
        switch (type) {
            case "url":
                if (!TextUtils.isEmpty(target) && getParentActivity() != null) {
                    Browser.openUrl(getParentActivity(), target);
                }
                break;
            case "movies":
                presentFragment(new EliAmraMovies());
                break;
            case "links":
                presentFragment(new EliAmraLinks(tile.optString("title", ""), tile.optJSONArray("items")));
                break;
            case "bot":
            case "channel":
                openUsername(this, TextUtils.isEmpty(target) ? EliAmraBot.BOT_USERNAME : target, tile.optString("text", ""));
                break;
            case "allchats":
                // The full Telegram chat list (only meant for the admin, with "closed": false)
                finishFragment();
                break;
            case "chats":
            default:
                if (isClosedMode()) {
                    presentFragment(new EliAmraChats());
                } else {
                    finishFragment();
                }
                break;
        }
    }
}
