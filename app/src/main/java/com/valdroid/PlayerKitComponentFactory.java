package com.valdroid;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.CoreComponentFactory;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import dalvik.system.DexClassLoader;

/**
 * Creates the native engine's activity from a player kit (game.PlayerKits) when the launch asks for one:
 * the game was made with a Unity this APK's own player cannot open. Everything else, the APK's own player
 * included, is created as usual (CoreComponentFactory, which this replaces in the manifest).
 *
 * The kit's activity implements Unity's interfaces, and Unity's native code reads its player field by
 * type, so the activity and Unity's classes must come from one class loader: the kit's. That loader
 * looks in the kit first for Unity's packages and the activity (the APK has its own copies of both) and
 * asks the APK for the rest: Party, the launcher's overlay, Unity's resources (com.unity3d.player.R).
 * Its library path is the kit's lib/ first, then the APK's: Unity loads libmain through this loader, so
 * libmain's dlopen("libunity.so") finds the kit's libunity, and libil2cpp/libparty come from the APK.
 */
public class PlayerKitComponentFactory extends CoreComponentFactory {
    private static final String TAG = "ValDroid/PlayerKits";
    private static final String ACTIVITY = "com.valdroid.nativeunity.NativeUnityActivity";
    /** game.PlayerKits.EXTRA_KIT; not referenced, so this class needs nothing else of the app. */
    private static final String EXTRA_KIT = "valdroid.playerKit";

    private static final Map<String, ClassLoader> LOADERS = new HashMap<>();
    @Nullable private static String nativeLibraryDir;

    @NonNull
    @Override
    public ClassLoader instantiateClassLoader(@NonNull ClassLoader cl, @NonNull ApplicationInfo aInfo) {
        nativeLibraryDir = aInfo.nativeLibraryDir;
        return super.instantiateClassLoader(cl, aInfo);
    }

    @NonNull
    @Override
    public Activity instantiateActivity(@NonNull ClassLoader cl, @NonNull String className, @Nullable Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        String kit = ACTIVITY.equals(className) && intent != null ? intent.getStringExtra(EXTRA_KIT) : null;
        if (kit == null) return super.instantiateActivity(cl, className, intent);
        ClassLoader loader = loaderFor(kit, cl);
        try {
            Activity activity = (Activity) loader.loadClass(className).getDeclaredConstructor().newInstance();
            Log.i(TAG, "activity from kit " + kit);
            return activity;
        } catch (ReflectiveOperationException e) {
            throw new InstantiationException("kit " + kit + ": " + e);
        }
    }

    private static synchronized ClassLoader loaderFor(String kit, ClassLoader parent) {
        ClassLoader loader = LOADERS.get(kit);
        if (loader == null) {
            String libs = new File(kit, "lib").getAbsolutePath();
            if (nativeLibraryDir != null) libs += File.pathSeparator + nativeLibraryDir;
            loader = new KitClassLoader(new File(kit, "classes.dex").getAbsolutePath(), libs, parent);
            LOADERS.put(kit, loader);
        }
        return loader;
    }

    /** Kit first for what the kit owns, the APK for everything else. */
    static final class KitClassLoader extends DexClassLoader {
        KitClassLoader(String dex, String libraryPath, ClassLoader parent) {
            super(dex, null, libraryPath, parent);
        }

        private static boolean ownedByKit(String name) {
            return name.startsWith("com.unity3d.player.") || name.startsWith("bitter.jnibridge.")
                    || name.startsWith("org.fmod.") || name.equals(ACTIVITY) || name.startsWith(ACTIVITY + "$");
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!ownedByKit(name)) return super.loadClass(name, resolve);
            synchronized (this) {
                Class<?> c = findLoadedClass(name);
                if (c == null) {
                    try {
                        c = findClass(name);
                    } catch (ClassNotFoundException notInKit) {
                        c = super.loadClass(name, false);   // Unity's R classes: the APK's
                    }
                }
                return c;
            }
        }
    }
}
