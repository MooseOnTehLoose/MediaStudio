package io.github.mooseontehloose.mediastudio;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Three tabs, like the web UI: Create (image, video, audio), Results (the job history) and Models (what is deployed,
 * and for administrators: deploy, remove, logs). The deployment list is refreshed every few seconds while the app is in
 * front, so the Create tab only offers models that are ready.
 */
public class MainActivity extends Base {
    static final int PICK_IMAGE = 1, PICK_AUDIO = 2;
    private static final long POLL_MS = 4000, TOUCH_MS = 5 * 60_000;

    /** A picture chosen as input from a result (JobActivity "Edit this picture"), picked up on resume. */
    static JSONObject pendingInput;
    private static boolean autoChecked;

    // Server state shared by the panels.
    JSONArray catalogue = new JSONArray(), sizes = new JSONArray(), deployments = new JSONArray(), jobs = new JSONArray();
    JSONObject settings = new JSONObject();
    int gpus = 2;
    boolean loaded;

    private GeneratePanel create;
    private JobsPanel results;
    private ModelsPanel models;
    private final View[] pages = new View[3];
    private final Button[] tabs = new Button[3];
    private int tab;
    private TextView who;
    private boolean resumed, polling;
    private long lastTouch;
    private Uri sharedImage;
    private UpdateCheck updates;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Api.get(this).hasSession()) {
            toLogin();
            return;
        }
        create = new GeneratePanel(this);
        results = new JobsPanel(this);
        models = new ModelsPanel(this);

        LinearLayout root = Ui.column(this);
        root.setFitsSystemWindows(true);

        LinearLayout top = Ui.row(this);
        int p = Ui.dp(this, 12);
        top.setPadding(p, p / 2, p / 2, 0);
        who = new TextView(this);
        who.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small);
        top.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button out = new Button(this, null, 0, android.R.style.Widget_DeviceDefault_Button_Borderless);
        out.setText("Sign out");
        out.setOnClickListener(v -> Bg.run(this, () -> {
            Api.get(this).logout();
            return true;
        }, x -> toLogin()));
        top.addView(out);
        Button more = new Button(this, null, 0, android.R.style.Widget_DeviceDefault_Button_Borderless);
        more.setText("⋮");
        more.setContentDescription("More options");
        more.setOnClickListener(this::showMenu);
        top.addView(more, new LinearLayout.LayoutParams(Ui.dp(this, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(top);

        FrameLayout content = new FrameLayout(this);
        pages[0] = create.view();
        pages[1] = results.view();
        pages[2] = models.view();
        for (View v : pages) content.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bar = Ui.row(this);
        bar.setGravity(Gravity.CENTER);
        String[] names = {"Create", "Results", "Models"};
        for (int i = 0; i < 3; i++) {
            final int n = i;
            tabs[i] = new Button(this, null, 0, R.style.TabButton);
            tabs[i].setText(names[i]);
            tabs[i].setOnClickListener(v -> showTab(n));
            bar.addView(tabs[i], new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1));
        }
        root.addView(bar);
        setContentView(root);

        tab = b != null ? b.getInt("tab", 0) : 0;
        showTab(tab);
        handleShare(getIntent());
        updates = new UpdateCheck(this);
        if (!autoChecked) {            // once per app start; checkIfDue itself waits a day between checks
            autoChecked = true;
            updates.checkIfDue();
        }
    }

    private void showMenu(View anchor) {
        android.widget.PopupMenu m = new android.widget.PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Check for updates");
        m.getMenu().add(0, 2, 1, "Check for updates daily").setCheckable(true).setChecked(updates.automatic());
        m.getMenu().add(0, 3, 2, "Media Studio " + updates.currentVersion).setEnabled(false);
        m.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) updates.checkNow();
            else if (item.getItemId() == 2) updates.setAutomatic(!updates.automatic());
            return true;
        });
        m.show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleShare(i);
    }

    private void handleShare(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction())) {
            Uri u = android.os.Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class) : legacyStream(i);
            if (u != null) {
                sharedImage = u;
                showTab(0);
                if (loaded) deliverShare();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static Uri legacyStream(Intent i) {
        return i.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    private void deliverShare() {
        if (sharedImage != null) {
            create.useSharedImage(sharedImage);
            sharedImage = null;
        }
    }

    void showTab(int n) {
        tab = n;
        for (int i = 0; i < 3; i++) {
            pages[i].setVisibility(i == n ? View.VISIBLE : View.GONE);
            tabs[i].setTypeface(null, i == n ? Typeface.BOLD : Typeface.NORMAL);
            tabs[i].setAlpha(i == n ? 1f : 0.6f);
        }
        if (n == 1 && loaded) refreshJobs();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!Api.get(this).hasSession()) {
            toLogin();
            return;
        }
        if (!loaded) loadAll();
        else {
            if (pendingInput != null) {
                create.setInput(pendingInput);
                pendingInput = null;
                showTab(0);
            }
            refreshJobs();
        }
        startPolling();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
    }

    /** Who am I, the catalogue (limits per model) and the settings a user may see; then the live state. */
    private void loadAll() {
        Bg.run(this, () -> {
            Api api = Api.get(this);
            JSONObject me = api.me();
            JSONObject cat = api.getJson("/api/catalogue");
            JSONObject st = api.getJson("/api/settings");
            JSONObject dep = api.getJson("/api/deployments");
            JSONObject js = api.getJson("/api/jobs");
            return new JSONObject[]{me, cat, st, dep, js};
        }, r -> {
            Api api = Api.get(this);
            who.setText(api.user + (api.isAdmin() ? " · administrator" : "") + "\n" + api.server().replaceFirst("^https?://", ""));
            catalogue = r[1].optJSONArray("models");
            if (catalogue == null) catalogue = new JSONArray();
            sizes = r[1].optJSONArray("sizes");
            if (sizes == null) sizes = new JSONArray();
            gpus = r[1].optInt("gpus", 2);
            settings = r[2].optJSONObject("settings");
            if (settings == null) settings = new JSONObject();
            deployments = r[3].optJSONArray("deployments");
            jobs = r[4].optJSONArray("jobs");
            loaded = true;
            models.onCatalogue();
            onDeployments();
            results.onJobs();
            if (pendingInput != null) {
                create.setInput(pendingInput);
                pendingInput = null;
            }
            deliverShare();
        });
    }

    private void startPolling() {
        if (polling) return;
        polling = true;
        Bg.main().postDelayed(this::poll, POLL_MS);
    }

    private void poll() {
        if (!resumed || isFinishing()) {
            polling = false;
            return;
        }
        if (loaded) {
            refreshDeployments();
            if (tab == 1) refreshJobs();
            if (System.currentTimeMillis() - lastTouch > TOUCH_MS) {
                lastTouch = System.currentTimeMillis();
                // Keep the session alive while the app is open, as the web UI does on activity.
                Bg.run(this, () -> Api.get(this).postJson("/api/session/touch", new JSONObject()), x -> {
                });
            }
        }
        Bg.main().postDelayed(this::poll, POLL_MS);
    }

    void refreshDeployments() {
        Bg.run(this, () -> Api.get(this).getJson("/api/deployments"), r -> {
            deployments = r.optJSONArray("deployments");
            onDeployments();
        });
    }

    void refreshJobs() {
        Bg.run(this, () -> Api.get(this).getJson("/api/jobs"), r -> {
            jobs = r.optJSONArray("jobs");
            results.onJobs();
        });
    }

    private void onDeployments() {
        if (deployments == null) deployments = new JSONArray();
        create.onDeployments();
        models.onDeployments();
    }

    JSONObject model(String id) {
        return Api.find(catalogue, "id", id);
    }

    void openJob(String id) {
        startActivity(new Intent(this, JobActivity.class).putExtra("id", id));
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == PICK_IMAGE) create.useSharedImage(data.getData());
        else if (req == PICK_AUDIO) create.uploadClip(data.getData());
    }
}
