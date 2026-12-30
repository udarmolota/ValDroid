using System;
using System.Reflection;
using UnityEngine;

namespace ValDroid
{
    // Lets the pictures mods load while the game runs follow our reduced textures. A texture made by
    // script (new Texture2D, then ImageConversion.LoadImage) ignores QualitySettings.globalTextureMipmapLimit
    // unless told otherwise, so a mod's armor and weapon pictures stayed full size whatever the setting:
    // Olympian Arsenal on the OPPO, 2026-12-30, 461 textures and ~1870 MB of ~1990 MB ignored the limit
    // (TextureDiag), the kind of load Android closed the game for on an S23 (8 GB).
    //
    // Unity only lets a texture change that while it still keeps its pixels in ordinary memory, and mods
    // usually load with markNonReadable, which drops them at once (telling textures afterwards failed with
    // "is not readable", 210 of them, same day). So the load itself is patched, with the Harmony that
    // BepInEx brings (no BepInEx, no mods, nothing to do): the texture is loaded readable, told to follow
    // the limit if it is big enough to matter, and only then made non-readable as the mod asked.
    //
    // Every LoadImage overload ends in LoadImage(Texture2D, ReadOnlySpan<byte>, bool): that one is patched,
    // so the small byte[] wrappers being inlined into a mod's code changes nothing.
    internal static class ModTextures
    {
        const int MinSize = 512;           // smaller pictures (icons, HUD) gain little and blur first
        const float LogSeconds = 10f;
        static bool s_Patched;
        static int s_Changed, s_Logged, s_Failed;
        static string s_Example, s_Error;
        static float s_NextLog;

        // From Bridge.Initialize, once the launcher's limit is set. BepInEx's chainloader has run by then
        // (its mods load their pictures later, with the game's objects).
        internal static void Initialize()
        {
            if (QualitySettings.globalTextureMipmapLimit <= 0)
                return;
            try
            {
                Patch();
            }
            catch (Exception e)
            {
                var inner = e is TargetInvocationException && e.InnerException != null ? e.InnerException : e;
                Debug.Log("VALDROID mod textures: not patched: " + inner.GetType().Name + ": " + inner.Message);
            }
        }

        static void Patch()
        {
            Assembly harmony = null;
            foreach (var a in AppDomain.CurrentDomain.GetAssemblies())
            {
                if (a.GetName().Name == "0Harmony")
                {
                    harmony = a;
                    break;
                }
            }
            if (harmony == null)
                return;   // no BepInEx: no mods

            MethodInfo target = null;
            foreach (var m in typeof(ImageConversion).GetMethods(BindingFlags.Public | BindingFlags.Static))
            {
                if (m.Name != "LoadImage")
                    continue;
                var ps = m.GetParameters();
                if (ps.Length == 3 && ps[0].ParameterType == typeof(Texture2D)
                    && ps[1].ParameterType.Name.StartsWith("ReadOnlySpan") && ps[2].ParameterType == typeof(bool))
                {
                    target = m;
                    break;
                }
            }
            if (target == null)
            {
                Debug.Log("VALDROID mod textures: not patched: no LoadImage(Texture2D, ReadOnlySpan<byte>, bool)");
                return;
            }

            var harmonyType = harmony.GetType("HarmonyLib.Harmony", true);
            var methodType = harmony.GetType("HarmonyLib.HarmonyMethod", true);
            var instance = Activator.CreateInstance(harmonyType, "com.valdroid.bridge.modtextures");
            var ctor = methodType.GetConstructor(new[] { typeof(MethodInfo) });
            var prefix = ctor.Invoke(new object[] { typeof(ModTextures).GetMethod("LoadPrefix", BindingFlags.NonPublic | BindingFlags.Static) });
            var postfix = ctor.Invoke(new object[] { typeof(ModTextures).GetMethod("LoadPostfix", BindingFlags.NonPublic | BindingFlags.Static) });
            // Harmony.Patch(original, prefix, postfix, transpiler, finalizer[, ilmanipulator]): the shortest.
            MethodInfo patch = null;
            foreach (var m in harmonyType.GetMethods(BindingFlags.Public | BindingFlags.Instance))
            {
                if (m.Name != "Patch")
                    continue;
                var ps = m.GetParameters();
                if (ps.Length >= 3 && ps[0].ParameterType == typeof(MethodBase) && ps[1].ParameterType == methodType
                    && ps[2].ParameterType == methodType && (patch == null || ps.Length < patch.GetParameters().Length))
                    patch = m;
            }
            if (patch == null)
            {
                Debug.Log("VALDROID mod textures: not patched: no Harmony.Patch");
                return;
            }
            var args = new object[patch.GetParameters().Length];
            args[0] = target;
            args[1] = prefix;
            args[2] = postfix;
            patch.Invoke(instance, args);
            s_Patched = true;
            Debug.Log("VALDROID mod textures: LoadImage patched (Harmony " + harmony.GetName().Version
                      + "), pictures from " + MinSize + " px follow the limit " + QualitySettings.globalTextureMipmapLimit);
        }

        // __0 the texture, __2 markNonReadable: loaded readable, so the limit can still be set afterwards.
        static void LoadPrefix(Texture2D __0, ref bool __2, out bool __state)
        {
            __state = __2 && QualitySettings.globalTextureMipmapLimit > 0;
            if (__state)
                __2 = false;
        }

        static void LoadPostfix(Texture2D __0, bool __result, bool __state)
        {
            if (__0 == null)
                return;
            try
            {
                if (__result && QualitySettings.globalTextureMipmapLimit > 0 && __0.ignoreMipmapLimit
                    && __0.mipmapCount > 1 && Math.Max(__0.width, __0.height) >= MinSize && __0.isReadable)
                {
                    __0.ignoreMipmapLimit = false;
                    s_Changed++;
                    if (s_Example == null)
                        s_Example = __0.name + " " + __0.width + "x" + __0.height + " " + __0.format
                                    + " limit " + __0.activeMipmapLimit;
                }
            }
            catch (Exception e)
            {
                s_Failed++;
                if (s_Error == null)
                    s_Error = __0.name + ": " + e.GetType().Name + ": " + e.Message;
            }
            finally
            {
                if (__state)
                {
                    try
                    {
                        __0.Apply(false, true);   // what the mod asked for: no copy in ordinary memory
                    }
                    catch (Exception)
                    {
                    }
                }
            }
        }

        // A line when something changed, at most every ten seconds.
        internal static void Tick()
        {
            if (!s_Patched || (s_Changed == s_Logged && s_Error == null))
                return;
            float now = Time.realtimeSinceStartup;
            if (now < s_NextLog)
                return;
            s_NextLog = now + LogSeconds;
            Debug.LogFormat(LogType.Log, LogOption.NoStacktrace, null,
                "VALDROID mod textures: {0} loaded pictures follow the limit ({1} new){2}{3}",
                s_Changed, s_Changed - s_Logged, s_Example != null ? ", e.g. " + s_Example : "",
                s_Error != null ? " | " + s_Failed + " failed, first: " + s_Error : "");
            s_Logged = s_Changed;
            s_Example = null;
            s_Error = null;
        }
    }
}
