package io.github.mooseontehloose.mediastudio;

import android.app.AlertDialog;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Models tab: every model in the server's catalogue with its live state. Administrators can deploy a model on a
 * card (or in a two-GPU mode), remove it, read its engine log and clear a download-integrity block; users see the state.
 * A model takes a whole card; the LLMs and Media Studio never share cards (CARD-SWITCHING.md), and the server refuses
 * a card that is in use.
 */
final class ModelsPanel {
    private final MainActivity a;
    private final ScrollView scroll;
    private final LinearLayout list;
    private final TextView cardsLine;
    private final Map<String, Row> rows = new HashMap<>();

    private static final class Row {
        TextView state;
        ProgressBar bar;
        LinearLayout buttons;
        String shown;     // what the buttons were built for, to rebuild only on change
    }

    ModelsPanel(MainActivity a) {
        this.a = a;
        int p = Ui.dp(a, 16);
        LinearLayout col = Ui.column(a);
        col.setPadding(p, 0, p, p);
        cardsLine = Ui.note(a, "");
        col.addView(cardsLine, Ui.mt(a, 8));
        list = Ui.column(a);
        col.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll = new ScrollView(a);
        scroll.addView(col);
    }

    View view() {
        return scroll;
    }

    static String stage(JSONObject d) {
        String s = d.optString("state");
        JSONObject dl = d.optJSONObject("dl");
        switch (s) {
            case "downloading":
                if (dl != null) {
                    String t = String.format(Locale.ROOT, "downloading %.0f%% (%.1f of %.1f GB", dl.optDouble("fraction") * 100, dl.optDouble("done_gb"), dl.optDouble("total_gb"));
                    if (dl.has("eta_s")) t += ", about " + Ui.duration(dl.optDouble("eta_s")) + " left";
                    return t + ")";
                }
                return "downloading" + (d.optString("detail").isEmpty() ? "" : " (" + d.optString("detail") + ")");
            case "loading":
                return "loading onto the card";
            case "warming":
                return "warming up (ready for use)";
            case "pending":
                return "waiting to start" + (d.optString("detail").isEmpty() ? "" : " (" + d.optString("detail") + ")");
            default:
                return s + (d.optString("detail").isEmpty() ? "" : ": " + d.optString("detail"));
        }
    }

    void onCatalogue() {
        list.removeAllViews();
        rows.clear();
        String[][] groups = {{"image", "Image models"}, {"video", "Video models"}, {"audio", "Audio models"}};
        for (String[] g : groups) {
            boolean any = false;
            for (int i = 0; i < a.catalogue.length(); i++) {
                JSONObject m = a.catalogue.optJSONObject(i);
                if (!g[0].equals(m.optString("kind", "image"))) continue;
                if (!any) {
                    list.addView(Ui.header(a, g[1]));
                    any = true;
                }
                list.addView(card(m));
            }
        }
    }

