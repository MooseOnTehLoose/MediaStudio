package io.github.mooseontehloose.mediastudio;

import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.List;

/** Small builders for the forms, which change with the chosen model and so are made in code. */
public final class Ui {
    private Ui() {
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return l;
    }

    public static TextView header(Context c, String text) {
        TextView t = new TextView(c, null, 0, R.style.SectionHeader);
        t.setText(text);
        t.setLayoutParams(mt(c, 16));
        return t;
    }

    public static TextView label(Context c, String text) {
        TextView t = new TextView(c, null, 0, R.style.Label);
        t.setText(text);
        t.setLayoutParams(mt(c, 10));
        return t;
    }

    public static TextView note(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small);
        t.setAlpha(0.75f);
        return t;
    }

    public static EditText text(Context c, String hint, boolean multiline) {
        EditText e = new EditText(c);
        e.setHint(hint);
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setMinLines(3);
            e.setMaxLines(8);
            e.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        } else {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setSingleLine(true);
        }
        return e;
    }

    public static EditText number(Context c, String hint, boolean decimal) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        return e;
    }

    public static <T> Spinner spinner(Context c, List<T> items, Runnable onChange) {
        Spinner s = new Spinner(c);
        ArrayAdapter<T> a = new ArrayAdapter<>(c, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        if (onChange != null) {
            s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                boolean first = true;

                @Override
                public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (first) {
                        first = false;
                        return;
                    }
                    onChange.run();
                }

                @Override
                public void onNothingSelected(AdapterView<?> p) {
                }
            });
        }
        return s;
    }

    public static Button button(Context c, String text, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(text);
        b.setOnClickListener(l);
        return b;
    }

    public static CheckBox check(Context c, String text, boolean on) {
        CheckBox b = new CheckBox(c);
        b.setText(text);
        b.setChecked(on);
        return b;
    }

    /** Two fields side by side (e.g. steps and seed). */
    public static LinearLayout pair(Context c, View a, View b) {
        LinearLayout r = row(c);
        r.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.leftMargin = dp(c, 12);
        r.addView(b, lp);
        return r;
    }

    /** A label above a field, as one unit (for {@link #pair}). */
    public static LinearLayout field(Context c, String label, View v) {
        LinearLayout l = column(c);
        l.addView(label(c, label));
        l.addView(v);
        return l;
    }

    public static LinearLayout.LayoutParams mt(Context c, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, top);
        return lp;
    }

    public static String size(String wxh) {
        return wxh.replace("x", " × ");
    }

    public static String duration(double s) {
        if (s < 90) return Math.round(s) + " s";
        long m = Math.round(s / 60);
        return m < 90 ? m + " min" : String.format(java.util.Locale.ROOT, "%.1f h", s / 3600);
    }
}
