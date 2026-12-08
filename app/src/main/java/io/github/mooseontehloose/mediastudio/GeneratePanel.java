package io.github.mooseontehloose.mediastudio;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The Create tab. Pick image, video or audio, then one of the ready models of that kind; the form is rebuilt from the
 * model's recipe (sizes, step limits, frame counts, voices, ...) with the same rules as the web UI, and the server
 * checks everything again (parse_params and friends in server.py).
 */
final class GeneratePanel {
    private static final String[] KINDS = {"image", "video", "audio"};
    private static final int INPUT_LONG_SIDE = 2048;   // as the web UI: phone photos are scaled down before upload

    private final MainActivity a;
    private final ScrollView scroll;
    private final LinearLayout form;
    private Spinner kindSp;
    private Spinner modelSp;
    private final LinearLayout modelBox;
    private final TextView deployNote;
    private final TextView inputHint;
    private boolean wantEdit;          // after a picture was chosen: select a ready editing model
    private final TextView msg;
    private final Button go;

    private String kind = "image";
    private List<String> readyIds = new ArrayList<>();
    private String formFor;            // model id the form was built for

    // Form fields (only those that apply to the current model are non-null).
    private EditText prompt, neg, steps, seed, guid, length, lyrics, instr;
    private Spinner size, frames, voice, refSp;
    private CheckBox sound, refOnce;
    private List<String> sizeValues = new ArrayList<>();
    private List<Integer> frameValues = new ArrayList<>();

    // Image editing: the uploaded input picture (server keeps it in memory for a limited time).
    private JSONObject input;
    private LinearLayout inputBox;
    // Voice cloning: the user's reference clips.
    private JSONArray refs = new JSONArray();
    private byte[] pendingClip;

