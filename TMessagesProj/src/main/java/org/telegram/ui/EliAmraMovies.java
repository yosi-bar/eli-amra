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
import android.widget.FrameLayout;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Eli Amra: movies & series search using TMDB (info + where to watch legally).
 * Nothing is stored: every search and every opened title is fetched fresh,
 * so results never "expire" and no search history piles up anywhere.
 */
public class EliAmraMovies extends BaseFragment {

    /** Filled in by the GitHub build from the TMDB_API_KEY secret. */
    public static final String TMDB_KEY = "";

    private static final String API = "https://api.themoviedb.org/3/";
    private static final String IMG = "https://image.tmdb.org/t/p/";
    private static final String LANG = "he-IL";
    private static final String REGION = "IL";

    private static final ExecutorService net = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> images = new LruCache<>(40);

    private final JSONObject item; // null = search screen, otherwise details of this title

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
        actionBar.setTitle(item == null ? "סרטים וסדרות" : titleOf(item));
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
                    scheduleSearch(600);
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
        credit.setText("מידע באדיבות TMDB. מידע על צפייה באדיבות JustWatch.\n"
                + "This product uses the TMDB API but is not endorsed or certified by TMDB.");
        credit.setTextSize(11);
        credit.setTextColor(grayColor());
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, AndroidUtilities.dp(24), 0, AndroidUtilities.dp(8));
        content.addView(credit);

        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        fragmentView = root;

        if (TextUtils.isEmpty(TMDB_KEY)) {
            status.setText("חיפוש הסרטים עדיין לא הופעל (חסר מפתח TMDB).");
        } else if (item == null) {
            status.setText("כתבו שם של סרט או סדרה");
            loadTrending();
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

    private static String titleOf(JSONObject o) {
        String t = o.optString("title", "");
        if (TextUtils.isEmpty(t)) {
            t = o.optString("name", "");
        }
        return t;
    }

    private static String typeOf(JSONObject o) {
        String t = o.optString("media_type", "");
        if (TextUtils.isEmpty(t)) {
            t = o.has("first_air_date") || o.has("name") ? "tv" : "movie";
        }
        return t;
    }

    private static String yearOf(JSONObject o) {
        String d = o.optString("release_date", o.optString("first_air_date", ""));
        return d.length() >= 4 ? d.substring(0, 4) : "";
    }

    // ---------- search ----------

    private void scheduleSearch(long delay) {
        if (pendingSearch != null) {
            AndroidUtilities.cancelRunOnUIThread(pendingSearch);
        }
        pendingSearch = () -> {
            pendingSearch = null;
            String q = searchField.getText().toString().trim();
            if (q.length() == 0) {
                loadTrending();
            } else {
                search(q);
            }
        };
        AndroidUtilities.runOnUIThread(pendingSearch, delay);
    }

    private void loadTrending() {
        if (TextUtils.isEmpty(TMDB_KEY)) {
            return;
        }
        int seq = ++searchSeq;
        status.setText("פופולרי השבוע");
        fetch("trending/all/week?", json -> showResults(seq, json, null));
    }

    private void search(String q) {
        if (TextUtils.isEmpty(TMDB_KEY)) {
            return;
        }
        int seq = ++searchSeq;
        status.setText("מחפש…");
        String enc;
        try {
            enc = URLEncoder.encode(q, "UTF-8");
        } catch (Exception e) {
            enc = q;
        }
        fetch("search/multi?include_adult=false&query=" + enc + "&", json -> showResults(seq, json, q));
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
        JSONArray results = json.optJSONArray("results");
        int shown = 0;
        if (results != null) {
            for (int i = 0; i < results.length(); i++) {
                JSONObject o = results.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String type = typeOf(o);
                if (!"movie".equals(type) && !"tv".equals(type)) {
                    continue;
                }
                list.addView(createRow(o));
                shown++;
            }
        }
        if (shown == 0) {
            status.setText(query == null ? "" : "לא נמצאו תוצאות");
        } else if (query != null) {
            status.setText("תוצאות עבור: " + query);
        }
    }

    private View createRow(JSONObject o) {
        Context context = list.getContext();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = AndroidUtilities.dp(6);
        row.setPadding(p, p, p, p);
        row.setBackground(Theme.getSelectorDrawable(false));

        ImageView poster = new ImageView(context);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        row.addView(poster, new LinearLayout.LayoutParams(AndroidUtilities.dp(60), AndroidUtilities.dp(90)));
        loadImage(o.optString("poster_path", ""), "w185", poster);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12), 0);

        TextView title = new TextView(context);
        title.setText(titleOf(o));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(textColor());
        texts.addView(title);

        StringBuilder sub = new StringBuilder("tv".equals(typeOf(o)) ? "סדרה" : "סרט");
        String year = yearOf(o);
        if (year.length() > 0) {
            sub.append(" · ").append(year);
        }
        double vote = o.optDouble("vote_average", 0);
        if (vote > 0) {
            sub.append(" · ⭐ ").append(String.format(java.util.Locale.US, "%.1f", vote));
        }
        TextView subtitle = new TextView(context);
        subtitle.setText(sub);
        subtitle.setTextSize(14);
        subtitle.setTextColor(grayColor());
        texts.addView(subtitle);

        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(v -> presentFragment(new EliAmraMovies(o)));
        return row;
    }

    // ---------- details ----------

    private void loadDetails() {
        status.setText("טוען…");
        String type = typeOf(item);
        fetch(type + "/" + item.optLong("id") + "?append_to_response=watch%2Fproviders%2Cvideos%2Ccredits&", json -> {
            if (list == null) {
                return;
            }
            if (json == null) {
                status.setText("אין חיבור. נסו שוב.");
                return;
            }
            status.setText("");
            showDetails(json, type);
        });
    }

    private void showDetails(JSONObject d, String type) {
        Context context = list.getContext();
        list.removeAllViews();

        ImageView backdrop = new ImageView(context);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        list.addView(backdrop, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(200)));
        String img = d.optString("backdrop_path", "");
        loadImage(TextUtils.isEmpty(img) || "null".equals(img) ? d.optString("poster_path", "") : img, "w780", backdrop);

        TextView title = new TextView(context);
        title.setText(titleOf(d));
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(textColor());
        title.setPadding(0, AndroidUtilities.dp(12), 0, 0);
        list.addView(title);

        StringBuilder info = new StringBuilder("tv".equals(type) ? "סדרה" : "סרט");
        String year = yearOf(d);
        if (year.length() > 0) {
            info.append(" · ").append(year);
        }
        double vote = d.optDouble("vote_average", 0);
        if (vote > 0) {
            info.append(" · ⭐ ").append(String.format(java.util.Locale.US, "%.1f", vote));
        }
        if ("tv".equals(type) && d.optInt("number_of_seasons") > 0) {
            info.append(" · ").append(d.optInt("number_of_seasons")).append(" עונות");
        } else if (d.optInt("runtime") > 0) {
            info.append(" · ").append(d.optInt("runtime")).append(" דקות");
        }
        JSONArray genres = d.optJSONArray("genres");
        if (genres != null && genres.length() > 0) {
            StringBuilder g = new StringBuilder();
            for (int i = 0; i < genres.length() && i < 3; i++) {
                if (i > 0) {
                    g.append(", ");
                }
                g.append(genres.optJSONObject(i).optString("name"));
            }
            info.append("\n").append(g);
        }
        addText(info.toString(), 14, grayColor(), false);

        String overview = d.optString("overview", "");
        if (!TextUtils.isEmpty(overview)) {
            addText(overview, 16, textColor(), false);
        }

        JSONObject credits = d.optJSONObject("credits");
        JSONArray cast = credits == null ? null : credits.optJSONArray("cast");
        if (cast != null && cast.length() > 0) {
            StringBuilder c = new StringBuilder("שחקנים: ");
            for (int i = 0; i < cast.length() && i < 5; i++) {
                if (i > 0) {
                    c.append(", ");
                }
                c.append(cast.optJSONObject(i).optString("name"));
            }
            addText(c.toString(), 14, grayColor(), false);
        }

        // Where to watch legally in Israel (data by JustWatch)
        addText("איפה לצפות בישראל", 18, textColor(), true);
        JSONObject providers = d.optJSONObject("watch/providers");
        JSONObject il = providers == null ? null : providers.optJSONObject("results");
        il = il == null ? null : il.optJSONObject(REGION);
        boolean any = false;
        if (il != null) {
            any |= addProviders(il.optJSONArray("flatrate"), "במנוי");
            any |= addProviders(il.optJSONArray("free"), "חינם");
            any |= addProviders(il.optJSONArray("ads"), "חינם עם פרסומות");
            any |= addProviders(il.optJSONArray("rent"), "להשכרה");
            any |= addProviders(il.optJSONArray("buy"), "לקנייה");
        }
        if (!any) {
            addText("לא נמצא שירות צפייה בישראל כרגע.", 14, grayColor(), false);
        }
        String link = il == null ? "" : il.optString("link", "");
        if (!TextUtils.isEmpty(link)) {
            addButton("כל אפשרויות הצפייה", 0xFF1E88E5, link);
        }

        // Trailer on YouTube
        JSONObject videos = d.optJSONObject("videos");
        JSONArray vids = videos == null ? null : videos.optJSONArray("results");
        String trailer = null;
        if (vids != null) {
            for (int i = 0; i < vids.length(); i++) {
                JSONObject v = vids.optJSONObject(i);
                if (v != null && "YouTube".equals(v.optString("site")) && "Trailer".equals(v.optString("type"))) {
                    trailer = "https://www.youtube.com/watch?v=" + v.optString("key");
                    break;
                }
            }
        }
        if (trailer == null) {
            String q = titleOf(d) + " " + yearOf(d) + " trailer";
            try {
                q = URLEncoder.encode(q, "UTF-8");
            } catch (Exception ignore) {
            }
            trailer = "https://www.youtube.com/results?search_query=" + q;
        }
        addButton("▶ טריילר", 0xFFE53935, trailer);
    }

    private boolean addProviders(JSONArray arr, String label) {
        if (arr == null || arr.length() == 0) {
            return false;
        }
        StringBuilder s = new StringBuilder(label).append(": ");
        for (int i = 0; i < arr.length(); i++) {
            if (i > 0) {
                s.append(", ");
            }
            s.append(arr.optJSONObject(i).optString("provider_name"));
        }
        addText(s.toString(), 15, textColor(), false);
        return true;
    }

    private void addText(String text, int size, int color, boolean bold) {
        TextView t = new TextView(list.getContext());
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        t.setPadding(0, AndroidUtilities.dp(bold ? 18 : 8), 0, 0);
        list.addView(t);
    }

    private void addButton(String text, int color, String url) {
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
        b.setOnClickListener(v -> {
            if (getParentActivity() != null) {
                Browser.openUrl(getParentActivity(), url);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = AndroidUtilities.dp(12);
        list.addView(b, lp);
    }

    // ---------- network ----------

    private interface JsonCallback {
        void run(JSONObject json);
    }

    /** Fetches fresh from TMDB every time (no history, nothing cached). Callback runs on the UI thread. */
    private static void fetch(String pathAndQuery, JsonCallback callback) {
        // Accepts either the short "API Key" or the long "API Read Access Token" from TMDB.
        boolean token = TMDB_KEY.length() > 40;
        String url = API + pathAndQuery + "language=" + LANG + "&region=" + REGION + (token ? "" : "&api_key=" + TMDB_KEY);
        net.execute(() -> {
            JSONObject result = null;
            try {
                result = new JSONObject(new String(download(url, token ? TMDB_KEY : null), "UTF-8"));
            } catch (Throwable e) {
                FileLog.e(e);
            }
            JSONObject r = result;
            AndroidUtilities.runOnUIThread(() -> callback.run(r));
        });
    }

    private static byte[] download(String url, String bearer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            if (bearer != null) {
                conn.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            conn.setRequestProperty("Accept", "application/json");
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

    private static void loadImage(String path, String size, ImageView view) {
        if (TextUtils.isEmpty(path) || "null".equals(path)) {
            return;
        }
        String url = IMG + size + path;
        view.setTag(url);
        Bitmap cached = images.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        net.execute(() -> {
            try {
                byte[] data = download(url, null);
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
