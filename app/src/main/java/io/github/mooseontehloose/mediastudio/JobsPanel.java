package io.github.mooseontehloose.mediastudio;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.format.DateUtils;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** The Results tab: the server's job history (newest first; admins see everyone's), with thumbnails for pictures. */
final class JobsPanel {
    private static final LruCache<String, Bitmap> THUMBS = new LruCache<>(48);

    private final MainActivity a;
    private final LinearLayout root;
    private final TextView empty;
    private final Adapter adapter = new Adapter();
    private final Set<String> loading = new HashSet<>(), failed = new HashSet<>();

    JobsPanel(MainActivity a) {
        this.a = a;
        root = Ui.column(a);
        empty = Ui.note(a, "No results yet. Results are kept in server memory (the newest " + 24 + " by default) and are lost when it restarts: save what you want to keep.");
        int p = Ui.dp(a, 16);
        empty.setPadding(p, p, p, p);
        root.addView(empty);
        ListView lv = new ListView(a);
        lv.setAdapter(adapter);
        lv.setOnItemClickListener((parent, v, pos, id) -> a.openJob(((JSONObject) adapter.getItem(pos)).optString("id")));
        root.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    View view() {
        return root;
    }

    void onJobs() {
        if (a.jobs == null) a.jobs = new JSONArray();
        int n = a.settings.optInt("image_history_size", 24);
        empty.setText(a.jobs.length() == 0
                ? "No results yet. Results are kept in server memory (the newest " + n + " jobs) and are lost when it restarts: save what you want to keep."
                : "Kept in server memory (the newest " + n + " jobs): save what you want to keep.");
        adapter.notifyDataSetChanged();
    }

    static String describe(JSONObject j) {
        String kind = j.optString("kind", "image"), state = j.optString("state");
        StringBuilder s = new StringBuilder();
        switch (state) {
            case "queued":
                s.append("Queued");
                break;
            case "running":
                s.append("Running");
                if (j.has("estimate_s")) s.append(" · about ").append(Ui.duration(j.optDouble("estimate_s")));
                break;
            case "done":
                s.append("Done");
                if (j.has("seconds")) s.append(" in ").append(Ui.duration(j.optDouble("seconds")));
                break;
            case "error":
                s.append("Failed: ").append(j.optString("error"));
                break;
            default:
                s.append(state);
        }
        if ("video".equals(kind)) s.append(" · ").append(Ui.size(j.optString("size"))).append(" · ").append(j.optString("clip_seconds")).append(" s");
        else if ("audio".equals(kind) && j.has("clip_seconds")) s.append(" · ").append(j.optString("clip_seconds")).append(" s");
        else if ("image".equals(kind)) s.append(" · ").append(Ui.size(j.optString("size")));
        return s.toString();
    }

    /** Decode with a sample size so the long side is at most about {@code max} pixels. */
    static Bitmap decode(byte[] b, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        return BitmapFactory.decodeByteArray(b, 0, b.length, o);
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return a.jobs == null ? 0 : a.jobs.length();
        }

        @Override
        public Object getItem(int i) {
            return a.jobs.optJSONObject(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View cv, ViewGroup parent) {
            Holder h;
            if (cv == null) {
                h = new Holder();
                LinearLayout row = Ui.row(a);
                int p = Ui.dp(a, 12);
                row.setPadding(p, p / 2, p, p / 2);
                h.thumb = new ImageView(a);
                h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                int t = Ui.dp(a, 64);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(t, t);
                tl.rightMargin = p;
                row.addView(h.thumb, tl);
                LinearLayout col = Ui.column(a);
                h.title = new TextView(a);
                h.title.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
                h.title.setSingleLine(true);
                h.prompt = new TextView(a);
                h.prompt.setMaxLines(2);
                h.prompt.setEllipsize(android.text.TextUtils.TruncateAt.END);
                h.state = Ui.note(a, "");
                col.addView(h.title);
                col.addView(h.prompt);
                col.addView(h.state);
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.setTag(h);
                cv = row;
            } else {
                h = (Holder) cv.getTag();
            }
            JSONObject j = a.jobs.optJSONObject(i);
            String id = j.optString("id"), kind = j.optString("kind", "image");
            h.id = id;
            long created = (long) (j.optDouble("created") * 1000);
            boolean mine = j.optString("owner").equals(Api.get(a).user);
            h.title.setText(j.optString("name") + (mine ? "" : " · " + j.optString("owner")));
            h.prompt.setText(j.optString("prompt"));
            h.state.setText(describe(j) + " · " + DateUtils.getRelativeTimeSpanString(created));
            h.thumb.setImageBitmap(null);
            if ("image".equals(kind) && j.optBoolean("has_image")) {
                Bitmap bm = THUMBS.get(id);
                if (bm != null) h.thumb.setImageBitmap(bm);
                else load(id);
            } else {
                h.thumb.setImageResource("video".equals(kind) ? android.R.drawable.ic_media_play
                        : "audio".equals(kind) ? android.R.drawable.ic_lock_silent_mode_off : android.R.drawable.ic_menu_gallery);
                h.thumb.setScaleType(ImageView.ScaleType.CENTER);
                return cv;
            }
            h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            return cv;
        }
    }

    private void load(String id) {
        if (failed.contains(id) || !loading.add(id)) return;
        Bg.run(a, () -> decode(Api.get(a).getBytes("/api/jobs/" + id + "/image"), 192), bm -> {
            loading.remove(id);
            if (bm != null) THUMBS.put(id, bm);
            adapter.notifyDataSetChanged();
        }, e -> {
            loading.remove(id);
            failed.add(id);
        });
    }

    private static final class Holder {
        String id;
        ImageView thumb;
        TextView title, prompt, state;
    }
}
