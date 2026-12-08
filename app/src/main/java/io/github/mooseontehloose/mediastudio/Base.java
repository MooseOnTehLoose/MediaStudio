package io.github.mooseontehloose.mediastudio;

import android.app.Activity;
import android.content.Intent;
import android.widget.Toast;

/** Shared error handling: a 401 sends the user back to the sign-in screen, anything else is shown as a toast. */
public abstract class Base extends Activity {
    public void showError(Exception e) {
        if (e instanceof Api.ApiException && ((Api.ApiException) e).code == 401) {
            toLogin();
            return;
        }
        String msg = e.getMessage();
        if (e instanceof java.net.UnknownHostException) msg = "cannot find the server: " + msg;
        else if (e instanceof java.net.SocketTimeoutException) msg = "the server did not answer in time";
        else if (e instanceof javax.net.ssl.SSLException) msg = "secure connection failed: " + msg;
        Toast.makeText(this, msg == null ? e.toString() : msg, Toast.LENGTH_LONG).show();
    }

    public void toLogin() {
        Api.get(this).forget();
        startActivity(new Intent(this, LoginActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