    private View card(JSONObject m) {
        LinearLayout c = Ui.column(a);
        int p = Ui.dp(a, 4);
        c.setPadding(0, p * 3, 0, p * 2);
        TextView name = new TextView(a);
        name.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
        name.setText(m.optString("name"));
        c.addView(name);

        List<String> facts = new ArrayList<>();
        if (m.optBoolean("cpu")) facts.add("CPU only");
        else if (m.optBoolean("whole_card")) facts.add("whole card");
        else if (m.has("vram_gb") && !m.isNull("vram_gb")) facts.add(m.optString("vram_gb") + " GB VRAM");
        if (m.has("disk_gb")) facts.add(m.optString("disk_gb") + " GB download");
        if (m.optBoolean("gated")) facts.add("gated (needs a Hugging Face token)");
        if (m.optBoolean("image_input")) facts.add("edits pictures");
        if (!"safetensors".equals(m.optString("weights", "safetensors"))) facts.add("pickle weights");
        if (m.has("license")) facts.add(m.optString("license"));
        c.addView(Ui.note(a, String.join(" · ", facts)));
        String summary = m.optString("summary");
        if (!summary.isEmpty()) {
            TextView s = Ui.note(a, summary);
            s.setMaxLines(3);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setOnClickListener(v -> s.setMaxLines(s.getMaxLines() == 3 ? 50 : 3));
            c.addView(s);
        }

        Row r = new Row();
        r.state = new TextView(a);
        c.addView(r.state, Ui.mt(a, 4));
        r.bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        r.bar.setMax(1000);
        r.bar.setVisibility(View.GONE);
        c.addView(r.bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        r.buttons = Ui.row(a);
        c.addView(r.buttons);
        rows.put(m.optString("id"), r);
        update(m, null);
        return c;
    }

    void onDeployments() {
        if (!a.loaded) return;
        StringBuilder cards = new StringBuilder();
        for (int g = 0; g < a.gpus; g++) {
            String who = "free";
            for (int i = 0; i < a.deployments.length(); i++) {
                JSONObject d = a.deployments.optJSONObject(i);
                JSONArray cs = d.optJSONArray("cards");
                for (int k = 0; cs != null && k < cs.length(); k++) if (cs.optInt(k) == g) who = d.optString("name");
            }
            cards.append(g == 0 ? "" : "\n").append("Card ").append(g).append(": ").append(who);
        }
        cardsLine.setText(cards + (Api.get(a).isAdmin() ? "\nCards used by the Launchpad LLMs show as free here; the server refuses them when you deploy." : ""));
        for (int i = 0; i < a.catalogue.length(); i++) {
            JSONObject m = a.catalogue.optJSONObject(i);
            update(m, Api.find(a.deployments, "id", m.optString("id")));
        }
    }

    private void update(JSONObject m, JSONObject d) {
        Row r = rows.get(m.optString("id"));
        if (r == null) return;
        boolean admin = Api.get(a).isAdmin();
        JSONObject block = m.optJSONObject("blocked");
        String key;
        if (d == null) {
            r.state.setText(block != null ? "Blocked: " + block.optString("reason") : "Not deployed");
            r.bar.setVisibility(View.GONE);
            key = block != null ? "blocked" : "none";
        } else {
            JSONArray cs = d.optJSONArray("cards");
            String where = m.optBoolean("cpu") ? "CPU" : cs == null || cs.length() == 0 ? "" : (cs.length() == 1 ? "card " + cs.optInt(0) : "cards " + cs.toString().replaceAll("[\\[\\]]", "").replace(",", "+"));
            String state = d.optString("state");
            r.state.setText(("ready".equals(state) ? "Ready" : stage(d).substring(0, 1).toUpperCase(Locale.ROOT) + stage(d).substring(1))
                    + (where.isEmpty() ? "" : " · " + where) + (d.optInt("restarts") > 0 ? " · " + d.optInt("restarts") + " restarts" : ""));
            if ("downloading".equals(state) && !d.isNull("progress")) {
                r.bar.setVisibility(View.VISIBLE);
                r.bar.setProgress((int) (d.optDouble("progress") * 1000));
            } else {
                r.bar.setVisibility(View.GONE);
            }
            key = "deployed";
        }
        if (!admin || key.equals(r.shown)) return;
        r.shown = key;
        r.buttons.removeAllViews();
        String id = m.optString("id");
        if ("deployed".equals(key)) {
            r.buttons.addView(small("Remove", v -> new AlertDialog.Builder(a).setTitle("Remove " + m.optString("name") + "?")
                    .setMessage("Stops the engine and frees the card. The downloaded files stay on the node, so the next start is quicker.")
                    .setPositiveButton("Remove", (dl, w) -> Bg.run(a, () -> Api.get(a).delete("/api/deployments/" + id), x -> a.refreshDeployments()))
                    .setNegativeButton("Cancel", null).show()));
            r.buttons.addView(small("Logs", v -> a.startActivity(new Intent(a, LogActivity.class).putExtra("id", id).putExtra("name", m.optString("name")))));
        } else if ("blocked".equals(key)) {
            r.buttons.addView(small("Clear block…", v -> new AlertDialog.Builder(a).setTitle("Clear the block?")
                    .setMessage("Only after checking the files on the node and removing the .quarantined mark there; otherwise the downloader still refuses the model.")
                    .setPositiveButton("Clear", (dl, w) -> Bg.run(a, () -> Api.get(a).delete("/api/models/" + id + "/block"), x -> Bg.run(a,
                            () -> Api.get(a).getJson("/api/catalogue"), c -> {
                                a.catalogue = c.optJSONArray("models");
                                onCatalogue();
                                onDeployments();
                            })))
                    .setNegativeButton("Cancel", null).show()));
        } else {
            r.buttons.addView(small("Deploy…", v -> deploy(m)));
        }
    }

    private Button small(String text, View.OnClickListener l) {
        Button b = new Button(a, null, 0, android.R.style.Widget_DeviceDefault_Button_Borderless);
        b.setText(text);
        b.setOnClickListener(l);
        return b;
    }

    /** Choose a card (one-card start) or a multi-GPU mode from the recipe, as the web UI does. */
    private void deploy(JSONObject m) {
        String id = m.optString("id");
        List<String> labels = new ArrayList<>();
        List<Object[]> choices = new ArrayList<>();      // {card or null, mode or null}
        JSONArray modes = m.optJSONArray("modes");
        String required = m.optString("requires_mode", "");
        if (m.optBoolean("cpu")) {
            labels.add("CPU (no GPU card)");
            choices.add(new Object[]{null, null});
        } else if (required.isEmpty()) {
            for (int g = 0; g < a.gpus; g++) {
                labels.add("Card " + g);
                choices.add(new Object[]{g, null});
            }
        }
        for (int i = 0; modes != null && i < modes.length(); i++) {
            JSONObject md = modes.optJSONObject(i);
            if (!required.isEmpty() && !required.equals(md.optString("id"))) continue;
            boolean fits = md.optInt("gpus", 1) <= a.gpus;
            labels.add(md.optString("label", md.optString("id")) + (fits ? "" : " (needs " + md.optInt("gpus") + " GPUs)"));
            choices.add(new Object[]{0, fits ? md.optString("id") : "!"});
        }
        if (choices.isEmpty()) {
            a.showError(new Exception("no way to deploy this model on this node"));
            return;
        }
        String note = (m.optBoolean("gated") ? "Gated: uses the newest Hugging Face token from Settings (the account must have accepted the licence).\n" : "")
                + "The first start downloads and checksums the files (minutes to tens of minutes). The LLMs must not be using the card.";
        LinearLayout box = Ui.column(a);
        int p = Ui.dp(a, 24);
        box.setPadding(p, p / 2, p, 0);
        box.addView(Ui.note(a, note));
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Deploy " + m.optString("name")).setView(box)
                .setNegativeButton("Cancel", null).create();
        for (int i = 0; i < labels.size(); i++) {
            Object[] c = choices.get(i);
            Button b = Ui.button(a, labels.get(i), v -> {
                dialog.dismiss();
                Bg.run(a, () -> Api.get(a).postJson("/api/deployments", Api.obj("model", id, "card", c[0], "mode", c[1])), x -> {
                    android.widget.Toast.makeText(a, "Deploying " + m.optString("name") + "…", android.widget.Toast.LENGTH_SHORT).show();
                    a.refreshDeployments();
                });
            });
            b.setEnabled(!"!".equals(c[1]));
            box.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        dialog.show();
    }
}
