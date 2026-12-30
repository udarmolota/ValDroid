package com.valdroid;

import android.content.SharedPreferences;

import com.valdroid.LauncherPreferences.Renderer;
import com.valdroid.LauncherPreferences.VulkanDriverOption;

import java.io.File;
import java.util.List;

/**
 * Per-instance launch settings: renderer, Vulkan driver, debug, compatibility mode. Each instance
 * keeps its own (e.g. one instance on the System driver, another on Turnip; debug only on a test
 * instance). Stored in the shared prefs under an {@code inst:<name>:} prefix.
 *
 * Defaults fall back to the corresponding GLOBAL {@link LauncherPreferences} value, so existing
 * single-instance users keep their current setup on first run after the per-instance migration, and
 * brand-new instances start from the same sane defaults (ZINK_ZFA + System driver + debug off).
 *
 * Render scale and the on-screen controls layout remain GLOBAL (read by GameActivity / the controls
 * editor, which aren't instance-scoped) — by design.
 */
public class InstanceSettings {

    private final SharedPreferences p;
    private final String pfx;
    private final LauncherPreferences global;
    private final String instanceName;

    public InstanceSettings(String instanceName) {
        this.instanceName = instanceName;
        global = LauncherPreferences.requireSingleton();
        p = global.getSharedPrefs();
        pfx = "inst:" + instanceName + ":";
    }

    // --- Renderer ---
    public Renderer getRenderer() {
        String def = global.getRenderer().name();
        try { return Renderer.valueOf(p.getString(pfx + "renderer", def)); }
        catch (Exception e) { return Renderer.MOBILEGLUES; }
    }

    public void setRenderer(Renderer r) {
        p.edit().putString(pfx + "renderer", r.name()).apply();
    }

    // --- Vulkan driver (.so file name; "" = System / phone driver) ---
    public String getVulkanDriverSo() {
        return p.getString(pfx + "driver_so", global.getVulkanDriverSo());
    }

    public void setVulkanDriverSo(String soName) {
        p.edit().putString(pfx + "driver_so", soName).apply();
    }

    /** True if this instance has its OWN driver choice stored (vs. inheriting the global default). */
    public boolean hasExplicitDriver() {
        return p.contains(pfx + "driver_so");
    }

    /** Index of the selected driver in {@link LauncherPreferences#VULKAN_DRIVERS} (0 if unknown). */
    public int getVulkanDriverIndex() {
        String so = getVulkanDriverSo();
        List<VulkanDriverOption> drivers = LauncherPreferences.VULKAN_DRIVERS;
        for (int i = 0; i < drivers.size(); i++) {
            if (drivers.get(i).soName.equals(so)) return i;
        }
        return 0;
    }

    // --- Debug ---
    // Debug is a throwaway diagnostic (extra box64 logging), NOT something to inherit: new
    // instances always start with it OFF, regardless of the (now-vestigial) global debug flag.
    // Inheriting global.isDebug() used to turn debug ON for every new instance when the global
    // flag was left enabled from the old global-settings design — which slowed launches.
    public boolean isDebug() {
        return p.getBoolean(pfx + "debug", false);
    }

    public void setDebug(boolean v) {
        p.edit().putBoolean(pfx + "debug", v).apply();
    }

    // --- Drag-to-pan (move the camera by dragging the map with a finger). Default OFF (changed
    // 2026-07-23): with it on, a stray drag on the bare map moves the camera when the user meant to
    // tap; opt-in for those who want it. ---
    /**
     * Always off since 2026-09-21, and gone from the settings: drag-to-pan is RimWorld's map
     * camera (a finger drag presses the arrow keys). Valheim has no such camera, and a swipe
     * should not press keys.
     */
    public boolean isDragPan() {
        return false;
    }

    public void setDragPan(boolean v) {
        p.edit().putBoolean(pfx + "drag_pan", v).apply();
    }

    // --- Mirrored (180°-rotated) landscape. Still a FIXED orientation, just the opposite one:
    // a USB-C gamepad cradle holds the phone in one physical pose, which may be the reverse of ours,
    // making the game unplayable for those users. Deliberately NOT sensor-based — free rotation
    // re-exposes the flip-induced resolution drift (each flip fires surfaceChanged and could leave
    // the game stuck in a stretched menu), which is why GameActivity pins a single landscape. ---
    public boolean isReverseLandscape() {
        return p.getBoolean(pfx + "reverse_landscape", false);
    }

