package com.valdroid.game;

import java.nio.charset.StandardCharsets;

/**
 * Turns on Unity's Vulkan pre-transform (PlayerSettings.vulkanEnablePreTransform) in a game's
 * globalgamemanagers, in the copy the native player gets; the game's own file is not touched.
 *
 * Valheim ships with it off: the player renders landscape frames and leaves the turn to the portrait
 * display. Where the display hardware cannot turn a layer, the system does it on the GPU, a full screen
 * pass every frame. With it on, the player renders already turned (the surface's current transform).
 * OPPO Find X9 Ultra, 2026-12-30: the game layer went from ROT_90 to no transform; picture and touch right.
 *
 * A player build has no type tree, so the flag is found by the fields around it, as Unity 6000.0 writes
 * PlayerSettings (class 129):
 *   int32 vulkanNumSwapchainBuffers; bools vulkanEnableSetSRGBWrite, vulkanEnablePreTransform,
 *   vulkanEnableLateAcquireNextImage, vulkanEnableCommandBufferRecycling, loadStoreDebugModeEnabled;
 *   zeros up to the three version strings (visionOSBundleVersion, tvOSBundleVersion, bundleVersion),
 *   which start 24 bytes after the int.
 * Anything else, or more than one match, leaves the file as it is. So does VALDROID_NO_PRETRANSFORM=1
 * in the instance's launch variables (NativeEngine), for a phone where pre-rotated frames go wrong.
 */
final class PreTransform {
    private static final int PLAYER_SETTINGS = 129;
    private static final int STRINGS_AFTER_BUFFERS = 24;
    private static final int FLAG_AFTER_BUFFERS = 5;

    private PreTransform() {}

    /** Sets the flag in a whole globalgamemanagers; its offset, or -1 when the layout is not recognized. */
    static int enable(byte[] d) {
        try {
            long[] ps = playerSettings(d);
            if (ps == null) return -1;
            int start = (int) ps[0], end = (int) (ps[0] + ps[1]);
            if (start < 0 || end > d.length) return -1;
            int flag = -1;
            for (int s = start + STRINGS_AFTER_BUFFERS; s + 4 <= end; s += 4) {
                if (!versionStrings(d, start, s, end)) continue;
                int p = s - STRINGS_AFTER_BUFFERS;
                int buffers = le32(d, p);
                if (buffers < 1 || buffers > 16) continue;
                boolean ok = true;
                for (int i = p + 4; i < p + 9 && ok; i++) ok = (d[i] & 0xff) <= 1;
                for (int i = p + 9; i < s && ok; i++) ok = d[i] == 0;
                if (!ok) continue;
                if (flag >= 0) return -1; // two candidates: not sure which one
                flag = p + FLAG_AFTER_BUFFERS;
            }
            if (flag >= 0) d[flag] = 1;
            return flag;
        } catch (IndexOutOfBoundsException e) {
            return -1;
        }
    }

    // {start, size} of the PlayerSettings object: SerializedFile format 22, little-endian metadata,
    // no type tree, Unity 6000.
    private static long[] playerSettings(byte[] d) {
        if (d.length < 64 || be32(d, 8) != 22 || d[16] != 0) return null;
        long dataOffset = be64(d, 32);
        int p = 48;
        int versionStart = p;
        while (d[p] != 0) p++;
        String unity = new String(d, versionStart, p - versionStart, StandardCharsets.US_ASCII);
        if (!unity.startsWith("6000.")) return null;
        p++;
        p += 4;                              // target platform
        if (d[p++] != 0) return null;        // type tree
        int typeCount = le32(d, p); p += 4;
        if (typeCount < 0 || typeCount > 4096) return null;
        int[] classIds = new int[typeCount];
        for (int i = 0; i < typeCount; i++) {
            int classId = le32(d, p);
            p += 4 + 1 + 2;                  // class id, stripped, script type index
            if (classId == 114) p += 16;     // script id hash
            p += 16;                         // type hash
            classIds[i] = classId;
        }
        int objectCount = le32(d, p); p += 4;
        if (objectCount < 0 || objectCount > 100000) return null;
        for (int i = 0; i < objectCount; i++) {
            p = (p + 3) & ~3;
            long start = le64(d, p + 8);
            long size = le32(d, p + 16) & 0xffffffffL;
            int type = le32(d, p + 20);
            p += 24;
            if (type >= 0 && type < typeCount && classIds[type] == PLAYER_SETTINGS)
                return new long[] { dataOffset + start, size };
        }
        return null;
    }

    // Three length-prefixed printable strings in a row from s, each padded to 4 bytes from the object start.
    private static boolean versionStrings(byte[] d, int base, int s, int end) {
        for (int k = 0; k < 3; k++) {
            if (s + 4 > end) return false;
            int n = le32(d, s);
            if (n < 1 || n > 32 || s + 4 + n > end) return false;
            for (int i = s + 4; i < s + 4 + n; i++) {
                int c = d[i] & 0xff;
                if (c < 0x20 || c > 0x7e) return false;
            }
            s = base + ((s - base + 4 + n + 3) & ~3);
        }
        return true;
    }

    private static int le32(byte[] d, int o) {
        return (d[o] & 0xff) | ((d[o + 1] & 0xff) << 8) | ((d[o + 2] & 0xff) << 16) | ((d[o + 3] & 0xff) << 24);
    }

    private static long le64(byte[] d, int o) {
        return (le32(d, o) & 0xffffffffL) | ((long) le32(d, o + 4) << 32);
    }

    private static int be32(byte[] d, int o) {
        return ((d[o] & 0xff) << 24) | ((d[o + 1] & 0xff) << 16) | ((d[o + 2] & 0xff) << 8) | (d[o + 3] & 0xff);
    }

    private static long be64(byte[] d, int o) {
        return ((long) be32(d, o) << 32) | (be32(d, o + 4) & 0xffffffffL);
    }
}
