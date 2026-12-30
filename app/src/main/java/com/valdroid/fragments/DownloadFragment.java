package com.valdroid.fragments;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.ScrollingMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.valdroid.R;
import com.valdroid.SteamAnonModDownloader;
import com.valdroid.SteamDownloadSpike;
import com.valdroid.SteamDownloadState;
import com.valdroid.SteamLogin;
import com.valdroid.StorageAccess;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * "Download game (Steam)" screen — front-end for the in-app Steam downloader (SteamDownloadSpike).
 * One page, two tabs sharing the Steam login + console log:
 *   • Game — downloads a build of Valheim into Downloads/ValDroid/Valheim_&lt;build&gt;.zip (none if that
 *     archive is already there); "Create instance" installs an instance from such an archive.
 *   • Mods — Workshop (anonymous) — coming soon.
 * Shares the optional saved Steam session with Steam Cloud.
 */
public class DownloadFragment extends Fragment implements SteamDownloadState.View {

    private final Handler mainH = new Handler(Looper.getMainLooper());

    private EditText etManifest, etModsIds, etModsBrowserId;
    private SteamLoginPanel steamLogin;
    /** Download the build known to run on ValDroid (ticked by default) instead of Steam's newest. */
    private CheckBox cbKnownGood;
    private Button btnStart, btnModsStart, btnModsBrowser, btnCancel, btnCreateInstance;
    private ProgressBar progress;
    private TextView tvStatus;
    private View blockLogin, sectionGame, sectionMods, sectionModsBrowser, tvLoginNote, btnInstallContent;
    private android.content.Context appCtx;   // for the keep-alive service (valid even if detached)

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_download, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        appCtx = requireContext().getApplicationContext();
        steamLogin = new SteamLoginPanel(v);
        etManifest = v.findViewById(R.id.et_dl_manifest);
        cbKnownGood = v.findViewById(R.id.cb_dl_known_good);
        btnStart   = v.findViewById(R.id.btn_dl_start);
        etModsIds  = v.findViewById(R.id.et_mods_ids);
        btnModsStart = v.findViewById(R.id.btn_mods_start);
        etModsBrowserId = v.findViewById(R.id.et_mods_browser_id);
        btnModsBrowser = v.findViewById(R.id.btn_mods_browser);
        progress   = v.findViewById(R.id.progress_dl);
        tvStatus   = v.findViewById(R.id.tv_dl_status);
        blockLogin  = v.findViewById(R.id.block_login);
        sectionGame = v.findViewById(R.id.section_game);
        sectionMods = v.findViewById(R.id.section_mods);
        sectionModsBrowser = v.findViewById(R.id.section_mods_browser);
        tvLoginNote = v.findViewById(R.id.tv_login_note);

        btnInstallContent = v.findViewById(R.id.btn_install_content);
        btnCancel = v.findViewById(R.id.btn_dl_cancel);
        btnCreateInstance = v.findViewById(R.id.btn_dl_create_instance);
        btnCreateInstance.setOnClickListener(view -> createInstance());
        tvStatus.setMovementMethod(new ScrollingMovementMethod());   // make the log area scrollable
        btnStart.setOnClickListener(view -> startGame());
        btnModsStart.setOnClickListener(view -> startMods());
        btnModsBrowser.setOnClickListener(view -> openModInBrowser());
        btnCancel.setOnClickListener(view -> confirmCancel());
        btnInstallContent.setOnClickListener(view ->
                androidx.navigation.Navigation.findNavController(view).navigate(R.id.action_open_install));