    public void setReverseLandscape(boolean v) {
        p.edit().putBoolean(pfx + "reverse_landscape", v).apply();
    }

    // --- Keep the game running while the app is not visible. Default OFF = pause: the game runs
    // in-process and knows nothing about Android's lifecycle, so with the screen off it kept
    // simulating, rendering and playing music (dead character, hot phone, drained battery on
    // return). GameActivity.onStop holds its frame and silences the audio unless this is on.
    // Someone hosting a world for friends (a paused host freezes everyone) turns it on. ---
    public boolean isKeepRunningInBackground() {
        return p.getBoolean(pfx + "keep_running_bg", false);
    }

    public void setKeepRunningInBackground(boolean v) {
        p.edit().putBoolean(pfx + "keep_running_bg", v).apply();
    }

    // --- Gyroscope aim (controls.GyroAim): while Attack is held, turning the phone turns the camera.
    // Off by default; read when the game comes on screen. ---
    public boolean isGyroAim() {
        return p.getBoolean(pfx + "gyro_aim", false);
    }

    public void setGyroAim(boolean v) {
        p.edit().putBoolean(pfx + "gyro_aim", v).apply();
    }

    public float getGyroSensitivity() {
        return p.getFloat(pfx + "gyro_sensitivity", com.valdroid.controls.GyroAim.SENSITIVITY_DEFAULT);
    }

    public void setGyroSensitivity(float v) {
        p.edit().putFloat(pfx + "gyro_sensitivity", v).apply();
    }

    public boolean isGyroInvertX() {
        return p.getBoolean(pfx + "gyro_invert_x", false);
    }

    public void setGyroInvertX(boolean v) {
        p.edit().putBoolean(pfx + "gyro_invert_x", v).apply();
    }

    public boolean isGyroInvertY() {
        return p.getBoolean(pfx + "gyro_invert_y", false);
    }

    public void setGyroInvertY(boolean v) {
        p.edit().putBoolean(pfx + "gyro_invert_y", v).apply();
    }

    // --- A fixed monitor resolution instead of filling the screen, letterboxed with black margins.
    // Asked for by players coming from PC emulators, who wanted 720p specifically. Both modes keep
    // 720 lines (our readability floor) and differ only in shape: 16:9 suits ordinary phones, 4:3
    // suits near-square foldables, where 16:9 would waste a third of the screen. Fewer pixels than
    // any device-relative preset, and the margins give the on-screen buttons somewhere to sit that
    // isn't on top of the map. Overrides the render-scale setting while on. Default OFF. ---
    public static final int FIXED_NONE = 0, FIXED_720_16_9 = 1, FIXED_720_4_3 = 2;

    // --- Native engine, in-game interface size (percent of the game's own interface scale): the
    // screens seen while playing (HUD, enemies, messages, chat, texts) beyond the game's slider, which
    // stops at 115%. Menus keep the slider's size. 100 = as the game draws it (bridge HudScale.cs). ---
    public static final int[] HUD_SCALES = { 100, 125, 150, 175 };

    public int getHudScale() {
        return p.getInt(pfx + "hud_scale", 100);
    }

    public void setHudScale(int percent) {
        p.edit().putInt(pfx + "hud_scale", percent).apply();
    }

    // --- Native engine, Vulkan compatibility: Unity without secondary command buffers
    // (-vulkan-disable-secondary-commandbuffers). Auto = on for the GPUs known to lose the device on
    // them (NativeEngine.needsVulkanCompat: the Mali-G615); On is the way out for another GPU.
    // VALDROID_NO_SECONDARY_CMDBUFFERS=0/1 in the environment field still overrides both. ---
    public static final int VK_COMPAT_AUTO = 0, VK_COMPAT_ON = 1, VK_COMPAT_OFF = 2;

    public int getVulkanCompat() {
        return p.getInt(pfx + "vk_compat", VK_COMPAT_AUTO);
    }

    public void setVulkanCompat(int mode) {
        p.edit().putInt(pfx + "vk_compat", mode).apply();
    }

    public int getFixedResMode() {
        return p.getInt(pfx + "fixed_res", FIXED_NONE);
    }

    public void setFixedResMode(int mode) {
        p.edit().putInt(pfx + "fixed_res", mode).apply();
    }

