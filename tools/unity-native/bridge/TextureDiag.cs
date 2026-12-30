using System;
using UnityEngine;

namespace ValDroid
{
    // What the loaded textures cost, always on: a minute after start, then every five minutes. Written for
    // mods that load their own pictures (Olympian Arsenal on an S23, 2026-12-24: Android closed the game
    // for memory while the mod built its armor from OBJ models and 2048x2048 PNGs). Such textures are made
    // by script (Texture2D.LoadImage): uncompressed, often without mip levels, and readable, which keeps a
    // second copy in ordinary memory. Whether our reduced textures (QualitySettings.globalTextureMipmapLimit)
    // reach them is what this is for: activeMipmapLimit is the limit a texture really runs with.
    //
    // One summary line, then the largest textures. Sizes are estimates from the format and dimensions (the
    // profiler's own numbers only exist in development players):
    //   gpu        the mip levels the texture keeps after its limit;
    //   cpu        the copy a readable texture keeps in ordinary memory (all levels);
    //   full size  textures that have mip levels but ignore the global limit (made by script, or
    //              ignoreMipmapLimit), so a "reduced textures" setting does nothing for them;
    //   no mips    textures with one level: no limit can shrink them.
    // BC (DXT) formats on a GPU without them are unpacked by Unity to 32 bits a pixel: counted that way.
    internal static class TextureDiag
    {
        const float FirstSeconds = 60f;
        const float PeriodSeconds = 300f;
        const int Largest = 8;
        static float s_Next = FirstSeconds;
        static readonly float s_Start = Time.realtimeSinceStartup;
        static int s_Bc = -1;   // BC formats on this GPU: -1 not asked yet, 0 no, 1 yes

        internal static void Tick()
        {
            float now = Time.realtimeSinceStartup;
            if (now < s_Next)
                return;
            s_Next = now + PeriodSeconds;
            try
            {
                Write((int)((now - s_Start) / 60f + 0.5f));
            }
            catch (Exception e)
            {
                Debug.LogFormat(LogType.Log, LogOption.NoStacktrace, null, "VALDROID textures: failed: {0}: {1}",
                                e.GetType().Name, e.Message);
            }
        }

        struct Entry
        {
            public Texture2D Texture;
            public long Gpu, Cpu;
        }

        static void Write(int minutes)
        {
            if (s_Bc < 0)
                s_Bc = SystemInfo.SupportsTextureFormat(TextureFormat.DXT5) && SystemInfo.SupportsTextureFormat(TextureFormat.BC7) ? 1 : 0;
            int globalLimit = QualitySettings.globalTextureMipmapLimit;
            var all = Resources.FindObjectsOfTypeAll<Texture2D>();
            long gpu = 0, cpu = 0;
            int readable = 0, uncompressed = 0, limited = 0, fullSize = 0, noMips = 0;
            long readableGpu = 0, uncompressedGpu = 0, fullSizeGpu = 0, noMipsGpu = 0;
            var top = new Entry[Largest];
            int topCount = 0;
            foreach (var t in all)
            {
                if (t == null)
                    continue;
                int mips = Math.Max(1, t.mipmapCount);
                int limit = mips > 1 ? Math.Min(t.activeMipmapLimit, mips - 1) : 0;
                bool compressed;
                int bits = BitsPerPixel(t.format, out compressed);
                long g = LevelsBytes(t.width, t.height, limit, mips, bits, compressed);
                long c = t.isReadable ? LevelsBytes(t.width, t.height, 0, mips, BitsPerPixel(t.format, out _, true), compressed) : 0;
                gpu += g;
                cpu += c;
                if (t.isReadable) { readable++; readableGpu += g; }
                if (!compressed) { uncompressed++; uncompressedGpu += g; }
                if (limit > 0) limited++;
                if (mips == 1) { noMips++; noMipsGpu += g; }
                else if (globalLimit > 0 && limit == 0) { fullSize++; fullSizeGpu += g; }
                Keep(top, ref topCount, new Entry { Texture = t, Gpu = g, Cpu = c });
            }
            Debug.LogFormat(LogType.Log, LogOption.NoStacktrace, null,
                "VALDROID textures: {0} min | {1} textures, gpu ~{2}, cpu copies ~{3} | global limit {4}, applied to {5} | full size {6} (~{7}) | no mips {8} (~{9}) | readable {10} (~{11}) | uncompressed {12} (~{13}) | BC on GPU: {14}",
                minutes, all.Length, Mb(gpu), Mb(cpu), globalLimit, limited, fullSize, Mb(fullSizeGpu),
                noMips, Mb(noMipsGpu), readable, Mb(readableGpu), uncompressed, Mb(uncompressedGpu),
                s_Bc == 1 ? "yes" : "no, unpacked to 32 bits");
            for (int i = 0; i < topCount; i++)
            {
                var e = top[i];
                var t = e.Texture;
                string name = string.IsNullOrEmpty(t.name) ? "(no name)" : t.name.Length > 48 ? t.name.Substring(0, 48) : t.name;
                Debug.LogFormat(LogType.Log, LogOption.NoStacktrace, null,
                    "VALDROID textures: #{0} {1} {2}x{3} {4} mips {5} limit {6}{7}{8} gpu ~{9} cpu ~{10}",
                    i + 1, name, t.width, t.height, t.format, t.mipmapCount, t.activeMipmapLimit,
                    t.ignoreMipmapLimit ? " (ignores limit)" : "", t.isReadable ? " readable" : "", Mb(e.Gpu), Mb(e.Cpu));
            }
        }

