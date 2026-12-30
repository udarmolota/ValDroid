package com.valdroid.game;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unity players the APK carries besides its own ("player kits", tools/unity-native/build_player_kit.sh),
 * so one APK runs game builds made with different Unity versions. A kit lives in assets/unity_kits/
 * &lt;unity version&gt;/ and is copied out once per install, as Zomdroid does with its JREs:
 *   classes.dex  Unity's Java side and NativeUnityActivity compiled against it;
 *   lib/         libmain.so, libunity.so;
 *   bin/Data/    the player's own data files;
 *   Managed/     the engine assemblies the player runs with.
 * The launch names the kit's folder in the intent (EXTRA_KIT) and PlayerKitComponentFactory creates the
 * activity from the kit's class loader, in the game's process.
 */
public final class PlayerKits {
    private static final String TAG = "ValDroid/PlayerKits";
    private static final String ASSETS = "unity_kits";
    /** Intent extra: the extracted kit folder the activity comes from; absent = the APK's own player. */
    public static final String EXTRA_KIT = "valdroid.playerKit";
    private static final Pattern RELEASE = Pattern.compile("(\\d{4}\\.\\d+\\.\\d+)[abfp]\\d+");

    private PlayerKits() {}

    /** The kit's Unity version (its folder name) for a game made with {@code gameUnity}, else null. */
    @Nullable
    public static String kitFor(Context context, @Nullable String gameUnity) {
        if (gameUnity == null) return null;
        try {
            String[] kits = context.getAssets().list(ASSETS);
            if (kits == null) return null;
            for (String kit : kits)
                if (release(kit).equals(release(gameUnity))) return kit;
        } catch (IOException e) {
            Log.w(TAG, "kits not listed", e);
        }
        return null;
    }

    private static String release(String version) {
        Matcher m = RELEASE.matcher(version);
        return m.find() ? m.group(1) : version;
    }

    /** The kit copied out of the APK (once per install: the stamp is the APK's update time). */
    public static File extract(Context context, String kit, long apkStamp) throws IOException {
        File dir = new File(context.getFilesDir(), ASSETS + "/" + kit);
        File stamp = new File(dir, ".stamp");
        if (apkStamp != 0 && String.valueOf(apkStamp).equals(readText(stamp))) return dir;
        deleteTree(dir);
        if (!dir.mkdirs()) throw new IOException("cannot create " + dir);
        int files = copyTree(context.getAssets(), ASSETS + "/" + kit, dir);
        linkApkLibraries(context, new File(dir, "lib"));
        // Android 14 refuses to load a dex file the app can still write.
        File dex = new File(dir, "classes.dex");
        if (!dex.isFile()) throw new IOException("kit " + kit + " has no classes.dex");
        if (!dex.setReadOnly()) throw new IOException("cannot make " + dex + " read-only");
        try (OutputStream out = new FileOutputStream(stamp)) {
            out.write(String.valueOf(apkStamp).getBytes());
        }
        Log.i(TAG, "extracted kit " + kit + ": " + files + " files");
        return dir;
    }

    /**
     * Unity loads its libraries by full path from one folder (the activity's nativeLibraryDir, which is
     * the kit's lib/ for a kit): every other library of the APK (il2mono as libil2cpp.so, Party, our
     * shims) gets a link there. The APK's folder moves with every install, as does this extraction.
     */
    private static void linkApkLibraries(Context context, File kitLib) throws IOException {
        File[] apkLibs = new File(context.getApplicationInfo().nativeLibraryDir).listFiles();
        if (apkLibs == null) throw new IOException("APK libraries not listed");
        int links = 0;
        for (File lib : apkLibs) {
            File link = new File(kitLib, lib.getName());
            if (link.exists()) continue;   // the kit's own libmain/libunity
            try {
                android.system.Os.symlink(lib.getAbsolutePath(), link.getAbsolutePath());
                links++;
            } catch (android.system.ErrnoException e) {
                throw new IOException("cannot link " + lib.getName() + ": " + e.getMessage());
            }
        }
        Log.i(TAG, "linked " + links + " APK libraries into " + kitLib);
    }

    private static int copyTree(AssetManager assets, String path, File to) throws IOException {
        String[] kids = assets.list(path);
        if (kids == null || kids.length == 0) {
            try (InputStream in = assets.open(path); OutputStream out = new FileOutputStream(to)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return 1;
        }
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("cannot create " + to);
        int count = 0;
        for (String kid : kids) count += copyTree(assets, path + "/" + kid, new File(to, kid));
        return count;
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    @Nullable
    private static String readText(File f) {
        if (!f.isFile()) return null;
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[64];
            int n = in.read(b);
            return n > 0 ? new String(b, 0, n).trim() : null;
        } catch (IOException e) {
            return null;
        }
    }
}