    // --- Frame-rate cap (0 = uncapped, else 30/60…). RimWorld is CPU-bound under emulation, so
    // capping the render rate evens out the FPS swings AND frees CPU for the simulation → steadier,
    // often higher TPS. Default 0 (uncapped). ---
    /**
     * Frame-rate MODE (FpsPlanner.OFF / ECONOMY / BALANCED / SMOOTH); the concrete number is picked
     * per screen at launch by FpsPlanner. Default OFF: testers first want to see their maximum.
     * An older fixed cap maps over: 30 -> Economy, 60 -> Smooth.
     */
    public int getFpsMode() {
        if (p.contains(pfx + "fps_mode")) return p.getInt(pfx + "fps_mode", FpsPlanner.OFF);
        int old = p.getInt(pfx + "fps_cap", 0);
        return old == 30 ? FpsPlanner.ECONOMY : old == 60 ? FpsPlanner.SMOOTH : FpsPlanner.OFF;
    }

    public void setFpsMode(int mode) {
        p.edit().putInt(pfx + "fps_mode", mode).apply();
    }

    /** Old fixed cap (0 / 30 / 60), still read by getFpsMode() for installs that set it. */
    public int getFpsCap() {
        return p.getInt(pfx + "fps_cap", 0);
    }

    public void setFpsCap(int fps) {
        p.edit().putInt(pfx + "fps_cap", fps).apply();
    }

    // --- Texture compression tier. The box64 GL shim drops top mip level(s) of big mipped 2D
    // textures — no recompression, the game already ships every smaller mip. Measured on a 5-DLC
    // 1.6 colony (peak of simultaneously live textures, ~500 MB unshrunk):
    //   NONE  — every big texture halved. The baseline everyone gets; visually indistinguishable.
    //   LOW   — plus quarter for >=4096 (the transient bake giants): ~349 MB saved with only 6
    //           textures deep-shifted; item/plant atlases stay at half.
    //   ULTRA — quarter from >=2048 too (36 textures, ~398 MB): the last ~50 MB and slightly more
    //           FPS (those atlases are sampled every frame), at the cost of blurry vegetation.
    // Pawn/animal atlases are FBO render targets — never touched at any tier. New pref key: the
    // old "tex_shrink" was a boolean, reading it as an int would throw. ---
    public static final int TEX_NONE = 0, TEX_LOW = 1, TEX_ULTRA = 2;

    /**
     * Always ULTRA since 2026-09-21: the choice was taken out of the UI. Switching tiers made no
     * difference anyone could feel in play, and one fixed value is one less thing to get wrong. The
     * stored value is ignored rather than migrated, so bringing the chooser back is a one-line
     * change.
     */
    public int getTexTier() {
        return TEX_ULTRA;
    }

    public void setTexTier(int tier) {
        p.edit().putInt(pfx + "tex_tier", tier).apply();
    }

    /**
     * Graphics preset written into the game's own settings before launch (see
     * ValheimInstanceSetup.applyGraphicsPreset). Valheim's own presets are built for a PC: even
     * "Very low" leaves on what costs the most under emulation (tessellation, shadows, draw
     * distance). KEEP = do not touch the game's settings at all. MINIMAL = Very low at a lower 3D
     * resolution, pixelated; in the native engine it also cuts what the game's settings cannot (see
     * isGraphicsMinimal).
     */
    public static final int GFX_KEEP = 0, GFX_LOW = 1, GFX_ULTRA = 2, GFX_MINIMAL = 3;

    /**
     * The graphics profile to write into the game on the NEXT launch, once — GFX_KEEP when there is
     * nothing to write. This replaced "stamp the preset on every launch", which silently undid
     * whatever the player changed in game.
     *
     * With no stored value: an instance whose game has never saved graphics settings starts on a
     * profile picked for its engine without anyone opening the settings: on the native engine
     * GFX_MINIMAL only on a GPU too weak for it (GpuInfo.isWeakForNativeEngine), GFX_LOW elsewhere;
     * GFX_ULTRA (Very low, tuned for emulation) on the box64 engines.
     * One whose game has saved them gets GFX_KEEP — it was played before. "Has saved them" is
     * decided by the GraphicsQualityMode key, NOT by the settings file existing: our own install
     * step creates that file, which made every new instance look played (see
     * ValheimInstanceSetup.hasGameGraphicsSettings).
     */
    public int getGraphicsPending() {
        if (p.contains(pfx + "gfx_pending")) return p.getInt(pfx + "gfx_pending", GFX_KEEP);
        java.io.File dir = com.valdroid.AppStorage.requireSingleton().getInstanceDir(instanceName);
        if (com.valdroid.ValheimInstanceSetup.hasGameGraphicsSettings(dir)) return GFX_KEEP;
        if (!isNativeEngine()) return GFX_ULTRA;
        return com.valdroid.GpuInfo.query().isWeakForNativeEngine() ? GFX_MINIMAL : GFX_LOW;
    }

