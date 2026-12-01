"""Patch the Android libunity.so (il2cpp Release arm64) to accept serialized files built for
another target: in SerializedFile::ReadMetadata, replace `cmp w1, #0xd` with `mov w1, #0xd`
so the stored target is Android, and replace the subsequent `b.ne <error>` with `nop`.
Route Vulkan through ValDroid's observing shim too: its one dlopen("libvulkan.so") name becomes
"libvkshim.so" (same length; the shim loads the system libvulkan.so itself, see
unity/src/main/cpp/vkshim/vkshim.c).
The original bytes are verified first, so the script refuses any other libunity build.
usage: patch_libunity_target.py IN OUT
"""
import hashlib, struct, sys
src, dst = sys.argv[1], sys.argv[2]
d = bytearray(open(src, "rb").read())
ph = struct.unpack_from("<Q", d, 0x20)[0]; n = struct.unpack_from("<H", d, 0x38)[0]
def off(va):
    for k in range(n):
        t, f, o, v, p, fs = struct.unpack_from("<IIQQQQ", d, ph + k * 56)
        if t == 1 and v <= va < v + fs and f & 1:
            return o + va - v
    raise SystemExit("address not in an executable segment")
CMP_W1_13 = 0x7100343F   # cmp w1, #0xd
MOV_W1_13 = 0x528001A1   # mov w1, #0xd
NOP = 0xD503201F
digest = hashlib.sha256(d).hexdigest()
if digest == "8c4f5994c799280f4642497969d3970a90859c08c3b7de50abb36911d28a92f1":
    # 6000.0.85f2 (b028303d8e7d): the conditional branch targets the incompatible-platform error.
    version, cmp_va, branch_va, branch_word = "6000.0.85f2", 0xa2e650, 0xa2e65c, 0x54004f41
else:
    # 6000.0.75f1 (26349cd2a5c8): retain the original instruction checks for the stable player.
    version, cmp_va, branch_va, branch_word = "6000.0.75f1", 0xa2c270, 0xa2c27c, None
a, b = off(cmp_va), off(branch_va)
cur_a, cur_b = struct.unpack_from("<I", d, a)[0], struct.unpack_from("<I", d, b)[0]
if (cur_a != CMP_W1_13 or (cur_b & 0xFF00001F) != 0x54000001
        or (branch_word is not None and cur_b != branch_word)):
    raise SystemExit(f"unexpected bytes: {cur_a:#x} {cur_b:#x} - unsupported libunity (SHA-256 {digest})")
struct.pack_into("<I", d, a, MOV_W1_13)
struct.pack_into("<I", d, b, NOP)
VULKAN, SHIM = b"libvulkan.so\0", b"libvkshim.so\0"
if d.count(VULKAN) != 1:
    raise SystemExit(f"expected one {VULKAN!r} in libunity, found {d.count(VULKAN)}")
v = d.find(VULKAN)
d[v:v + len(SHIM)] = SHIM
open(dst, "wb").write(d)
print("patched", dst, "for Unity", version)
