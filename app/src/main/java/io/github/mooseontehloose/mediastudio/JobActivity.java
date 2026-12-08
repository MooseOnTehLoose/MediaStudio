package io.github.mooseontehloose.mediastudio;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * One job: follows it until it is done (the server runs it in the background, so the app may be closed meanwhile),
 * then shows the picture, plays the clip or the audio. The result is fetched once into the app's cache; Save copies it
 * to Pictures, Movies or Music/Media Studio, and Share hands the saved copy to another app.
 */
public class JobActivity extends Base {
    private String id;
    private JSONObject job;
    private TextView title, status, params;
    private FrameLayout media;
    private LinearLayout actions;
    private File file;          // the downloaded result
    private Uri saved;          // its MediaStore copy, once saved
    private MediaPlayer player;
    private boolean resumed, shown;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        id = getIntent().getStringExtra("id");
        int p = Ui.dp(this, 16);
        LinearLayout col = Ui.column(this);
        col.setPadding(p, p, p, p);
        title = new TextView(this);
        title.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Large);
        col.addView(title);
        status = new TextView(this);
        col.addView(status, Ui.mt(this, 4));
        media = new FrameLayout(this);
        col.addView(media, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        actions = Ui.row(this);
        col.addView(actions, Ui.mt(this, 8));
        params = new TextView(this);
        params.setTextIsSelectable(true);
        col.addView(params, Ui.mt(this, 12));
        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.addView(col);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        poll();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (player != null && player.isPlaying()) player.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (player != null) player.release();
    }

    private void poll() {
        Bg.run(this, () -> Api.get(this).getJson("/api/jobs/" + id), j -> {
            job = j;
            render();
            String s = j.optString("state");
            if (("queued".equals(s) || "running".equals(s)) && resumed) {
                Bg.main().postDelayed(() -> {
                    if (resumed && !isFinishing()) poll();
                }, 2000);
            }
        }, e -> {
            if (e instanceof Api.ApiException && ((Api.ApiException) e).code == 404) {
                status.setText("This result is gone: the server keeps only the newest jobs, in memory.");
            } else {
                showError(e);
            }
        });
    }

    private String kind() {
        return job.optString("kind", "image");
    }

    private void render() {
        title.setText(job.optString("name"));
        String s = job.optString("state");
        String st = JobsPanel.describe(job);
        if ("running".equals(s) || "queued".equals(s)) {
            double elapsed = System.currentTimeMillis() / 1000.0 - job.optDouble("created");
            st += " · " + Ui.duration(Math.max(0, elapsed)) + " so far";
        }
        status.setText(st);

        StringBuilder b = new StringBuilder();
        b.append(job.optString("prompt"));
        String[][] keys = {{"size", "Size"}, {"num_frames", "Frames"}, {"num_inference_steps", "Steps"}, {"seed", "Seed"}, {"guidance_scale", "Guidance"},
                {"negative_prompt", "Negative prompt"}, {"input_name", "Input picture"}, {"voice", "Voice"}, {"instructions", "Style"},
                {"ref_name", "Reference clip"}, {"audio_length", "Length (s)"}, {"lyrics", "Lyrics"}, {"owner", "By"}, {"id", "Job"}};
        b.append("\n");
        for (String[] k : keys) {
            if (job.has(k[0]) && !job.isNull(k[0]) && !job.optString(k[0]).isEmpty()) b.append("\n").append(k[1]).append(": ").append(job.optString(k[0]));
        }
        params.setText(b.toString());

        if ("done".equals(s) && !shown) {
            shown = true;
            fetch();
        }
    }

    // ------------------------------------------------------------------ result

    private String ext() {
        switch (kind()) {
            case "video":
                return "mp4";
            case "audio":
                return "wav";
            default:
                return "png";
        }
    }

    private void fetch() {
        String path = "/api/jobs/" + id + "/" + ("image".equals(kind()) ? "image" : kind());
        File f = new File(getCacheDir(), "results/" + job.optString("model") + "-" + id + "." + ext());
        status.append(" · fetching the result…");
        Bg.run(this, () -> {
            if (!f.isFile()) {
                f.getParentFile().mkdirs();
                byte[] data = Api.get(this).getBytes(path);
                File tmp = new File(f.getPath() + ".part");
                try (OutputStream o = new FileOutputStream(tmp)) {
                    o.write(data);
                }
                if (!tmp.renameTo(f)) throw new java.io.IOException("could not store the result");
            }
            return f;
        }, got -> {
            file = got;
            status.setText(JobsPanel.describe(job));
            show();
        });
    }

    private void show() {
        media.removeAllViews();
        actions.removeAllViews();
        switch (kind()) {
            case "image": {
                ImageView iv = new ImageView(this);
                iv.setAdjustViewBounds(true);
                Bg.run(this, () -> JobsPanel.decode(Files.readAllBytes(file.toPath()), 2048), iv::setImageBitmap);
                media.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                action("Edit this picture", v -> useAsInput());
                break;
            }
            case "video": {
                VideoView vv = new VideoView(this);
                MediaController mc = new MediaController(this);
                mc.setAnchorView(vv);
                vv.setMediaController(mc);
                vv.setVideoURI(Uri.fromFile(file));
                vv.setOnPreparedListener(mp -> {
                    mp.setLooping(true);
                    // Size the view to the clip's shape within the screen width.
                    int w = media.getWidth(), h = (int) ((long) w * mp.getVideoHeight() / Math.max(1, mp.getVideoWidth()));
                    vv.setLayoutParams(new FrameLayout.LayoutParams(w, h));
                    vv.start();
                });
                media.addView(vv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 240)));
                action("Add audio…", v -> combine());
                break;
            }
            default: {
                Button play = Ui.button(this, "Play", null);
                player = new MediaPlayer();
                try {
                    player.setDataSource(file.getPath());
                    player.prepare();
                } catch (Exception e) {
                    showError(e);
                }
                player.setOnCompletionListener(mp -> play.setText("Play"));
                play.setOnClickListener(v -> {
                    if (player.isPlaying()) {
                        player.pause();
                        play.setText("Play");
                    } else {
                        player.start();
                        play.setText("Pause");
                    }
                });
                media.addView(play, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
        action("Save", v -> save(true));
        action("Share", v -> {
            if (saved == null) save(false);
            if (saved != null) {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(mime()).putExtra(Intent.EXTRA_STREAM, saved)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"));
            }
        });
    }

    private void action(String text, View.OnClickListener l) {
        Button b = new Button(this, null, 0, android.R.style.Widget_DeviceDefault_Button_Borderless);
        b.setText(text);
        b.setOnClickListener(l);
        actions.addView(b);
    }

    private String mime() {
        switch (kind()) {
            case "video":
                return "video/mp4";
            case "audio":
                return "audio/wav";
            default:
                return "image/png";
        }
    }

    /** Copy the result into the shared media collection (no permission needed on Android 11+). */
    private void save(boolean announce) {
        if (saved != null) {
            if (announce) Toast.makeText(this, "Already saved", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri collection;
        String dir;
        switch (kind()) {
            case "video":
                collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                dir = Environment.DIRECTORY_MOVIES;
                break;
            case "audio":
                collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                dir = Environment.DIRECTORY_MUSIC;
                break;
            default:
                collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                dir = Environment.DIRECTORY_PICTURES;
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime());
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, dir + "/Media Studio");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        ContentResolver cr = getContentResolver();
        Uri u = cr.insert(collection, v);
        try {
            if (u == null) throw new java.io.IOException("could not create the file");
            try (OutputStream o = cr.openOutputStream(u)) {
                Files.copy(file.toPath(), o);
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, v, null, null);
            saved = u;
            if (announce) Toast.makeText(this, "Saved to " + dir + "/Media Studio", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            if (u != null) cr.delete(u, null, null);
            showError(e);
        }
    }

    /** Make this result the input picture of an editing model and go back to the Create tab. */
    private void useAsInput() {
        Bg.run(this, () -> Api.get(this).postJson("/api/image-inputs/from-job", Api.obj("job", id)), in -> {
            MainActivity.pendingInput = in;
            finish();
        });
    }

    /** Put a finished audio result on this clip (server-side ffmpeg; the video is copied, the audio fitted to its length). */
    private void combine() {
        Bg.run(this, () -> Api.get(this).getJson("/api/jobs"), r -> {
            JSONArray js = r.optJSONArray("jobs");
            List<JSONObject> audio = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (int i = 0; js != null && i < js.length(); i++) {
                JSONObject j = js.optJSONObject(i);
                if ("audio".equals(j.optString("kind")) && j.optBoolean("has_audio")) {
                    audio.add(j);
                    String pr = j.optString("prompt");
                    labels.add(j.optString("name") + ": " + (pr.length() > 50 ? pr.substring(0, 50) + "…" : pr));
                }
            }
            if (audio.isEmpty()) {
                Toast.makeText(this, "Make some audio first (speech or music on the Create tab).", Toast.LENGTH_LONG).show();
                return;
            }
            new AlertDialog.Builder(this).setTitle("Audio to add").setItems(labels.toArray(new String[0]), (d, w) -> {
                String aid = audio.get(w).optString("id");
                boolean hasSound = job.optBoolean("has_sound");
                if (!hasSound) {
                    startCombine(aid, "replace");
                    return;
                }
                new AlertDialog.Builder(this).setTitle("The clip already has sound")
                        .setItems(new String[]{"Replace it", "Mix the new audio underneath"}, (d2, w2) -> startCombine(aid, w2 == 0 ? "replace" : "mix")).show();
            }).show();
        });
    }

    private void startCombine(String audioJob, String mode) {
        Toast.makeText(this, "Combining…", Toast.LENGTH_SHORT).show();
        Bg.run(this, () -> Api.get(this).postJson("/api/generate", Api.obj("kind", "combine", "video_job", id, "audio_job", audioJob, "mode", mode, "fit", "pad")),
                j -> startActivity(new Intent(this, JobActivity.class).putExtra("id", j.optString("id"))));
    }
}