    public void setGraphicsPending(int preset) {
        p.edit().putInt(pfx + "gfx_pending", preset).apply();
    }

    /**
     * Whether the last profile pressed was Minimal. Unlike the profile itself (written into the game
     * once) this lasts: the native engine then also runs with textures 4x smaller and without realtime
     * shadows, on every launch, until another profile is pressed or the player changes graphics in
     * game (NativeEngine.applyGameSettings): then the player's own settings are in charge.
     */
    public boolean isGraphicsMinimal() {
        return p.getBoolean(pfx + "gfx_minimal", false);
    }

    public void setGraphicsMinimal(boolean on) {
        p.edit().putBoolean(pfx + "gfx_minimal", on).apply();
    }

    // --- ETC2 compression on the GL path (MobileGlues). Default ON. ---
    public boolean isEtc2Enabled() {
        return p.getBoolean(pfx + "etc2", true);
    }

    public void setEtc2Enabled(boolean on) {
        p.edit().putBoolean(pfx + "etc2", on).apply();
    }

    // --- Program binary cache on the GL path (MobileGlues). Default ON. ---
    // Linked shader programs are kept on disk (box64 RIMDROID_GLT_PROGCACHE), so a new effect
    // freezes the game only the first time it is ever seen, not once per session.
    public boolean isShaderCache() {
        // Off by default on Mali: there cached programs turned the water black (Mali-G57 tester,
        // 2026-09-26), while Adreno runs the cache for hours. The player can still turn it on.
        return p.getBoolean(pfx + "shader_cache", !GpuInfo.isMali());
    }

    public void setShaderCache(boolean on) {
        p.edit().putBoolean(pfx + "shader_cache", on).apply();
    }

    // --- Haptic feedback: light vibration tick on on-screen button presses. Default OFF. ---
    public boolean isHapticFeedback() {
        return p.getBoolean(pfx + "haptic", global.isHapticFeedback());
    }

    public void setHapticFeedback(boolean v) {
        p.edit().putBoolean(pfx + "haptic", v).apply();
    }

    // --- Press flash: the contour of a pressed on-screen control flashes light green. Default OFF. ---
    public boolean isPressFlash() {
        return p.getBoolean(pfx + "press_flash", false);
    }

    public void setPressFlash(boolean v) {
        p.edit().putBoolean(pfx + "press_flash", v).apply();
    }

    // --- Compatibility mode: box64 dynarec tuning that dodges the deep "won't launch past the loading
    // dots / black screen" bug on affected devices (Adreno 610/725, weak-Vulkan Mali). Discovered via a
    // tester: sets BOX64_DYNAREC_WEAKBARRIER=2 + BOX64_DYNAREC_X87DOUBLE=1 in GameLauncher (reshapes the
    // FP/barrier codegen so the bad pattern is avoided). Default OFF — devices that already launch keep the
    // safer/faster defaults; turn ON only if the game won't start. (A workaround, not the root fix.)
    public boolean isCompatibilityMode() {
        return p.getBoolean(pfx + "compat_mode", false);
    }

    public void setCompatibilityMode(boolean v) {
        p.edit().putBoolean(pfx + "compat_mode", v).apply();
    }

    // --- Engine: how the game runs (Settings → Engine).
    //   ENGINE_BOX64       full emulation, the C# on x86 Mono under box64: no longer offered, an
    //                      instance that had it reads as ENGINE_BOX64_MONO (getEngine);
    //   ENGINE_BOX64_MONO  the Linux player under box64, the C# on our native ARM64 Mono
    //                      (com.valdroid.game.NativeMono, box64 wrappedlibmonobdwgc.c);
    //   ENGINE_NATIVE      Unity's own ARM64 Android player, the C# on ARM64 Mono through il2mono
    //                      (com.valdroid.game.NativeEngine; only in APKs built with that module).
    // Mods (BepInEx) need one of the last two.
    public static final int ENGINE_BOX64 = 0, ENGINE_BOX64_MONO = 1, ENGINE_NATIVE = 2;

