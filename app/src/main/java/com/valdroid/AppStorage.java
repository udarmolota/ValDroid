package com.valdroid;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

public class AppStorage {
    private final String HOME_DIR_PATH;
    private final String CACHE_DIR_PATH;
    private final String LIBRARY_DIR_PATH;
    private static AppStorage singleton;

    private final Context appContext;

    private AppStorage(Context applicationContext) {
        appContext       = applicationContext;
        HOME_DIR_PATH    = applicationContext.getFilesDir().getAbsolutePath();
        CACHE_DIR_PATH   = applicationContext.getCacheDir().getAbsolutePath();
        LIBRARY_DIR_PATH = applicationContext.getApplicationInfo().nativeLibraryDir;
    }

    public static void init(Context applicationContext) {
        singleton = new AppStorage(applicationContext);
    }

    @Nullable
    public static AppStorage getSingleton() {
        return singleton;
    }

    @NonNull
    public static AppStorage requireSingleton() {
        if (singleton == null) throw new RuntimeException("AppStorage is not initialized");
        return singleton;
    }

    /** /data/data/com.valdroid/files */
    public String getHomePath() { return HOME_DIR_PATH; }

    /** /data/data/com.valdroid/cache */
    public String getCachePath() { return CACHE_DIR_PATH; }

    /**
     * ETC2 transcode cache (box64 rd_etc2_cache.c). In files/, not in the Android cache dir: the
     * system empties that under storage pressure, and losing it means a full 10+ second re-encode
     * on the next launch — so the player controls it instead (size + Clear in the settings).
     * Deliberately app-wide rather than per instance: entries are content-addressed, so every
     * instance of the same game shares them, and deleting an instance must not take them along.
     */
    public File getEtc2CacheDir() { return new File(HOME_DIR_PATH, "etc2cache"); }

    /**
     * Tell the system's media index that we just wrote {@code f} into shared storage. Everything we
     * put in Downloads is written through plain file paths (see getDownloadsDir), and the system
     * file picker lists only what the media index knows: without this, a finished backup zip
     * exists on disk but never shows in "Downloads" when adding an instance. Seen on device
     * 2026-09-21 — a 3.9 GB Valheim zip with no media row at all until it was scanned by hand.
     * Asynchronous and best-effort: a failed scan costs visibility, never the file.
     */
    public void publishToMediaIndex(File f, String mimeType) {
        if (f == null || !f.isFile()) return;
        android.media.MediaScannerConnection.scanFile(appContext,
                new String[]{ f.getAbsolutePath() }, new String[]{ mimeType }, null);
    }

    /** Native .so libs dir (ARM64, installed by APK) */
    public String getLibraryPath() { return LIBRARY_DIR_PATH; }

    // ---- Convenience helpers ----

    public String getDepsPath() {
        return HOME_DIR_PATH + "/" + C.deps.ROOT;
    }

    public String getLibsLinuxX86Path() {
        return HOME_DIR_PATH + "/" + C.deps.LIBS_LINUX_X86_64;
    }

    public String getGl4esLibsPath() {
        return HOME_DIR_PATH + "/" + C.deps.LIBS_GL4ES;
    }

    public String getZinkLibsPath() {
        return HOME_DIR_PATH + "/" + C.deps.LIBS_ZINK;
    }

    public File getInstancesDir() {
        return new File(HOME_DIR_PATH, "instances");
    }

    public File getInstanceDir(String name) {
        return new File(getInstancesDir(), name);
    }

    /** Short, always-fits default instance name (stays well under the sun_path byte budget). */
    public static final String DEFAULT_INSTANCE_NAME = "Valheim";

    /** "Valheim", or "Valheim-2"/"-3"/... — the first name with no existing instance directory.
     *  Shared by every screen that creates an instance (ZIP install and Steam download) so they
     *  pre-fill the same default. */
    public static String freeDefaultInstanceName() {
        AppStorage st = requireSingleton();
        if (!st.getInstanceDir(DEFAULT_INSTANCE_NAME).exists()) return DEFAULT_INSTANCE_NAME;
        for (int i = 2; i < 1000; i++) {
            String n = DEFAULT_INSTANCE_NAME + "-" + i;
            if (!st.getInstanceDir(n).exists()) return n;
        }
        return DEFAULT_INSTANCE_NAME;   // 1000 instances named Valheim* — practically unreachable
    }

    /**
     * Shared library for DLC and Workshop mods, in the PUBLIC Android "Download" folder
     * (/storage/emulated/0/Download/ValDroid) so the user can see/move/share/delete them with any
     * file manager — portable content, NOT tied to a single instance.
     *
     * NOTE: writing here on Android 11+ requires All-files access (MANAGE_EXTERNAL_STORAGE), granted
     * once by the user in system settings. ValDroid is sideloaded (no Play Store review), so this is
     * acceptable. DepotDownloader writes raw file paths (staging + many files), which MediaStore
     * can't model — hence the broad permission rather than the MediaStore Downloads API.
     */
    /**
     * App-private folder a Steam download of one build is made in (SteamDownloadSpike), keyed by its
     * archive tag (build&lt;id&gt; / manifest&lt;id&gt;) so stopping and starting again continues it. Deleted
     * once the build is packed into Downloads/ValDroid.
     */
    public File getGameDownloadDir(String tag) {
        return new File(new File(HOME_DIR_PATH, "game_download"), tag);
    }

    public File getDownloadsDir() {
        return new File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS), "ValDroid");
    }

    public File getDownloadDir(String name) {
        return new File(getDownloadsDir(), name);
    }

    public File getRimWorldBin(String instanceName) {
        return new File(getInstanceDir(instanceName), C.files.RIMWORLD_BIN);
    }
}