        // The largest by gpu + cpu, kept sorted, biggest first.
        static void Keep(Entry[] top, ref int count, Entry e)
        {
            long size = e.Gpu + e.Cpu;
            int at = count;
            while (at > 0 && top[at - 1].Gpu + top[at - 1].Cpu < size)
                at--;
            if (at >= top.Length)
                return;
            int last = Math.Min(count, top.Length - 1);
            for (int i = last; i > at; i--)
                top[i] = top[i - 1];
            top[at] = e;
            if (count < top.Length)
                count++;
        }

        // Bytes of mip levels [first, mips): block formats are stored in 4x4 blocks.
        static long LevelsBytes(int width, int height, int first, int mips, int bits, bool blocks)
        {
            long total = 0;
            for (int m = first; m < mips; m++)
            {
                long w = Math.Max(1, width >> m), h = Math.Max(1, height >> m);
                if (blocks)
                {
                    w = (w + 3) / 4 * 4;
                    h = (h + 3) / 4 * 4;
                }
                total += w * h * bits / 8;
            }
            return total;
        }

        // Bits a pixel as the texture is held. cpuCopy: the readable copy keeps the original format, even
        // where the GPU gets an unpacked one.
        static int BitsPerPixel(TextureFormat f, out bool compressed, bool cpuCopy = false)
        {
            compressed = true;
            switch (f)
            {
                case TextureFormat.DXT1: case TextureFormat.DXT1Crunched: case TextureFormat.BC4:
                    return Bc(4, ref compressed, cpuCopy);
                case TextureFormat.DXT5: case TextureFormat.DXT5Crunched: case TextureFormat.BC5:
                case TextureFormat.BC6H: case TextureFormat.BC7:
                    return Bc(8, ref compressed, cpuCopy);
                case TextureFormat.ETC_RGB4: case TextureFormat.ETC2_RGB: case TextureFormat.ETC2_RGBA1:
                case TextureFormat.EAC_R: case TextureFormat.EAC_R_SIGNED: case TextureFormat.ETC_RGB4Crunched:
                    return 4;
                case TextureFormat.ETC2_RGBA8: case TextureFormat.EAC_RG: case TextureFormat.EAC_RG_SIGNED:
                case TextureFormat.ETC2_RGBA8Crunched: case TextureFormat.ASTC_4x4: case TextureFormat.ASTC_HDR_4x4:
                    return 8;
                case TextureFormat.ASTC_5x5: case TextureFormat.ASTC_HDR_5x5: return 5;
                case TextureFormat.ASTC_6x6: case TextureFormat.ASTC_HDR_6x6: return 4;
                case TextureFormat.ASTC_8x8: case TextureFormat.ASTC_HDR_8x8: return 2;
                case TextureFormat.ASTC_10x10: case TextureFormat.ASTC_HDR_10x10: return 1;
                case TextureFormat.ASTC_12x12: case TextureFormat.ASTC_HDR_12x12: return 1;
            }
            compressed = false;
            switch (f)
            {
                case TextureFormat.Alpha8: case TextureFormat.R8: return 8;
                case TextureFormat.R16: case TextureFormat.RG16: case TextureFormat.RHalf: case TextureFormat.RGB565:
                case TextureFormat.ARGB4444: case TextureFormat.RGBA4444: return 16;
                case TextureFormat.RGB24: return cpuCopy ? 24 : 32;
                case TextureFormat.RGHalf: case TextureFormat.RFloat: return 32;
                case TextureFormat.RGBAHalf: case TextureFormat.RGFloat: case TextureFormat.RGBA64: return 64;
                case TextureFormat.RGBAFloat: return 128;
                default: return 32;   // RGBA32, ARGB32, BGRA32 and anything not listed
            }
        }

        static int Bc(int bits, ref bool compressed, bool cpuCopy)
        {
            if (cpuCopy || s_Bc == 1)
                return bits;
            compressed = false;
            return 32;
        }

        static string Mb(long bytes)
        {
            return (bytes / (1024 * 1024)) + " MB";
        }
    }
}