    /**
     * The chosen engine. An instance from before the choice existed keeps what it ran with: its old
     * "native_engine" switch, else box64 + native Mono (full emulation is no longer offered). A new
     * one starts on the native engine when the APK carries it (Adreno and Mali both run it, faster
     * than the box64 engines), box64 + native Mono otherwise. The decision is stored the first time, so it does not change
     * behind the player's back.
     */
    public int getEngine() {
        int engine;
        if (p.contains(pfx + "engine")) engine = p.getInt(pfx + "engine", ENGINE_BOX64_MONO);
        else if (p.getBoolean(pfx + "native_engine", false)) engine = ENGINE_NATIVE;
        else if (p.contains(pfx + "native_mono") || hasBeenPlayed()) engine = ENGINE_BOX64_MONO;
        else engine = defaultEngine();
        // Full emulation is gone from the choice: its instances move to box64 + native Mono.
        if (engine == ENGINE_BOX64) engine = ENGINE_BOX64_MONO;
        if (!p.contains(pfx + "engine") || p.getInt(pfx + "engine", -1) != engine) setEngine(engine);
        return engine;
    }

    public void setEngine(int engine) {
        p.edit().putInt(pfx + "engine", engine).apply();
    }

    private static int defaultEngine() {
        if (com.valdroid.game.NativeEngine.isAvailable()) return ENGINE_NATIVE;
        return ENGINE_BOX64_MONO;
    }

    /** Whether the instance was launched before: each launch leaves its log in the instance folder. */
    private boolean hasBeenPlayed() {
        AppStorage st = AppStorage.getSingleton();
        if (st == null) return true;   // cannot tell: keep the old default rather than switch engines
        File dir = st.getInstanceDir(instanceName);
        return new File(dir, "rimdroid.log").exists() || new File(dir, "box64.log").exists()
                || new File(dir, "native_engine").exists();
    }

    /** The game's C# runs on our native ARM64 Mono under box64 (box64 launch only). */
    public boolean isNativeMono() {
        return getEngine() == ENGINE_BOX64_MONO;
    }

    /** Unity's own Android player (the native engine) runs the game. */
    public boolean isNativeEngine() {
        return getEngine() == ENGINE_NATIVE;
    }

    // Mod support (BepInEx), the master switch on the Mods screen. Off by default: the loader is new,
    // and a player without mods should start exactly as before. Each mod's own on/off lives in the
    // file system (BepInEx/plugins vs plugins_off, see ModManager), not here.
    public boolean isModSupport() {
        return p.getBoolean(pfx + "mod_support", false);
    }

    public void setModSupport(boolean v) {
        p.edit().putBoolean(pfx + "mod_support", v).apply();
    }

    // Crossplay (native engine): sign in to Steam before the launch and hand the game a session ticket
    // for its PlayFab login (SteamTicketLogin). Off by default: every launch then asks for the Steam
    // sign-in and its Steam Mobile approval.
    public boolean isCrossplay() {
        return p.getBoolean(pfx + "crossplay", false);
    }

    public void setCrossplay(boolean v) {
        p.edit().putBoolean(pfx + "crossplay", v).apply();
    }

    // Steam achievements (native engine): the game keeps them on the phone (the libsteam_api stub);
    // with this on, the Steam sign-in before a launch also sends the new ones (SteamStatsSync). Off
    // by default: it writes to the player's Steam account.
    public boolean isSteamAchievements() {
        return p.getBoolean(pfx + "steam_achievements", false);
    }

    public void setSteamAchievements(boolean v) {
        p.edit().putBoolean(pfx + "steam_achievements", v).apply();
    }

    // Steam playtime (native engine): with this on, every launch signs in to Steam as for crossplay and
    // keeps the session marked as playing Valheim while the game runs, so Steam counts the hours
    // (SteamTicketLogin). Off by default: it needs a Steam sign-in at each launch, or a saved one.
    public boolean isSteamPlaytime() {
        return p.getBoolean(pfx + "steam_playtime", false);
    }

    public void setSteamPlaytime(boolean v) {
        p.edit().putBoolean(pfx + "steam_playtime", v).apply();
    }

