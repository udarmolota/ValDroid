package com.valdroid.fragments;

import android.content.Context;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import com.valdroid.R;
import com.valdroid.SteamLogin;

/** The same Steam account picker on the download and Steam Cloud screens. */
final class SteamLoginPanel {
    private final Context context;
    private final View credentials, saved, forget;
    private final TextView account;
    private final EditText user, password;
    private final CheckBox remember;
    private SteamLogin displayed;

    SteamLoginPanel(View root) {
        context = root.getContext();
        credentials = root.findViewById(R.id.steam_credentials);
        saved = root.findViewById(R.id.steam_saved_session);
        forget = root.findViewById(R.id.steam_forget);
        account = root.findViewById(R.id.steam_saved_account);
        user = root.findViewById(R.id.steam_user);
        password = root.findViewById(R.id.steam_password);
        remember = root.findViewById(R.id.steam_remember);
        forget.setOnClickListener(v -> {
            if (!SteamLogin.forget(context))
                Toast.makeText(context, R.string.steam_session_forget_failed, Toast.LENGTH_LONG).show();
            refresh();
        });
        refresh();
    }

    void refresh() {
        SteamLogin next = SteamLogin.saved(context);
        if (displayed != null || next != null) {
            user.setText("");
            password.setText("");
            remember.setChecked(false);
        }
        displayed = next;
        credentials.setVisibility(next == null ? View.VISIBLE : View.GONE);
        saved.setVisibility(next == null ? View.GONE : View.VISIBLE);
        account.setText(next == null ? "" : context.getString(R.string.steam_session_account, next.accountName()));
    }

    void setEnabled(boolean enabled) {
        user.setEnabled(enabled);
        password.setEnabled(enabled);
        remember.setEnabled(enabled);
        forget.setEnabled(enabled);
    }

    SteamLogin takeLogin() {
        if (displayed != null) {
            if (displayed.isCurrent()) return displayed;
            refresh();
            Toast.makeText(context, R.string.steam_session_sign_in_again, Toast.LENGTH_LONG).show();
            return null;
        }
        if (SteamLogin.saved(context) != null) {
            // The other screen just remembered an account. Show it before using it for a transfer.
            refresh();
            return null;
        }
        String name = user.getText().toString().trim();
        String pass = password.getText().toString();
        if (name.isEmpty() || pass.isEmpty()) {
            Toast.makeText(context, R.string.cloud_saves_need_login, Toast.LENGTH_SHORT).show();
            return null;
        }
        password.setText("");
        return SteamLogin.credentials(context, name, pass, remember.isChecked());
    }
}