        // Game / Mods selector → swap the visible section. The login block is for Game (mods download
        // anonymously), and "install downloaded content" is for Mods only (Game makes an instance directly).
        com.google.android.material.button.MaterialButtonToggleGroup toggle =
                v.findViewById(R.id.toggle_dl_type);
        toggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            boolean game = checkedId == R.id.btn_type_game;
            boolean mods = checkedId == R.id.btn_type_mods;
            sectionGame.setVisibility(game ? View.VISIBLE : View.GONE);
            sectionMods.setVisibility(mods ? View.VISIBLE : View.GONE);
            sectionModsBrowser.setVisibility(mods ? View.VISIBLE : View.GONE);
            // Login (and its privacy preamble) is needed for the game; mods download anonymously.
            blockLogin.setVisibility(mods ? View.GONE : View.VISIBLE);
            tvLoginNote.setVisibility(mods ? View.GONE : View.VISIBLE);
            btnInstallContent.setVisibility(game ? View.GONE : View.VISIBLE);
        });
        toggle.check(R.id.btn_type_game);   // default to Game
        // Valheim has no Steam Workshop mods: the Mods tab (RimDroid's anonymous Workshop download) and
        // its "install downloaded content" button, which opens RimWorld's installer asking for
        // About/About.xml, only sent players the wrong way (2026-09-27). Valheim mods are installed on
        // the Mods screen from the side menu, so the selector stays on Game and is hidden.
        toggle.setVisibility(View.GONE);

        // Re-attach to a download already running in the background (the worker thread outlives this
        // fragment via SteamDownloadState), restoring the log + progress + "busy" state on return.
        SteamDownloadState st = SteamDownloadState.get();
        st.setView(this);
        tvStatus.setText(st.getLog());
        scrollLogToBottom();
        boolean busy = st.isDownloading();
        setControlsEnabled(!busy);
        btnCancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        refreshCreateInstance();
        if (busy) {
            progress.setVisibility(View.VISIBLE);
            if (st.isIndeterminate() || st.getPercent() < 0) {
                progress.setIndeterminate(true);
            } else {
                progress.setIndeterminate(false);
                progress.setProgress(st.getPercent());
            }
        } else {
            progress.setVisibility(View.GONE);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (steamLogin != null) steamLogin.refresh();
    }

    @Override
    public void onDestroyView() {
        SteamDownloadState.get().clearView(this);
        steamLogin = null;
        super.onDestroyView();
    }

    // ---- Game ----
    private void startGame() {
        if (SteamDownloadState.get().isDownloading()) return;
        // The game is packed into the public Download folder, and a build already there is looked
        // up there: All-files access on Android 11+.
        if (!ensureAllFilesAccess(R.string.download_storage_game)) return;
        SteamLogin login = steamLogin.takeLogin();
        if (login == null) return;

        long manifestId = 0L;   // 0 = the newest public build
        try {
            String mt = text(etManifest);
            if (!mt.isEmpty()) manifestId = Long.parseLong(mt);
        } catch (NumberFormatException ignored) { /* blank/invalid → default */ }

        SteamDownloadState st = SteamDownloadState.get();
        // A manifest typed by hand wins; otherwise the box picks the build known to run on ValDroid.
        SteamDownloadSpike dl = new SteamDownloadSpike(login, /* manifestOnly */ false, manifestId, st)
                .knownGoodBuild(cbKnownGood != null && cbKnownGood.isChecked());
        // The backup archive is packed after the bar hits 100%, and that step is long enough that
        // people close the app thinking it hung. Say so before they start waiting.
        st.onProgress(getString(R.string.download_backup_note));
        st.begin(appCtx, null);          // no instance yet: the install from the archive sets the driver
        st.setActive(dl);
        beginUi();
        new Thread(dl, "rd-download").start();
    }

    // ---- Mods (by Workshop ID) — ANONYMOUS, no login. We resolve each item's owning game
    //      (consumer_app_id) ourselves, so this works for ANY public Workshop item, not just
    //      RimWorld. Items that require ownership fall back to the browser/ggntw option below. ----
    private void startMods() {
        if (SteamDownloadState.get().isDownloading()) return;
        List<Long> ids = new ArrayList<>();
        for (String tok : text(etModsIds).split("[\\s,]+")) {
            if (tok.isEmpty()) continue;
            try { ids.add(Long.parseLong(tok)); }
            catch (NumberFormatException ignored) { /* skip non-numeric */ }
        }
        if (ids.isEmpty()) {
            Toast.makeText(requireContext(), "Enter a Workshop ID (the number from the URL)", Toast.LENGTH_SHORT).show();
            return;
        }

        // Mods zip into the public /Download folder → needs All-files access on Android 11+.
        if (!ensureAllFilesAccess(R.string.download_storage_mods)) return;

        SteamDownloadState st = SteamDownloadState.get();
        SteamAnonModDownloader dl = new SteamAnonModDownloader(ids, st);
        st.begin(appCtx, null);
        st.setActive(dl);
        beginUi();
        new Thread(dl, "rd-anon-mod").start();
    }

    private void confirmCancel() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                .setMessage(R.string.download_cancel_confirm)
                .setPositiveButton(R.string.download_cancel, (d, w) -> SteamDownloadState.get().cancel())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---- Mods without login: ask the ggntw.com third-party service for a download link, open it in the
    //      browser (same approach as Zomdroid). The user downloads the .zip there, then Installs it. ----
    private void openModInBrowser() {
        final String id = text(etModsBrowserId);
        if (id.isEmpty()) {
            Toast.makeText(requireContext(), "Enter a Workshop ID", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(requireContext(), "Requesting download link…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String resultUrl = null, err = null;
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL("https://api.ggntw.com/steam.request").openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                conn.setRequestProperty("Origin", "https://ggntw.com");
                conn.setRequestProperty("Referer", "https://ggntw.com/");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setDoOutput(true);
                String body = new org.json.JSONObject().put("url",
                        "https://steamcommunity.com/sharedfiles/filedetails/?id=" + id).toString();
                conn.getOutputStream().write(body.getBytes("UTF-8"));
                int code = conn.getResponseCode();
                java.io.InputStream is = code == 200 ? conn.getInputStream() : conn.getErrorStream();
                java.util.Scanner sc = new java.util.Scanner(is).useDelimiter("\\A");
                String resp = sc.hasNext() ? sc.next() : "";
                sc.close();
                conn.disconnect();
                if (resp.startsWith("http")) {
                    resultUrl = resp.trim();
                } else {
                    try {
                        org.json.JSONObject o = new org.json.JSONObject(resp);
                        resultUrl = o.optString("url", o.optString("link", null));
                    } catch (Exception ignored) {}
                }
                if (resultUrl == null || resultUrl.isEmpty()) err = "service returned: " + resp;
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String fUrl = resultUrl, fErr = err;
            mainH.post(() -> {
                if (!isAdded()) return;
                if (fUrl != null && !fUrl.isEmpty()) {
                    try {
                        startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(fUrl)));
                    } catch (Exception e) {
                        Toast.makeText(requireContext(), "Can't open browser: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                } else {
                    Toast.makeText(requireContext(), "Download link failed — " + (fErr != null ? fErr : "no link"),
                            Toast.LENGTH_LONG).show();
                }
            });
        }, "rd-ggntw").start();
    }

    // ---- shared ----

    /** True with All-files access; otherwise explains why ({@code why}) and offers the setting. */
    private boolean ensureAllFilesAccess(int why) {
        if (StorageAccess.hasAllFilesAccess()) return true;
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.download_storage_title)
                .setMessage(why)
                .setPositiveButton(R.string.download_storage_grant,
                        (d, w) -> StorageAccess.requestAllFilesAccess(requireActivity()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        return false;
    }

    /**
     * Valheim archives in Downloads/ValDroid, newest first: the ones the downloader makes
     * (Valheim_build&lt;id&gt;.zip, Valheim_manifest&lt;id&gt;.zip) and any other Valheim*.zip put there. One
     * still being packed (.zip.part) is not a .zip yet.
     */
    private static List<java.io.File> gameArchives() {
        List<java.io.File> out = new ArrayList<>();
        java.io.File[] files = com.valdroid.AppStorage.requireSingleton().getDownloadsDir().listFiles();
        if (files == null) return out;
        for (java.io.File f : files) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (f.isFile() && n.startsWith("valheim") && n.endsWith(".zip")) out.add(f);
        }
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    /** "Create instance" is there whenever an archive is, as on Zomdroid, also after a restart. */
    private void refreshCreateInstance() {
        if (btnCreateInstance == null) return;
        boolean show = !SteamDownloadState.get().isDownloading() && !gameArchives().isEmpty();
        btnCreateInstance.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** The install screen with an archive already chosen; with several, which one first. */
    private void createInstance() {
        List<java.io.File> zips = gameArchives();
        if (zips.isEmpty()) { refreshCreateInstance(); return; }
        if (zips.size() == 1) { openInstall(zips.get(0)); return; }
        String[] names = new String[zips.size()];
        for (int i = 0; i < names.length; i++) {
            java.io.File z = zips.get(i);
            names[i] = getString(R.string.download_archive_item, z.getName(), z.length() / (1024 * 1024));
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.download_pick_archive)
                .setItems(names, (d, which) -> openInstall(zips.get(which)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openInstall(java.io.File zip) {
        if (!isAdded() || getView() == null) return;
        Bundle b = new Bundle();
        b.putString(NewInstanceFragment.ARG_PRESELECTED_FILE, zip.getAbsolutePath());
        androidx.navigation.Navigation.findNavController(requireView())
                .navigate(R.id.action_install_instance, b);
    }

    private void beginUi() {
        setControlsEnabled(false);
        btnCancel.setVisibility(View.VISIBLE);
        if (btnCreateInstance != null) btnCreateInstance.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);   // until the first real percent arrives
        tvStatus.setText("");              // SteamDownloadState already cleared its log buffer in begin()
    }

    /** Enable/disable the start controls (everything except Cancel) while a download runs. */
    private void setControlsEnabled(boolean enabled) {
        if (btnStart != null) btnStart.setEnabled(enabled);
        if (btnModsStart != null) btnModsStart.setEnabled(enabled);
        if (btnModsBrowser != null) btnModsBrowser.setEnabled(enabled);
        if (steamLogin != null) steamLogin.setEnabled(enabled);
        if (etManifest != null) etManifest.setEnabled(enabled);
        if (cbKnownGood != null) cbKnownGood.setEnabled(enabled);
        if (etModsIds != null) etModsIds.setEnabled(enabled);
    }

    // ---- SteamDownloadState.View (callbacks already posted to the main thread by the state) ----
    @Override
    public void onLog(CharSequence fullLog) {
        if (tvStatus == null) return;
        tvStatus.setText(fullLog);
        scrollLogToBottom();
    }

    @Override
    public void onPercent(int percent, boolean indeterminate) {
        if (progress == null) return;
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(indeterminate);
        if (!indeterminate) progress.setProgress(Math.max(0, Math.min(100, percent)));
    }

    @Override
    public void onFinished(String message) {
        if (steamLogin != null) steamLogin.refresh();
        setControlsEnabled(true);
        if (progress != null) progress.setVisibility(View.GONE);
        if (btnCancel != null) btnCancel.setVisibility(View.GONE);
        refreshCreateInstance();
        if (isAdded()) {
            Toast.makeText(requireContext().getApplicationContext(), message, Toast.LENGTH_LONG).show();
        }
        // The worker already applied the recommendation, even if this fragment was detached when
        // the download finished. Here we only show its one-time explanation.
        com.valdroid.GpuDriverAdvisor.Result driver = SteamDownloadState.get().takeDriverResult();
        if (driver != null && driver.applied && driver.mobileGlues && isAdded()) showDriverResult(driver);
    }

    @Override
    public CompletableFuture<String> requestSteamGuardCode(boolean prevWrong, String email) {
        final CompletableFuture<String> fut = new CompletableFuture<>();
        mainH.post(() -> {
            if (!isAdded()) { fut.complete(""); return; }
            final EditText etCode = new EditText(requireActivity());
            etCode.setHint(email != null ? ("Code emailed to " + email) : "Steam Guard code");
            etCode.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                    .setTitle(prevWrong ? "Code incorrect — try again" : "Enter Steam Guard code")
                    .setView(etCode)
                    .setCancelable(false)
                    .setPositiveButton("OK", (d, w) -> fut.complete(etCode.getText().toString().trim()))
                    .show();
        });
        return fut;
    }

    /** Off-thread GPU detect → set the instance's recommended driver → inform the user. */
    private void showDriverResult(com.valdroid.GpuDriverAdvisor.Result r) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.renderer_default_title)
                .setMessage(R.string.renderer_default_msg)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void scrollLogToBottom() {
        if (tvStatus == null) return;
        android.text.Layout layout = tvStatus.getLayout();
        if (layout != null) {
            int y = layout.getLineTop(tvStatus.getLineCount()) - tvStatus.getHeight();
            tvStatus.scrollTo(0, Math.max(0, y));
        }
    }

    private static String text(EditText e) {
        return e.getText() == null ? "" : e.getText().toString().trim();
    }
}
