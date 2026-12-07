package com.valdroid.game;

import androidx.annotation.Nullable;

import com.valdroid.BuildConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Unity version a game build was made with, read from its data before the native engine starts.
 * The native engine is Unity's own Android player, and a player opens only the data of its own Unity
 * (Valheim's November 2026 update moved from 6000.0.75f1 to 6000.0.85f, and the 75f1 player stopped
 * with "Unable to initialize Unity engine"). This APK carries one player (BuildConfig.UNITY_PLAYER:
 * the "current" or the "legacy" flavor), so a game made with another Unity is told apart up front.
 */
public final class GameUnityVersion {

    private GameUnityVersion() {}

    /** "6000.0.85f1" and the like; the patch number and its letter build are what must agree. */
    private static final Pattern VERSION = Pattern.compile("(\\d{4}\\.\\d+\\.\\d+)[abfp]\\d+");

    /**
     * The Unity version written at the top of the game's globalgamemanagers (any "*_Data" folder of the
     * instance), e.g. "6000.0.85f1"; null when it cannot be read.
     */
    @Nullable
    public static String of(File gameDir) {
        File[] kids = gameDir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (!k.isDirectory() || !k.getName().endsWith("_Data")) continue;
            File ggm = new File(k, "globalgamemanagers");
            if (!ggm.isFile()) continue;
            byte[] head = new byte[4096];
            int n;
            try (InputStream in = new FileInputStream(ggm)) {
                n = in.read(head);
            } catch (Exception e) {
                return null;
            }
            if (n <= 0) return null;
            Matcher m = VERSION.matcher(new String(head, 0, n, StandardCharsets.ISO_8859_1));
            return m.find() ? m.group() : null;
        }
        return null;
    }

    /** "6000.0.85" of "6000.0.85f1": a player opens data of its own year.minor.patch. */
    private static String release(String version) {
        Matcher m = VERSION.matcher(version);
        return m.find() ? m.group(1) : version;
    }

    /** Whether this APK's native engine can open a game made with {@code gameVersion}. */
    public static boolean matchesPlayer(String gameVersion) {
        return release(gameVersion).equals(release(BuildConfig.UNITY_PLAYER));
    }

    /** -1 when the game is older than this APK's player, 1 when newer, 0 when it matches. */
    public static int compareToPlayer(String gameVersion) {
        String[] a = release(gameVersion).split("\\."), b = release(BuildConfig.UNITY_PLAYER).split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? parse(a[i]) : 0, y = i < b.length ? parse(b[i]) : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static int parse(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }
}
