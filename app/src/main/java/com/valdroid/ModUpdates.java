package com.valdroid;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Updates of the mods installed from Thunderstore, as RimDroid checks its Workshop mods. A mod that
 * came from a Thunderstore archive knows its package ("Namespace-Name", ModManager.Mod.packageKey) and
 * its version (manifest.json); the catalog (ThunderstoreIndex, the mod managers' listing kept on the
 * phone) has every package's newest version. So the check is a comparison on the phone, no request per
 * mod: only the catalog itself is downloaded again when it is older than a day. Network: not on the
 * main thread.
 */
public final class ModUpdates {

    private ModUpdates() {}

    public enum Status {
        /** Thunderstore has a newer version. */
        UPDATE,
        /** The installed version is the newest. */
        CURRENT,
        /** Not in the catalog (removed, renamed) or no version to compare. */
        UNKNOWN
    }

    /** The answer for one mod: its status and, with UPDATE, the newer version. */
    public static final class Result {
        public final Status status;
        @Nullable public final String latest;
        public final boolean deprecated;

        Result(Status status, @Nullable String latest, boolean deprecated) {
            this.status = status; this.latest = latest; this.deprecated = deprecated;
        }
    }

    /** Whether the update check can look at this mod at all (it came from a Thunderstore archive). */
    public static boolean checkable(ModManager.Mod m) {
        return m.packageKey != null;
    }

    /**
     * The catalog by package key: the copy on the phone, downloaded again first when there is none
     * or it is older than {@code maxAgeMs} (pass Long.MAX_VALUE to keep a stale one).
     */
    public static Map<String, ThunderstoreIndex.Entry> catalog(Context ctx, long maxAgeMs) throws IOException {
        if (!ThunderstoreIndex.hasCache(ctx) || ThunderstoreIndex.age(ctx) > maxAgeMs)
            ThunderstoreIndex.refresh(ctx, null);
        return ThunderstoreIndex.byKey(ThunderstoreIndex.load(ctx));
    }

    /** Each checkable mod's status, by its id (ModManager.Mod.id). */
    public static Map<String, Result> check(List<ModManager.Mod> mods, Map<String, ThunderstoreIndex.Entry> catalog) {
        Map<String, Result> out = new HashMap<>();
        for (ModManager.Mod m : mods) {
            if (!checkable(m)) continue;
            ThunderstoreIndex.Entry e = catalog.get(m.packageKey);
            if (e == null || e.version == null || e.version.isEmpty() || m.version == null) {
                out.put(m.id(), new Result(Status.UNKNOWN, null, false));
            } else if (ThunderstoreClient.compare(e.version, m.version) > 0) {
                out.put(m.id(), new Result(Status.UPDATE, e.version, e.deprecated));
            } else {
                out.put(m.id(), new Result(Status.CURRENT, e.version, e.deprecated));
            }
        }
        return out;
    }

    /** "Namespace-Name" → the package to queue (its newest version). */
    public static ThunderstoreClient.Pkg pkg(String packageKey) {
        int dash = packageKey.indexOf('-');
        return new ThunderstoreClient.Pkg(packageKey.substring(0, dash), packageKey.substring(dash + 1), null);
    }
}