    GeneratePanel(MainActivity a) {
        this.a = a;
        int p = Ui.dp(a, 16);
        LinearLayout col = Ui.column(a);
        col.setPadding(p, 0, p, p);

        col.addView(Ui.label(a, "What to make"));
        List<String> kinds = new ArrayList<>();
        kinds.add("Image");
        kinds.add("Video");
        kinds.add("Audio (speech, music)");
        kindSp = Ui.spinner(a, kinds, () -> {
            String k = KINDS[kindSp.getSelectedItemPosition()];
            if (k.equals(kind)) return;       // set from code (setInput) and already handled
            kind = k;
            formFor = null;
            readyIds = new ArrayList<>();
            onDeployments();
        });
        col.addView(kindSp);

        modelBox = Ui.column(a);
        col.addView(modelBox);
        deployNote = Ui.note(a, "");
        col.addView(deployNote);
        inputHint = Ui.note(a, "");
        inputHint.setVisibility(View.GONE);
        col.addView(inputHint, Ui.mt(a, 6));

        form = Ui.column(a);
        col.addView(form, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        go = Ui.button(a, "Generate", v -> submit());
        go.setEnabled(false);
        col.addView(go, Ui.mt(a, 20));
        msg = new TextView(a);
        col.addView(msg, Ui.mt(a, 8));

        scroll = new ScrollView(a);
        scroll.addView(col);
    }

    View view() {
        return scroll;
    }

    // ------------------------------------------------------------------ models

    private static boolean ready(JSONObject d) {
        String s = d.optString("state");
        return ("ready".equals(s) || "warming".equals(s)) && !d.isNull("ip");
    }

    void onDeployments() {
        if (!a.loaded) return;
        List<String> ids = new ArrayList<>(), labels = new ArrayList<>();
        JSONObject busy = null;
        for (int i = 0; i < a.deployments.length(); i++) {
            JSONObject d = a.deployments.optJSONObject(i);
            if (d == null || !kind.equals(d.optString("kind", "image"))) continue;
            if (ready(d)) {
                ids.add(d.optString("id"));
                labels.add(d.optString("name") + ("warming".equals(d.optString("state")) ? " (warming up)" : ""));
            } else if (busy == null && !"terminating".equals(d.optString("state"))) {
                busy = d;
            }
        }
        if (busy != null) {
            deployNote.setText(busy.optString("name") + " is " + ModelsPanel.stage(busy) + (ids.isEmpty() ? "; it is not ready yet." : "."));
        } else if (ids.isEmpty()) {
            deployNote.setText("No " + kind + " model is deployed. " + (Api.get(a).isAdmin()
                    ? "Deploy one on the Models tab (it needs a free GPU card)." : "Ask an administrator to deploy one."));
        } else {
            deployNote.setText("");
        }
        if (ids.equals(readyIds) && modelSp != null) return;      // nothing changed: keep the user's choice and form

        String keep = currentModel();
        readyIds = ids;
        modelBox.removeAllViews();
        if (ids.isEmpty()) {
            modelSp = null;
            form.removeAllViews();
            formFor = null;
            go.setEnabled(false);
            inputHintUpdate(null);
            return;
        }
        modelBox.addView(Ui.label(a, "Model"));
        modelSp = Ui.spinner(a, labels, this::onModel);
        int sel = keep != null && ids.contains(keep) ? ids.indexOf(keep) : 0;
        if (wantEdit) {
            for (int i = 0; i < ids.size(); i++) {
                JSONObject m = a.model(ids.get(i));
                if (m != null && m.optBoolean("image_input")) {
                    sel = i;
                    break;
                }
            }
        }
        wantEdit = false;
        modelSp.setSelection(sel);
        modelBox.addView(modelSp);
        onModel();
    }

    private String currentModel() {
        if (modelSp == null || readyIds.isEmpty()) return null;
        int i = modelSp.getSelectedItemPosition();
        return i >= 0 && i < readyIds.size() ? readyIds.get(i) : null;
    }

    private void onModel() {
        String id = currentModel();
        if (id == null || id.equals(formFor)) return;
        JSONObject m = a.model(id);
        if (m == null) return;
        inputHintUpdate(m);
        formFor = id;
        String promptText = prompt != null ? prompt.getText().toString() : "";
        build(m);
        prompt.setText(promptText);
        go.setEnabled(true);
        msg.setText("");
    }

    // ------------------------------------------------------------------ forms

    private void clearFields() {
        prompt = neg = steps = seed = guid = length = lyrics = instr = null;
        size = frames = voice = refSp = null;
        sound = refOnce = null;
        inputBox = null;
    }

    private void build(JSONObject m) {
        form.removeAllViews();
        clearFields();
        String summary = m.optString("summary");
        if (!summary.isEmpty()) form.addView(Ui.note(a, summary));
        switch (kind) {
            case "video":
                buildVideo(m);
                break;
            case "audio":
                buildAudio(m);
                break;
            default:
                buildImage(m);
        }
    }

    private void buildImage(JSONObject m) {
        if (m.optBoolean("image_input")) {
            form.addView(Ui.header(a, m.optBoolean("image_required") ? "Picture to edit (required)" : "Input picture (optional)"));
            inputBox = Ui.column(a);
            form.addView(inputBox);
            renderInput();
        }
        prompt = Ui.text(a, m.optBoolean("image_input") ? "Describe the change, e.g. make it a watercolour painting" : "Describe the picture", true);
        form.addView(Ui.label(a, m.optBoolean("image_input") ? "Instruction" : "Prompt"));
        form.addView(prompt);

        form.addView(Ui.label(a, "Size"));
        size = Ui.spinner(a, new ArrayList<String>(), null);
        form.addView(size);
        fillSizes(m);

        steps = Ui.number(a, "", false);
        steps.setText(String.valueOf(m.optInt("steps", 4)));
        seed = Ui.number(a, "random", false);
        form.addView(Ui.pair(a, Ui.field(a, "Steps (max " + m.optInt("max_steps", 20) + ")", steps), Ui.field(a, "Seed", seed)));

        guid = Ui.number(a, "model default", true);
        if (!m.isNull("guidance") && m.has("guidance")) guid.setText(String.valueOf(m.optDouble("guidance")));
        neg = Ui.text(a, m.optString("negative_default", "optional"), false);
        form.addView(Ui.pair(a, Ui.field(a, "Guidance (0–20)", guid), Ui.field(a, "Negative prompt", neg)));
        form.addView(Ui.note(a, "Results are kept on the server for a limited number of jobs; save the ones you want to keep."));
    }

    /** Sizes up to the cap: Settings image_ui_max_side, the model's measured max_side and, with an input picture, its edit limit. */
    private int sizeCap(JSONObject m) {
        int cap = Math.min(a.settings.optInt("image_ui_max_side", 1024), m.optInt("max_side", 1024) > 0 ? m.optInt("max_side", 1024) : 1024);
        if (input != null && m.optBoolean("image_input") && m.optInt("edit_max_side", 0) > 0) cap = Math.min(cap, m.optInt("edit_max_side"));
        return cap;
    }

    private String matchSize(JSONObject m) {
        int cap = sizeCap(m);
        double k = (double) cap / Math.max(input.optInt("width"), input.optInt("height"));
        int w = Math.max(256, Math.min(cap, (int) Math.round(input.optInt("width") * k / 16) * 16));
        int h = Math.max(256, Math.min(cap, (int) Math.round(input.optInt("height") * k / 16) * 16));
        return w + "x" + h;
    }

    private void fillSizes(JSONObject m) {
        if (size == null) return;
        String keep = size.getSelectedItemPosition() >= 0 && size.getSelectedItemPosition() < sizeValues.size() ? sizeValues.get(size.getSelectedItemPosition()) : null;
        int cap = sizeCap(m);
        sizeValues = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        if (input != null && m.optBoolean("image_input")) {
            String ms = matchSize(m);
            sizeValues.add(ms);
            labels.add("Match input picture (" + Ui.size(ms) + ")");
        }
        for (int i = 0; i < a.sizes.length(); i++) {
            String s = a.sizes.optString(i);
            String[] wh = s.split("x");
            if (Math.max(Integer.parseInt(wh[0]), Integer.parseInt(wh[1])) <= cap) {
                sizeValues.add(s);
                labels.add(Ui.size(s));
            }
        }
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<>(a, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        size.setAdapter(ad);
        String def = a.settings.optString("image_default_size", "1024x1024");
        int sel = input != null && m.optBoolean("image_input") ? 0
                : keep != null && sizeValues.contains(keep) ? sizeValues.indexOf(keep)
                : sizeValues.contains(def) ? sizeValues.indexOf(def) : Math.min(2, sizeValues.size() - 1);
        if (sel >= 0) size.setSelection(sel);
    }

    private void buildVideo(JSONObject m) {
        JSONObject v = m.optJSONObject("video");
        if (v == null) v = new JSONObject();
        prompt = Ui.text(a, "Describe the clip: subject, action, camera", true);
        form.addView(Ui.label(a, "Prompt"));
        form.addView(prompt);

        JSONArray sz = v.optJSONArray("sizes");
        sizeValues = new ArrayList<>();
        List<String> sl = new ArrayList<>();
        for (int i = 0; sz != null && i < sz.length(); i++) {
            sizeValues.add(sz.optString(i));
            sl.add(Ui.size(sz.optString(i)));
        }
        size = Ui.spinner(a, sl, null);

        int fps = v.optInt("fps", 24), maxFrames = a.settings.optInt("video_max_frames", 121);
        JSONArray fo = v.optJSONArray("frame_options");
        frameValues = new ArrayList<>();
        List<String> fl = new ArrayList<>();
        for (int i = 0; fo != null && i < fo.length(); i++) {
            int f = fo.optInt(i);
            if (f > maxFrames) continue;
            frameValues.add(f);
            fl.add(f + " frames (" + String.format(java.util.Locale.ROOT, "%.1f", f / (double) fps) + " s)");
        }
        frames = Ui.spinner(a, fl, null);
        int df = frameValues.indexOf(v.optInt("default_frames"));
        if (df >= 0) frames.setSelection(df);
        form.addView(Ui.pair(a, Ui.field(a, "Size", size), Ui.field(a, "Length", frames)));

        steps = Ui.number(a, "", false);
        steps.setText(String.valueOf(m.optInt("steps", 30)));
        seed = Ui.number(a, "random", false);
        form.addView(Ui.pair(a, Ui.field(a, "Steps (max " + m.optInt("max_steps", 50) + ")", steps), Ui.field(a, "Seed", seed)));

        guid = Ui.number(a, "model default", true);
        if (m.has("guidance") && !m.isNull("guidance")) guid.setText(String.valueOf(m.optDouble("guidance")));
        neg = Ui.text(a, "optional", false);
        form.addView(Ui.pair(a, Ui.field(a, "Guidance (0–20)", guid), Ui.field(a, "Negative prompt", neg)));

        String au = v.optString("audio");
        if ("option".equals(au) || "experimental".equals(au)) {
            sound = Ui.check(a, "Generate sound" + ("experimental".equals(au) ? " (experimental)" : ""), false);
            form.addView(sound, Ui.mt(a, 8));
        } else if ("always".equals(au)) {
            form.addView(Ui.note(a, "This model makes clips with sound."));
        }
        form.addView(Ui.note(a, "Video takes minutes; the Results tab shows the estimate and progress. You can leave the app and come back."), Ui.mt(a, 8));
    }

    private void buildAudio(JSONObject m) {
        JSONObject au = m.optJSONObject("audio");
        if (au == null) au = new JSONObject();
        String mode = au.optString("mode", "custom");
        boolean music = "music".equals(mode);
        int maxChars = au.optInt("max_chars", 4000);
        prompt = Ui.text(a, music ? "e.g. a calm acoustic guitar melody with soft piano" : "Type what the voice should say", true);
        form.addView(Ui.label(a, music ? "Describe the music or sound" : "Text to speak (up to " + maxChars + " characters)"));
        form.addView(prompt);

        if ("custom".equals(mode)) {
            JSONArray vs = au.optJSONArray("voices");
            List<String> vl = new ArrayList<>();
            for (int i = 0; vs != null && i < vs.length(); i++) vl.add(vs.optString(i));
            voice = Ui.spinner(a, vl, null);
            form.addView(Ui.label(a, "Voice"));
            form.addView(voice);
        }
        if ("clone".equals(mode)) {
            form.addView(Ui.header(a, "Reference voice clip"));
            form.addView(Ui.note(a, "A 3–30 s WAV, MP3, FLAC or OGG of the voice to copy. Clips live in server memory only, for a limited time."));
            refSp = Ui.spinner(a, new ArrayList<String>(), null);
            form.addView(refSp);
            form.addView(Ui.button(a, "Upload a clip…", v -> a.startActivityForResult(
                    new Intent(Intent.ACTION_GET_CONTENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE), MainActivity.PICK_AUDIO)));
            refOnce = Ui.check(a, "Delete the clip after this job", false);
            form.addView(refOnce);
            loadRefs();
        }
        if (("custom".equals(mode) && !au.optBoolean("no_instructions")) || "design".equals(mode)) {
            boolean design = "design".equals(mode);
            instr = Ui.text(a, design ? "A warm, calm older male voice, speaking slowly" : "optional, e.g. speak with great enthusiasm", design);
            form.addView(Ui.label(a, design ? "Voice description (required)" : "Style"));
            form.addView(instr);
        }
        if (music) {
            length = Ui.number(a, "", true);
            length.setText(String.valueOf(au.optInt("default_seconds", 10)));
            View lenField = Ui.field(a, "Length in seconds (max " + au.optInt("max_seconds", 30) + ")", length);
            if (!au.optBoolean("no_steps")) {
                steps = Ui.number(a, "", false);
                steps.setText(String.valueOf(m.optInt("steps", 50)));
                form.addView(Ui.pair(a, lenField, Ui.field(a, "Steps (max " + m.optInt("max_steps", 100) + ")", steps)));
                neg = Ui.text(a, "optional", false);
                form.addView(Ui.label(a, "Negative prompt"));
                form.addView(neg);
            } else {
                form.addView(lenField);
            }
            if (au.optBoolean("lyrics")) {
                lyrics = Ui.text(a, "optional; leave empty for an instrumental", true);
                form.addView(Ui.label(a, "Lyrics"));
                form.addView(lyrics);
            }
        }
        seed = Ui.number(a, "random", false);
        form.addView(Ui.label(a, "Seed"));
        form.addView(seed);
        form.addView(Ui.note(a, "Audio quality has not been judged by listening on this server; expect to iterate on prompts."), Ui.mt(a, 8));
    }

    // ------------------------------------------------------------------ input picture

    private void renderInput() {
        if (inputBox == null) return;
        inputBox.removeAllViews();
        if (input == null) {
            LinearLayout r = Ui.row(a);
            r.addView(Ui.button(a, "Choose picture…", v -> a.startActivityForResult(
                    new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), MainActivity.PICK_IMAGE)));
            inputBox.addView(r);
            inputBox.addView(Ui.note(a, "Or use \"Edit this picture\" on a result, or share a photo to Media Studio from another app."));
            return;
        }
        ImageView iv = new ImageView(a);
        iv.setAdjustViewBounds(true);
        iv.setMaxHeight(Ui.dp(a, 180));
        inputBox.addView(iv, Ui.mt(a, 4));
        String id = input.optString("id");
        Bg.run(a, () -> Api.get(a).getBytes("/api/image-inputs/" + id + "/image"),
                b -> iv.setImageBitmap(JobsPanel.decode(b, 600)), e -> iv.setVisibility(View.GONE));
        inputBox.addView(Ui.note(a, input.optString("name") + " · " + input.optInt("width") + " × " + input.optInt("height")
                + " · kept for " + Ui.duration(input.optInt("expires_in")) + " more"));
        inputBox.addView(Ui.button(a, "Remove picture", v -> {
            String rid = input.optString("id");
            setInput(null);
            Bg.run(a, () -> Api.get(a).delete("/api/image-inputs/" + rid), x -> {
            }, e -> {
            });
        }));
    }

    void setInput(JSONObject in) {
        input = in;
        msg.setText("");
        if (in != null) {
            // Show the image form with an editing model if one is ready (rebuilding it keeps the prompt).
            wantEdit = true;
            if (!"image".equals(kind)) {
                kind = "image";
                kindSp.setSelection(0);
            }
            formFor = null;
            readyIds = new ArrayList<>();
            onDeployments();
            wantEdit = false;
        } else if ("image".equals(kind) && formFor != null) {
            JSONObject m = a.model(formFor);
            renderInput();
            if (m != null) fillSizes(m);
        }
        inputHintUpdate(formFor == null ? null : a.model(formFor));
    }

    /** A picture is waiting but the chosen model cannot use it: say so, and name the editing models. */
    private void inputHintUpdate(JSONObject m) {
        if (input == null || !"image".equals(kind) || (m != null && m.optBoolean("image_input"))) {
            inputHint.setVisibility(View.GONE);
            return;
        }
        List<String> editors = new ArrayList<>();
        for (int i = 0; i < a.catalogue.length(); i++) {
            JSONObject c = a.catalogue.optJSONObject(i);
            if (c.optBoolean("image_input")) editors.add(c.optString("name"));
        }
        inputHint.setText("Picture ready to edit (" + input.optString("name") + "), but this model does not edit pictures. Models that do: "
                + String.join(", ", editors) + (Api.get(a).isAdmin() ? " (deploy one on the Models tab)." : "."));
        inputHint.setVisibility(View.VISIBLE);
    }

    /** Scale the picture down (long side 2048, like the browser), JPEG it and upload it as an input picture. */
    void useSharedImage(Uri uri) {
        msg.setText("Uploading the picture…");
        Bg.run(a, () -> {
            int maxMb = a.settings.optInt("image_input_max_mb", 20);
            Bitmap bm = ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.getContentResolver(), uri), (dec, info, src) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), lng = Math.max(w, h);
                if (lng > INPUT_LONG_SIDE) dec.setTargetSize(Math.round(w * (float) INPUT_LONG_SIDE / lng), Math.round(h * (float) INPUT_LONG_SIDE / lng));
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            byte[] data = null;
            for (int q = 92; q >= 50; q -= 14) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.JPEG, q, out);
                data = out.toByteArray();
                if (data.length < maxMb * 1024L * 1024L * 0.9) break;
            }
            String name = displayName(uri, "picture");
            return Api.get(a).postJson("/api/image-inputs", Api.obj("name", name, "data", Base64.encodeToString(data, Base64.NO_WRAP)));
        }, r -> {
            msg.setText("");
            setInput(r);
        }, e -> {
            msg.setText(e.getMessage());
            a.showError(e);
        });
    }

    private String displayName(Uri uri, String def) {
        try (Cursor c = a.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n.length() > 80 ? n.substring(0, 80) : n;
            }
        } catch (Exception ignored) {
            // fall through
        }
        return def;
    }

    // ------------------------------------------------------------------ voice clips

    private void loadRefs() {
        Bg.run(a, () -> Api.get(a).getJson("/api/refs"), r -> {
            refs = r.optJSONArray("refs");
            if (refs == null) refs = new JSONArray();
            if (refSp == null) return;
            List<String> l = new ArrayList<>();
            for (int i = 0; i < refs.length(); i++) {
                JSONObject c = refs.optJSONObject(i);
                l.add(c.optString("name") + (c.isNull("seconds") ? "" : " · " + c.optDouble("seconds") + " s")
                        + " · " + Ui.duration(c.optInt("expires_in")) + " left");
            }
            if (l.isEmpty()) l.add("(no clip uploaded)");
            android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<>(a, android.R.layout.simple_spinner_item, l);
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            refSp.setAdapter(ad);
        });
    }

    /** Ask for a name and (optional, but better) the transcript of the clip, then upload it. */
    void uploadClip(Uri uri) {
        Bg.run(a, () -> {
            try (InputStream in = a.getContentResolver().openInputStream(uri)) {
                return Api.readAll(in);
            }
        }, data -> {
            int maxMb = a.settings.optInt("ref_clip_max_mb", 10);
            if (data.length > maxMb * 1024L * 1024L) {
                msg.setText("The clip is larger than " + maxMb + " MB.");
                return;
            }
            pendingClip = data;
            LinearLayout col = Ui.column(a);
            int p = Ui.dp(a, 20);
            col.setPadding(p, p / 2, p, 0);
            EditText name = Ui.text(a, "", false);
            name.setText(displayName(uri, "clip"));
            EditText text = Ui.text(a, "What is said in the clip (improves the copy)", true);
            col.addView(Ui.label(a, "Name"));
            col.addView(name);
            col.addView(Ui.label(a, "Transcript (optional, up to 600 characters)"));
            col.addView(text);
            new AlertDialog.Builder(a).setTitle("Reference clip").setView(col)
                    .setPositiveButton("Upload", (d, w) -> sendClip(name.getText().toString(), text.getText().toString()))
                    .setNegativeButton("Cancel", null).show();
        });
    }

    private void sendClip(String name, String text) {
        byte[] data = pendingClip;
        pendingClip = null;
        if (data == null) return;
        msg.setText("Uploading the clip…");
        Bg.run(a, () -> Api.get(a).postJson("/api/refs", Api.obj("name", name.trim().isEmpty() ? "clip" : name.trim(), "text", text.trim(),
                "data", Base64.encodeToString(data, Base64.NO_WRAP))), r -> {
            msg.setText("");
            loadRefs();
        }, e -> msg.setText(e.getMessage()));
    }

    // ------------------------------------------------------------------ submit

    private static String str(EditText e) {
        return e == null ? "" : e.getText().toString().trim();
    }

    private void submit() {
        String id = currentModel();
        JSONObject m = id == null ? null : a.model(id);
        if (m == null) return;
        try {
            JSONObject body = new JSONObject();
            body.put("model", id);
            body.put("prompt", prompt.getText().toString());
            if (str(prompt).isEmpty()) {
                msg.setText("Write a prompt first.");
                return;
            }
            if (!str(seed).isEmpty()) body.put("seed", Long.parseLong(str(seed)));
            if (!str(steps).isEmpty()) body.put("steps", Integer.parseInt(str(steps)));
            if (!str(guid).isEmpty()) body.put("guidance_scale", Double.parseDouble(str(guid)));
            if (!str(neg).isEmpty()) body.put("negative_prompt", str(neg));
            switch (kind) {
                case "image":
                    body.put("kind", "image");
                    body.put("size", sizeValues.get(size.getSelectedItemPosition()));
                    if (input != null && m.optBoolean("image_input")) body.put("input_image_id", input.optString("id"));
                    else if (m.optBoolean("image_required")) {
                        msg.setText("This model edits a picture: choose one first.");
                        return;
                    }
                    break;
                case "video":
                    body.put("kind", "video");
                    if (size.getSelectedItemPosition() >= 0) body.put("size", sizeValues.get(size.getSelectedItemPosition()));
                    if (frames.getSelectedItemPosition() >= 0) body.put("num_frames", frameValues.get(frames.getSelectedItemPosition()));
                    if (sound != null && sound.isChecked()) body.put("sound", true);
                    break;
                default:
                    body.put("kind", "audio");
                    String mode = m.optJSONObject("audio") != null ? m.optJSONObject("audio").optString("mode") : "custom";
                    if (voice != null && voice.getSelectedItem() != null) body.put("voice", voice.getSelectedItem().toString());
                    if (!str(instr).isEmpty()) body.put("instructions", str(instr));
                    if ("design".equals(mode) && str(instr).isEmpty()) {
                        msg.setText("Describe the voice you want.");
                        return;
                    }
                    if ("clone".equals(mode)) {
                        int i = refSp.getSelectedItemPosition();
                        if (refs.length() == 0 || i < 0 || i >= refs.length()) {
                            msg.setText("Upload a reference clip and select it first.");
                            return;
                        }
                        body.put("ref_id", refs.optJSONObject(i).optString("id"));
                        body.put("ref_once", refOnce.isChecked());
                    }
                    if (length != null) body.put("audio_length", Double.parseDouble(str(length)));
                    if (!str(lyrics).isEmpty()) body.put("lyrics", lyrics.getText().toString().trim());
            }
            go.setEnabled(false);
            msg.setText("Starting…");
            Bg.run(a, () -> Api.get(a).postJson("/api/generate", body), job -> {
                go.setEnabled(true);
                msg.setText("");
                a.refreshJobs();
                a.openJob(job.optString("id"));
            }, e -> {
                go.setEnabled(true);
                msg.setText(e.getMessage());
                if (e instanceof Api.ApiException && ((Api.ApiException) e).code == 401) a.showError(e);
            });
        } catch (NumberFormatException e) {
            msg.setText("Steps, seed, guidance and length must be numbers.");
        } catch (org.json.JSONException e) {
            msg.setText(e.getMessage());
        }
    }
}
