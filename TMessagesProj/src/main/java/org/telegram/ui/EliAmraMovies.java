package org.telegram.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Eli Amra: movies & series search using Hebrew Wikipedia (free, commercial use allowed
 * with attribution, CC BY-SA). Shows info, a trailer link and where to watch legally.
 * Nothing is stored: every search and every opened title is fetched fresh,
 * so results never "expire" and no search history piles up anywhere.
 */
public class EliAmraMovies extends BaseFragment {

    private static final String API = "https://he.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&";
    private static final String USER_AGENT = "EliAmra-Android/1.0 (movie search)";

    private static final Pattern ENGLISH_NAME = Pattern.compile("באנגלית: ([^);:א-ת]+)");
    private static final Pattern YEAR = Pattern.compile("(19|20)\\d\\d");

    private static final ExecutorService net = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> images = new LruCache<>(40);

    private final JSONObject item; // null = search screen, otherwise details of this page

    private LinearLayout list;
    private TextView status;
    private EditText searchField;
    private int searchSeq;
    private Runnable pendingSearch;

    public EliAmraMovies() {
        this(null);
    }

    private EliAmraMovies(JSONObject item) {
        this.item = item;
    }

    // ---------- UI ----------

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(item == null ? "סרטים וסדרות" : item.optString("title"));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        if (item == null) {
            searchField = new EditText(context);
            searchField.setHint("חפשו סרט או סדרה…");
            searchField.setSingleLine(true);
            searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            searchField.setTextSize(17);
            searchField.setTextColor(textColor());
            searchField.setHintTextColor(grayColor());
            int p = AndroidUtilities.dp(14);
            searchField.setPadding(p, p, p, p);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(AndroidUtilities.dp(24));
            bg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
            searchField.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            int m = AndroidUtilities.dp(12);
            lp.setMargins(m, m, m, AndroidUtilities.dp(4));
            root.addView(searchField, lp);

            searchField.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    scheduleSearch(700);
                }
            });
            searchField.setOnEditorActionListener((v, actionId, event) -> {
                scheduleSearch(0);
                AndroidUtilities.hideKeyboard(searchField);
                return true;
            });
        }

        ScrollView scroll = new ScrollView(context);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(12);
        content.setPadding(pad, pad, pad, pad);

        status = new TextView(context);
        status.setTextColor(grayColor());
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16));
        content.addView(status);

        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list);

        TextView credit = new TextView(context);
        credit.setText("המידע והתמונות מויקיפדיה, האנציקלופדיה החופשית (CC BY-SA).");
        credit.setTextSize(11);
        credit.setTextColor(grayColor());
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, AndroidUtilities.dp(24), 0, AndroidUtilities.dp(8));
        content.addView(credit);

        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        fragmentView = root;

        if (item == null) {
            status.setText("כתבו שם של סרט או סדרה — בעברית או באנגלית");
        } else {
            loadDetails();
        }
        return fragmentView;
    }

    private int textColor() {
        return Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
    }

    private int grayColor() {
        return Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** True if a Wikipedia page is a film or a TV series (not an actor, episode, character...). */
    private static boolean isMovieOrSeries(JSONObject page) {
        String d = page.optString("description", "").trim();
        if (d.length() > 0) {
            return d.startsWith("סרט") // סרט
                    || d.startsWith("סדרת") // סדרת
                    || d.startsWith("סדרה") // סדרה
                    || d.startsWith("מיני-סדרה") // מיני-סדרה
                    || d.startsWith("תוכנית טלוויזיה"); // תוכנית טלוויזיה
        }
        String e = page.optString("extract", "");
        int cut = Math.min(e.length(), 200);
        e = e.substring(0, cut);
        return e.contains("הוא סרט") || e.contains("היא סדרת") || e.contains("היא סדרה");
    }

    private static String englishName(JSONObject page) {
        Matcher m = ENGLISH_NAME.matcher(page.optString("extract", ""));
        return m.find() ? m.group(1).trim() : null;
    }

    private static String yearOf(JSONObject page) {
        Matcher m = YEAR.matcher(page.optString("description", ""));
        return m.find() ? m.group() : "";
    }

    private static String thumbOf(JSONObject page) {
        JSONObject t = page.optJSONObject("thumbnail");
        return t == null ? null : t.optString("source", null);
    }

    // ---------- search ----------

    private void scheduleSearch(long delay) {
        if (pendingSearch != null) {
            AndroidUtilities.cancelRunOnUIThread(pendingSearch);
        }
        pendingSearch = () -> {
            pendingSearch = null;
            String q = searchField.getText().toString().trim();
            if (q.length() < 2) {
                searchSeq++;
                list.removeAllViews();
                status.setText("כתבו שם של סרט או סדרה — בעברית או באנגלית");
            } else {
                search(q);
            }
        };
        AndroidUtilities.runOnUIThread(pendingSearch, delay);
    }

    private void search(String q) {
        int seq = ++searchSeq;
        status.setText("מחפש…");
        fetch("generator=search&gsrnamespace=0&gsrlimit=30&gsrsearch=" + enc(q)
                + "&prop=description%7Cpageimages%7Cextracts&exintro=1&explaintext=1&exsentences=1&exlimit=max&piprop=thumbnail&pithumbsize=200",
                json -> showResults(seq, json, q));
    }

    private void showResults(int seq, JSONObject json, String query) {
        if (seq != searchSeq || list == null) {
            return; // an older search; a newer one is already running
        }
        list.removeAllViews();
        if (json == null) {
            status.setText("אין חיבור. נסו שוב.");
            return;
        }
        JSONObject q = json.optJSONObject("query");
        JSONArray pages = q == null ? null : q.optJSONArray("pages");
        ArrayList<JSONObject> found = new ArrayList<>();
        if (pages != null) {
            for (int i = 0; i < pages.length(); i++) {
                JSONObject p = pages.optJSONObject(i);
                if (p != null && isMovieOrSeries(p)) {
                    found.add(p);
                }
            }
        }
        Collections.sort(found, (a, b) -> Integer.compare(a.optInt("index"), b.optInt("index")));
        for (JSONObject p : found) {
            list.addView(createRow(p));
        }
        status.setText(found.isEmpty() ? "לא נמצאו סרטים או סדרות" : "תוצאות עבור: " + query);
    }

    private View createRow(JSONObject p) {
        Context context = list.getContext();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = AndroidUtilities.dp(6);
        row.setPadding(pad, pad, pad, pad);
        row.setBackground(Theme.getSelectorDrawable(false));

        ImageView poster = new ImageView(context);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        row.addView(poster, new LinearLayout.LayoutParams(AndroidUtilities.dp(60), AndroidUtilities.dp(90)));
        loadImage(thumbOf(p), poster);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12), 0);

        TextView title = new TextView(context);
        title.setText(p.optString("title"));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(textColor());
        texts.addView(title);

        String desc = p.optString("description", "");
        if (desc.length() > 0) {
            TextView subtitle = new TextView(context);
            subtitle.setText(desc);
            subtitle.setTextSize(14);
            subtitle.setTextColor(grayColor());
            texts.addView(subtitle);
        }

        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(v -> presentFragment(new EliAmraMovies(p)));
        return row;
    }

    // ---------- details ----------

    private void loadDetails() {
        status.setText("טוען…");
        fetch("redirects=1&titles=" + enc(item.optString("title"))
                + "&prop=description%7Cpageimages%7Cextracts&exintro=1&explaintext=1&piprop=thumbnail&pithumbsize=800",
                json -> {
                    if (list == null) {
                        return;
                    }
                    JSONObject q = json == null ? null : json.optJSONObject("query");
                    JSONArray pages = q == null ? null : q.optJSONArray("pages");
                    JSONObject page = pages == null || pages.length() == 0 ? null : pages.optJSONObject(0);
                    if (page == null) {
                        status.setText("אין חיבור. נסו שוב.");
                        return;
                    }
                    status.setText("");
                    showDetails(page);
                });
    }

    private void showDetails(JSONObject page) {
        Context context = list.getContext();
        list.removeAllViews();

        String img = thumbOf(page);
        if (img != null) {
            ImageView picture = new ImageView(context);
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            picture.setAdjustViewBounds(true);
            list.addView(picture, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(260)));
            loadImage(img, picture);
        }

        String title = page.optString("title");
        addText(title, 22, textColor(), true);
        String desc = page.optString("description", "");
        if (desc.length() > 0) {
            addText(desc, 14, grayColor(), false);
        }
        String extract = page.optString("extract", "");
        if (extract.length() > 0) {
            addText(extract, 16, textColor(), false);
        }

        String english = englishName(page);
        String name = english != null ? english : title;
        String year = yearOf(page);

        addButton("▶ טריילר", 0xFFE53935,
                "https://www.youtube.com/results?search_query=" + enc(name + " " + year + " trailer"));

        // Where to watch: list comes from the admin file (eliamra-home.json, "watch"), built-in default otherwise.
        addText("איפה לצפות", 18, textColor(), true);
        JSONArray watch = EliAmraHome.currentConfig().optJSONArray("watch");
        if (watch == null) {
            try {
                watch = new JSONArray(DEFAULT_WATCH);
            } catch (Throwable e) {
                watch = new JSONArray();
            }
        }
        for (int i = 0; i < watch.length(); i++) {
            JSONObject w = watch.optJSONObject(i);
            if (w == null || w.optBoolean("hidden", false)) {
                continue;
            }
            String label = w.optString("title", "");
            int color = parseColor(w.optString("color", ""), 0xFF1E88E5);
            String tg = w.optString("telegram", "").trim();
            if (tg.startsWith("@")) {
                tg = tg.substring(1);
            }
            if (tg.length() > 0) {
                String text = fill(w.optString("text", ""), title, name, year);
                String user = tg;
                addAction(label, color, () -> openTelegram(user, text));
            } else {
                String url = fill(w.optString("url", ""), title, name, year, true);
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    addButton(label, color, url);
                }
            }
        }

        addButton("לקרוא עוד בויקיפדיה", 0xFF757575,
                "https://he.m.wikipedia.org/wiki/" + enc(title.replace(' ', '_')).replace("+", "%20"));
    }

    private void addText(String text, int size, int color, boolean bold) {
        TextView t = new TextView(list.getContext());
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        t.setPadding(0, AndroidUtilities.dp(bold ? 12 : 8), 0, 0);
        list.addView(t);
    }

    /** Built-in "where to watch" list, used until the admin file has a "watch" list. Legal sources only. */
    private static final String DEFAULT_WATCH = "["
            + "{\"title\":\"🆓 כאן BOX (חינם)\",\"color\":\"#0091EA\",\"url\":\"https://www.google.com/search?q={q}+site:kan.org.il\"},"
            + "{\"title\":\"🆓 mako (חינם)\",\"color\":\"#7B1FA2\",\"url\":\"https://www.google.com/search?q={q}+site:mako.co.il\"},"
            + "{\"title\":\"🆓 13+ (חינם)\",\"color\":\"#00897B\",\"url\":\"https://www.google.com/search?q={q}+site:13tv.co.il\"},"
            + "{\"title\":\"יוטיוב\",\"color\":\"#E53935\",\"url\":\"https://www.youtube.com/results?search_query={en}+full+movie\"},"
            + "{\"title\":\"💳 נטפליקס, יס, הוט, דיסני+ ועוד\",\"color\":\"#1E88E5\",\"url\":\"https://www.justwatch.com/il/search?q={en}\"}"
            + "]";

    private static int parseColor(String s, int def) {
        try {
            return android.graphics.Color.parseColor(s);
        } catch (Throwable e) {
            return def;
        }
    }

    private static String fill(String template, String title, String english, String year) {
        return fill(template, title, english, year, false);
    }

    /** Replaces {q} (Hebrew name), {en} (English name) and {year} in an admin template. */
    private static String fill(String template, String title, String english, String year, boolean forUrl) {
        String he = title.replaceAll("\\s*\\([^)]*\\)\\s*$", "");
        String en = english == null ? he : english;
        return template
                .replace("{q}", forUrl ? enc(he) : he)
                .replace("{en}", forUrl ? enc(en) : en)
                .replace("{year}", year);
    }

    /** Opens a Telegram bot/channel (added by the admin) and optionally sends it the search text. */
    private void openTelegram(String username, String text) {
        getMessagesController().getUserNameResolver().resolve(username, peerId -> {
            if (peerId == null || peerId == Long.MAX_VALUE || peerId == 0 || getParentLayout() == null) {
                return;
            }
            presentFragment(ChatActivity.of(peerId));
            if (!TextUtils.isEmpty(text)) {
                org.telegram.messenger.SendMessagesHelper.getInstance(currentAccount)
                        .sendMessage(org.telegram.messenger.SendMessagesHelper.SendMessageParams.of(text, peerId));
            }
        });
    }

    private void addButton(String text, int color, String url) {
        addAction(text, color, () -> {
            if (getParentActivity() != null) {
                Browser.openUrl(getParentActivity(), url);
            }
        });
    }

    private void addAction(String text, int color, Runnable action) {
        TextView b = new TextView(list.getContext());
        b.setText(text);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(0xFFFFFFFF);
        b.setGravity(Gravity.CENTER);
        int p = AndroidUtilities.dp(12);
        b.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(12));
        bg.setColor(color);
        b.setBackground(bg);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = AndroidUtilities.dp(12);
        list.addView(b, lp);
    }

    // ---------- network ----------

    private interface JsonCallback {
        void run(JSONObject json);
    }

    /** Fetches fresh every time (no history, nothing stored). Callback runs on the UI thread. */
    private static void fetch(String query, JsonCallback callback) {
        String url = API + query;
        net.execute(() -> {
            JSONObject result = null;
            try {
                result = new JSONObject(new String(download(url), "UTF-8"));
            } catch (Throwable e) {
                FileLog.e(e);
            }
            JSONObject r = result;
            AndroidUtilities.runOnUIThread(() -> callback.run(r));
        });
    }

    private static byte[] download(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Api-User-Agent", USER_AGENT);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            in.close();
            return out.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static void loadImage(String url, ImageView view) {
        if (TextUtils.isEmpty(url)) {
            return;
        }
        view.setTag(url);
        Bitmap cached = images.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        net.execute(() -> {
            try {
                byte[] data = download(url);
                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bmp == null) {
                    return;
                }
                AndroidUtilities.runOnUIThread(() -> {
                    images.put(url, bmp);
                    if (url.equals(view.getTag())) {
                        view.setImageBitmap(bmp);
                    }
                });
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }
}
