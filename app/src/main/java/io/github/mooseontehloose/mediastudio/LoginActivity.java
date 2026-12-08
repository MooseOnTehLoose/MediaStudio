package io.github.mooseontehloose.mediastudio;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Server address, user name and password. Uses the same accounts as the Media Studio web UI. */
public class LoginActivity extends Base {
    private EditText server, user, pass;
    private Button go;
    private TextView msg;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Api api = Api.get(this);
        int pad = Ui.dp(this, 24);

        LinearLayout col = Ui.column(this);
        col.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Large);
        col.addView(title);
        col.addView(Ui.note(this, "Sign in with your Media Studio account (the same one as the web UI and the docs site)."));

        server = Ui.text(this, getString(R.string.default_server), false);
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(api.server());
        col.addView(Ui.label(this, "Server"));
        col.addView(server);

        user = Ui.text(this, "", false);
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        user.setText(api.lastUser());
        col.addView(Ui.label(this, "User name"));
        col.addView(user);

        pass = Ui.text(this, "", false);
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setImeOptions(EditorInfo.IME_ACTION_GO);
        pass.setOnEditorActionListener((v, id, e) -> {
            signIn();
            return true;
        });
        col.addView(Ui.label(this, "Password"));
        col.addView(pass);

        go = Ui.button(this, "Sign in", v -> signIn());
        col.addView(go, Ui.mt(this, 20));

        msg = new TextView(this);
        msg.setGravity(Gravity.START);
        col.addView(msg, Ui.mt(this, 12));

        col.addView(Ui.note(this, "Sessions end after the idle time set on the server (60 minutes by default). Five failed sign-ins lock the account for 10 minutes."), Ui.mt(this, 24));

        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.addView(col);
        setContentView(sv);
        (user.getText().length() == 0 ? user : pass).requestFocus();
    }

    private void signIn() {
        String s = server.getText().toString().trim(), u = user.getText().toString().trim(), p = pass.getText().toString();
        if (s.isEmpty() || u.isEmpty() || p.isEmpty()) {
            msg.setText("Fill in the server, user name and password.");
            return;
        }
        go.setEnabled(false);
        msg.setText("Signing in…");
        Bg.run(this, () -> Api.get(this).login(s, u, p), me -> {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        }, e -> {
            go.setEnabled(true);
            String m = e.getMessage();
            if (e instanceof java.net.UnknownHostException) m = "cannot find " + s;
            msg.setText(m == null ? e.toString() : m);
        });
    }
}
