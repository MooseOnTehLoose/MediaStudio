package io.github.mooseontehloose.mediastudio;

import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The last lines of an engine's log (administrators): the downloader while it fetches, the engine after that. */
public class LogActivity extends Base {
    private TextView text;
    private ScrollView sv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = Ui.column(this);
        col.setFitsSystemWindows(true);
        LinearLayout top = Ui.row(this);
        int p0 = Ui.dp(this, 12);
        top.setPadding(p0, p0 / 2, p0, 0);
        TextView title = new TextView(this);
        title.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
        title.setText("Log: " + getIntent().getStringExtra("name"));
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        top.addView(Ui.button(this, "Refresh", v -> load()));
        col.addView(top);
        text = new TextView(this);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(11);
        text.setTextIsSelectable(true);
        int p = Ui.dp(this, 8);
        text.setPadding(p, p, p, p);
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.addView(text);
        sv = new ScrollView(this);
        sv.addView(h);
        col.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(col);
        load();
    }

    private void load() {
        text.setText("Loading…");
        String id = getIntent().getStringExtra("id");
        Bg.run(this, () -> Api.get(this).getText("/api/deployments/" + id + "/logs"), t -> {
            text.setText(t);
            sv.post(() -> sv.fullScroll(ScrollView.FOCUS_DOWN));
        }, e -> {
            text.setText(e.getMessage());
            showError(e);
        });
    }
}