    // --- Extra env vars (KEY=VALUE, space-separated). Per-instance, falls back to the global value. ---
    // Power-user / diagnostic knob applied last in GameLauncher, so it can OVERRIDE the box64 defaults.
    // E.g. "BOX64_DYNAREC_ALIGNED_ATOMICS=1" (Mali/Cortex save-corruption test) or
    // "BOX64_DYNAREC_STRONGMEM=2" (FPS A/B). Lets us test box64 knobs without a rebuild per variant.
    public String getEnvVars() {
        return p.getString(pfx + "env_vars", global.getEnvVars());
    }

    public void setEnvVars(String v) {
        if (v == null || v.trim().isEmpty()) p.edit().remove(pfx + "env_vars").apply();
        else p.edit().putString(pfx + "env_vars", v.trim()).apply();
    }

    // --- Render scale (per-instance; the device floor stays a global static) ---
    public int getRenderScalePercent() {
        int v = p.getInt(pfx + "render_scale_pct", global.getRenderScalePercent());
        return Math.max(LauncherPreferences.RENDER_SCALE_ABS_MIN, Math.min(100, v));
    }

    public void setRenderScalePercent(int pct) {
        p.edit().putInt(pfx + "render_scale_pct",
                Math.max(LauncherPreferences.RENDER_SCALE_ABS_MIN, Math.min(100, pct))).apply();
    }

    /**
     * For logs and bug reports: the scale actually applied on this display, e.g. "50% (1170x540)".
     * The stored value alone can mislead — the default is a "lowest possible" marker (25%) that is
     * raised to the device floor when applied.
     */
    public String describeRenderScale() {
        android.util.DisplayMetrics dm = android.content.res.Resources.getSystem().getDisplayMetrics();
        int sLong = Math.max(dm.widthPixels, dm.heightPixels), sShort = Math.min(dm.widthPixels, dm.heightPixels);
        int pct = LauncherPreferences.effectiveRenderScalePercent(getRenderScalePercent(), sLong, sShort);
        return pct + "% (" + Math.round(sLong * pct / 100f) + "x" + Math.round(sShort * pct / 100f)
                + ", stored " + getRenderScalePercent() + "%)";
    }

    /** Stored scale clamped to [per-device floor, 72%], as a 0..1 fraction. */
    public float getEffectiveRenderScale(int surfaceW, int surfaceH) {
        return LauncherPreferences.effectiveRenderScalePercent(getRenderScalePercent(), surfaceW, surfaceH) / 100f;
    }

    // --- On-screen controls layout (per-instance JSON) ---
    public String getControlsJson() {
        return p.getString(pfx + "controls", global.getControlsJson());
    }

    public void setControlsJson(String json) {
        p.edit().putString(pfx + "controls", json).apply();
    }

    public void clearControlsJson() {
        p.edit().remove(pfx + "controls").apply();
    }

    /** Remove all stored keys for an instance (call when the instance is deleted). */
    public static void delete(String instanceName) {
        SharedPreferences p = LauncherPreferences.requireSingleton().getSharedPrefs();
        String pfx = "inst:" + instanceName + ":";
        p.edit()
                .remove(pfx + "renderer")
                .remove(pfx + "driver_so")
                .remove(pfx + "debug")
                .remove(pfx + "interpreter")   // retired setting; still cleaned from old installs
                .remove(pfx + "compat_mode")
                .remove(pfx + "engine")
                .remove(pfx + "native_mono")
                .remove(pfx + "native_engine")
                .remove(pfx + "native_mono_launch_ms")
                .remove(pfx + "native_mono_failures")
                .remove(pfx + "mod_support")
                .remove(pfx + "crossplay")
                .remove(pfx + "steam_achievements")
                .remove(pfx + "steam_playtime")
                .remove(pfx + "env_vars")
                .remove(pfx + "haptic")
                .remove(pfx + "reverse_landscape")
                .remove(pfx + "keep_running_bg")
                .remove(pfx + "fixed_res")
                .remove(pfx + "vk_compat")
                .remove(pfx + "hud_scale")
                .remove(pfx + "fps_cap")
                .remove(pfx + "fps_mode")
                .remove(pfx + "render_scale_pct")
                .remove(pfx + "controls")
                // A re-created instance of the same name must start over on the first-launch
                // profile, which only happens while gfx_pending is absent.
                .remove(pfx + "gfx_pending")
                .remove(pfx + "gfx_preset")
                .remove(pfx + "tex_tier")
                .remove(pfx + "etc2")
                .remove(pfx + "shader_cache")
                .apply();
    }
}

