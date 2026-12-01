#!/usr/bin/env python3
"""Generate the KodiLibAndroid AAR inputs from Kodi APKs.

Outputs (all under --out, regenerated from scratch on every run):
  java/     Kodi's Android Java glue, generated from tools/android/packaging/xbmc/src/*.java.in
            with package org.xbmc.kodi (libkodi.so registers its JNI natives on those classes)
            and the small set of patches needed to run inside another application. The classes
            in ENGINE_GLUE are not generated: the module's headless versions replace them.
  res/      Kodi's Android resources, renamed with a "kodi_" prefix so they cannot collide
            with (or be overridden by) resources of the host application.
  jniLibs/  lib/<abi>/*.so from the official APKs. Kodi's libc++_shared.so is renamed to
            libc++_kodi.so (SONAME and the DT_NEEDED entries of Kodi's libraries), so Kodi keeps
            the C++ runtime it was built against while the host keeps its own libc++_shared.so.
  assets/   kodi/kodi-assets.zip: the APK's assets/ tree as one archive, extracted by the engine
            on first run into <cacheDir>/apk/assets (KODI_HOME), plus license/provenance files.
            The headless skin (kodi/headless/) is added to it as a system add-on.
"""

import argparse
import hashlib
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import urllib.request
import zipfile
from pathlib import Path

APP_PACKAGE = "org.xbmc.kodi"
APP_NAME = "Kodi"
APP_NAME_LC = "kodi"
RES_PREFIX = "kodi_"
RENAMED_TYPES = ("layout", "drawable", "mipmap", "string", "color", "style", "xml", "dimen")
CANONICAL_ASSET_ABI = "arm64-v8a"
ZIP_TIME = (1981, 1, 1, 1, 1, 0)
SPARSE_PATHS = [
    "/tools/android/packaging/",
    "/media/applaunch_screen.png",
    "/media/icon80x80.png",
    "/LICENSE.md",
    "/LICENSES/",
    "/version.txt",
]


def log(msg):
    print(f"[prepare_kodi] {msg}", flush=True)


def fail(msg):
    print(f"[prepare_kodi] ERROR: {msg}", file=sys.stderr, flush=True)
    sys.exit(1)


def load_properties(path):
    props = {}
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        key, _, value = line.partition("=")
        props[key.strip()] = value.strip()
    return props


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download(url, dest, expected_sha256):
    if dest.exists() and sha256_of(dest) == expected_sha256:
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    for attempt in range(1, 6):
        try:
            log(f"downloading {url} (attempt {attempt})")
            with urllib.request.urlopen(url, timeout=60) as resp, open(tmp, "wb") as out:
                shutil.copyfileobj(resp, out, 1 << 20)
            break
        except OSError as e:
            log(f"download failed: {e}")
            if attempt == 5:
                fail(f"cannot download {url}")
            time.sleep(5 * attempt)
    actual = sha256_of(tmp)
    if actual != expected_sha256:
        tmp.unlink()
        fail(f"SHA-256 mismatch for {url}: expected {expected_sha256}, got {actual}")
    tmp.replace(dest)
    return dest


def run(cmd, cwd=None):
    subprocess.run(cmd, cwd=cwd, check=True)


def ensure_kodi_source(props, cache, override):
    if override:
        root = Path(override).resolve()
        if not (root / "tools/android/packaging/xbmc/src/Main.java.in").is_file():
            fail(f"{root} is not a Kodi source tree")
        return root
    tag = props["kodi.tag"]
    root = cache / f"xbmc-{tag}"
    marker = root / ".mpvlib-kodi-complete"
    if marker.is_file():
        return root
    if root.exists():
        shutil.rmtree(root)
    log(f"fetching Kodi {tag} packaging sources (sparse checkout)")
    run(["git", "-c", "advice.detachedHead=false", "clone", "--quiet", "--depth", "1", "--filter=blob:none", "--sparse",
         "--branch", tag, props["kodi.git"], str(root)])
    run(["git", "-C", str(root), "sparse-checkout", "set", "--no-cone", *SPARSE_PATHS])
    marker.write_text(tag + "\n", encoding="utf-8")
    return root


def kodi_commit(root):
    try:
        return subprocess.run(["git", "-C", str(root), "rev-parse", "HEAD"], check=True,
                              capture_output=True, text=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return "unknown"


# --------------------------------------------------------------------------------------------
# Java glue
# --------------------------------------------------------------------------------------------

def flexible(old):
    """Regex for `old` that tolerates any whitespace between tokens."""
    parts = [re.escape(p) for p in old.split()]
    return re.compile(r"\s+".join(parts))


# Kodi's Activity and views, replaced by headless versions in src/main/java/org/xbmc/kodi/. Their
# native methods must stay identical to the templates', which libkodi.so registers.
ENGINE_GLUE = ["Main.java", "XBMCMainView.java", "XBMCVideoView.java", "XBMCMediaSession.java"]

HEADLESS_SKIN = "skin.mpvlib.headless"

# Optional system add-ons the engine leaves out. service.xbmc.versioncheck starts Python and asks
# Kodi's servers for a newer version a few seconds after every start, in the middle of playback.
EXCLUDED_ADDONS = ("service.xbmc.versioncheck",)

# (file, old, new). `old` must occur exactly once (whitespace-insensitive).
JAVA_PATCHES = [
    # Provider authorities: <host applicationId>.kodi.* instead of org.xbmc.kodi.*, matching
    # the embedded manifest. A runtime value, so it is never inlined as a constant.
    ("content/XBMCContentProvider.java",
     'public static final String AUTHORITY_ROOT = "org.xbmc.kodi";',
     "public static final String AUTHORITY_ROOT = org.xbmc.kodi.KodiHost.authorityRoot();"),
    ("XBMCSearchableActivity.java",
     'Uri.parse("content://org.xbmc.kodi.media/search/" + query)',
     'Uri.parse("content://" + org.xbmc.kodi.content.XBMCMediaContentProvider.AUTHORITY'
     ' + "/search/" + query)'),
    # Autostart would launch the host application's launcher activity.
    ("XBMCBroadcastReceiver.java",
     'i = manager.getLaunchIntentForPackage("org.xbmc.kodi"); '
     "i.addCategory(Intent.CATEGORY_LAUNCHER);",
     "i = new Intent(context, Splash.class);\n"
     "        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);"),
    # Don't share /sdcard/xbmc_env.properties (data/home relocation) with an installed Kodi.
    ("XBMCProperties.java",
     '"/xbmc_env.properties"',
     '"/" + KodiHost.hostPackageName() + ".xbmc_env.properties"'),
    # "Already running" check: the component lives in the host package.
    ("Splash.java",
     'task.topActivity.toString().equalsIgnoreCase( '
     '"ComponentInfo{org.xbmc.kodi/org.xbmc.kodi.Main}"))',
     "task.topActivity != null && task.topActivity.equals(\n"
     "              new android.content.ComponentName(getPackageName(), Main.class.getName())))"),
    # First-run extraction reads Kodi's assets archive instead of every assets/ entry of
    # the host APK. Entries keep their "assets/" prefix, so KODI_HOME stays <cache>/apk/assets.
    ("Splash.java",
     "import java.util.zip.ZipFile;",
     "import java.util.zip.ZipFile;\n"
     "import java.util.zip.ZipInputStream;\n"
     "import java.io.BufferedInputStream;"),
    ("Splash.java",
     "ZipFile zip; byte[] buf = new byte[4096];",
     "ZipInputStream zip;\n"
     "      byte[] buf = new byte[65536];"),
    ("Splash.java",
     "zip = new ZipFile(sPackagePath); "
     "Enumeration<? extends ZipEntry> entries = zip.entries(); "
     "mProgress.setProgress(0); "
     "mProgress.setMax(zip.size());",
     "zip = new ZipInputStream(new BufferedInputStream(\n"
     "            getAssets().open(KodiHost.ASSETS_ZIP), 65536));\n"
     "        mProgress.setProgress(0);\n"
     "        mProgress.setMax(KodiHost.assetEntryCount(mSplash));"),
    ("Splash.java",
     "while (entries.hasMoreElements()) { "
     "// Update the progress bar "
     "publishProgress(++mProgressStatus); "
     "ZipEntry e = (ZipEntry) entries.nextElement();",
     "ZipEntry e;\n"
     "        while ((e = zip.getNextEntry()) != null)\n"
     "        {\n"
     "          // Update the progress bar\n"
     "          publishProgress(++mProgressStatus);\n"),
    ("Splash.java",
     "InputStream in = zip.getInputStream(e); "
     "FileOutputStream out = new FileOutputStream(sFullPath); "
     "while ((n = in.read(buf)) > 0) out.write(buf, 0, n); "
     "in.close(); out.close();",
     "FileOutputStream out = new FileOutputStream(sFullPath);\n"
     "            while ((n = zip.read(buf)) > 0)\n"
     "              out.write(buf, 0, n);\n\n"
     "            out.close();"),
    # The original deletes the package file on read errors (legacy OBB handling); never
    # touch the host APK.
    ("Splash.java",
     'mErrorMsg = "Cannot read package."; File obb = new File(sPackagePath); obb.delete();',
     'mErrorMsg = "Cannot read package.";'),
    # Android TV 11/12 devices get the runtime storage permission instead of all-files access.
    # Hosts commonly declare WRITE_EXTERNAL_STORAGE with maxSdkVersion 29; from API 30 it grants
    # nothing beyond read access, so request READ_EXTERNAL_STORAGE there.
    ("Splash.java",
     "requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},",
     "requestPermissions(new String[]{legacyStoragePermission()},"),
    ("Splash.java",
     "permissionCheck = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE);",
     "permissionCheck = checkSelfPermission(legacyStoragePermission());"),
    ("Splash.java",
     "private boolean isAndroidTV()",
     "private static String legacyStoragePermission()\n"
     "  {\n"
     "    return Build.VERSION.SDK_INT >= 30 ? Manifest.permission.READ_EXTERNAL_STORAGE\n"
     "                                       : Manifest.permission.WRITE_EXTERNAL_STORAGE;\n"
     "  }\n\n"
     "  private boolean isAndroidTV()"),
]


def substitute(text, values, where):
    for key, value in values.items():
        text = text.replace(f"@{key}@", value)
    leftover = re.findall(r"@[A-Z_]+@", text)
    if leftover:
        fail(f"unresolved placeholders {sorted(set(leftover))} in {where}")
    return text


NATIVE_DECL = re.compile(r"native\s+([\w.<>\[\]]+)\s+(\w+)\s*\(([^)]*)\)\s*;")


def native_signatures(text):
    """{name: (return type, (parameter types))} of a Java source, with simple type names."""
    sigs = {}
    for ret, name, params in NATIVE_DECL.findall(text):
        types = tuple(p.split()[-2].split(".")[-1] for p in params.split(",") if p.strip())
        sigs[name] = (ret.split(".")[-1], types)
    return sigs


def check_engine_glue(files, engine_dir):
    for rel in ENGINE_GLUE:
        if rel not in files:
            fail(f"template for {rel} missing")
        replacement = engine_dir / rel
        if not replacement.is_file():
            fail(f"headless replacement {replacement} missing")
        expected = native_signatures(files[rel])
        actual = native_signatures(replacement.read_text(encoding="utf-8"))
        if expected != actual:
            fail(f"{replacement} declares natives {actual}, but Kodi's {rel} has {expected}")
        del files[rel]


def generate_java(kodi_root, out_java, engine_dir):
    src = kodi_root / "tools/android/packaging/xbmc/src"
    pkg_dir = out_java / APP_PACKAGE.replace(".", "/")
    values = {"APP_PACKAGE": APP_PACKAGE, "APP_NAME": APP_NAME, "APP_NAME_LC": APP_NAME_LC}
    files = {}
    for template in sorted(src.rglob("*.java.in")):
        rel = template.relative_to(src).as_posix()[: -len(".in")]
        files[rel] = substitute(template.read_text(encoding="utf-8"), values, rel)

    for rel, old, new in JAVA_PATCHES:
        if rel not in files:
            fail(f"patch target {rel} missing")
        pattern = flexible(old)
        matches = pattern.findall(files[rel])
        if len(matches) != 1:
            fail(f"patch for {rel} matched {len(matches)} times: {old[:80]}")
        files[rel] = pattern.sub(lambda _: new, files[rel])

    check_engine_glue(files, engine_dir)
    for rel, text in files.items():
        if "getIdentifier(" in text:
            fail(f"{rel} looks up resources by name; the kodi_ prefix would break it")
        dest = pkg_dir / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(text, encoding="utf-8")
    return files


# --------------------------------------------------------------------------------------------
# Resources
# --------------------------------------------------------------------------------------------

def copy_file(src, dest):
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dest)


def generate_res(kodi_root, out_res):
    pkg = kodi_root / "tools/android/packaging"
    res_src = pkg / "xbmc/res"
    values = {"APP_PACKAGE": APP_PACKAGE, "APP_NAME": APP_NAME, "APP_NAME_LC": APP_NAME_LC}

    for sub in ("layout", "drawable"):
        for f in sorted((res_src / sub).iterdir()):
            copy_file(f, out_res / sub / f.name)
    # Same layout as tools/android/packaging/Makefile.in (target "res").
    copy_file(kodi_root / "media/applaunch_screen.png", out_res / "drawable/applaunch_screen.png")
    copy_file(kodi_root / "media/applaunch_screen.png",
              out_res / "drawable-xxxhdpi/applaunch_screen.png")
    copy_file(kodi_root / "media/icon80x80.png", out_res / "drawable/ic_recommendation_80dp.png")
    for density in ("hdpi", "ldpi", "mdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        copy_file(pkg / f"media/drawable-{density}/ic_launcher.png",
                  out_res / f"drawable-{density}/ic_launcher.png")
    copy_file(pkg / "media/drawable-xhdpi/banner.png", out_res / "drawable-xhdpi/banner.png")
    for name in ("strings", "colors"):
        text = substitute((pkg / f"xbmc/{name}.xml.in").read_text(encoding="utf-8"), values, name)
        (out_res / "values").mkdir(parents=True, exist_ok=True)
        (out_res / f"values/{name}.xml").write_text(text, encoding="utf-8")
    # Not generated: res/xml/searchable.xml (the global-search activity is not declared; its
    # authority cannot follow the host applicationId) and translated values-*/strings.xml (one
    # TV-channel name; they would add locales the host application does not support).


VALUES_ELEMENT = re.compile(r'<(string|color|style|dimen|integer|bool|array|string-array)'
                            r'(\s[^>]*?)name="([^"]+)"')


def prefix_resources(out_res, java_files, out_java):
    defined = {t: set() for t in RENAMED_TYPES}
    for f in sorted(out_res.rglob("*")):
        if not f.is_file():
            continue
        rtype = f.parent.name.split("-")[0]
        if rtype == "values":
            for kind, _, name in VALUES_ELEMENT.findall(f.read_text(encoding="utf-8")):
                if kind in defined:
                    defined[kind].add(name)
        elif rtype in defined:
            defined[rtype].add(f.name.split(".")[0])

    def new_name(rtype, name):
        return RES_PREFIX + name if name in defined.get(rtype, ()) else name

    xml_ref = re.compile(r"@(" + "|".join(RENAMED_TYPES) + r")/([A-Za-z0-9_.]+)")
    for f in sorted(out_res.rglob("*")):
        if not f.is_file():
            continue
        rtype = f.parent.name.split("-")[0]
        if f.suffix == ".xml":
            text = f.read_text(encoding="utf-8")
            text = xml_ref.sub(lambda m: f"@{m.group(1)}/{new_name(m.group(1), m.group(2))}", text)
            if rtype == "values":
                text = VALUES_ELEMENT.sub(
                    lambda m: f'<{m.group(1)}{m.group(2)}name="{new_name(m.group(1), m.group(3))}"',
                    text)
            f.write_text(text, encoding="utf-8")
        if rtype == "values":
            f.rename(f.with_name(RES_PREFIX + f.name))
        elif rtype in defined:
            f.rename(f.with_name(RES_PREFIX + f.name))

    # R.style.Foo_Bar would refer to style "Foo.Bar"; Kodi defines no dotted names.
    dotted = sorted(n for names in defined.values() for n in names if "." in n)
    if dotted:
        fail(f"dotted resource names are not supported: {dotted}")
    java_ref = re.compile(r"(?<![\w.])R\.(" + "|".join(RENAMED_TYPES) + r")\.(\w+)")
    pkg_dir = out_java / APP_PACKAGE.replace(".", "/")
    for rel, text in java_files.items():
        renamed = java_ref.sub(lambda m: f"R.{m.group(1)}.{new_name(m.group(1), m.group(2))}", text)
        if renamed != text:
            (pkg_dir / rel).write_text(renamed, encoding="utf-8")
    return defined


# --------------------------------------------------------------------------------------------
# Native libraries and assets
# --------------------------------------------------------------------------------------------

# Kodi is built with an older NDK than the host application. Its objects link that NDK's libgcc
# unwinder (_Unwind_Resume) statically, while a newer libc++_shared.so uses LLVM libunwind: with
# the host's runtime, any C++ exception unwinding through Kodi code (even one Kodi catches) crashes
# the engine. Kodi therefore keeps its own runtime, under a name that cannot collide with the
# host's libc++_shared.so.
NDK_CXX_RUNTIME = "libc++_shared.so"
KODI_CXX_RUNTIME = "libc++_kodi.so"

DT_NEEDED, DT_STRTAB, DT_STRSZ, DT_SONAME = 1, 5, 10, 14
DYNAMIC_STRING_TAGS = {DT_NEEDED, DT_SONAME, 15, 29, 0x6FFFFEFB, 0x6FFFFEFC, 0x7FFFFFFD, 0x7FFFFFFF}
SHT_STRTAB, SHT_DYNAMIC, SHT_DYNSYM, SHT_GNU_VERDEF, SHT_GNU_VERNEED = 3, 6, 11, 0x6FFFFFFD, 0x6FFFFFFE


class DynamicStrings:
    """The .dynstr of a little-endian ELF shared library and every reference into it."""

    def __init__(self, data, name):
        if data[:4] != b"\x7fELF" or data[4] not in (1, 2) or data[5] != 1:
            fail(f"{name}: not a little-endian ELF file")
        self.data, self.name = data, name
        is64 = data[4] == 2
        if is64:
            phoff, shoff = struct.unpack_from("<QQ", data, 0x20)
            phentsize, phnum, shentsize, shnum = struct.unpack_from("<HHHH", data, 0x36)
            phdr, shdr, dyn = "<IIQQQQQQ", "<IIQQQQIIQQ", "<qQ"
        else:
            phoff, shoff = struct.unpack_from("<II", data, 0x1C)
            phentsize, phnum, shentsize, shnum = struct.unpack_from("<HHHH", data, 0x2A)
            phdr, shdr, dyn = "<IIIIIIII", "<IIIIIIIIII", "<iI"
        loads, dynamic = [], None
        for i in range(phnum):
            p = struct.unpack_from(phdr, data, phoff + i * phentsize)
            # (type, offset, vaddr, filesz) in both layouts
            p_type, p_offset, p_vaddr, p_filesz = (p[0], p[2], p[3], p[5]) if is64 else p[:3] + (p[4],)
            if p_type == 1:
                loads.append((p_vaddr, p_offset, p_filesz))
            elif p_type == 2:
                dynamic = (p_offset, p_filesz)
        if dynamic is None:
            fail(f"{name}: no dynamic segment")
        self.entries = []  # (tag, d_val)
        entsize = struct.calcsize(dyn)
        for off in range(dynamic[0], dynamic[0] + dynamic[1], entsize):
            tag, val = struct.unpack_from(dyn, data, off)
            if tag == 0:
                break
            self.entries.append((tag, val))
        tags = dict(self.entries)
        if DT_STRTAB not in tags or DT_STRSZ not in tags:
            fail(f"{name}: no dynamic string table")
        for vaddr, offset, filesz in loads:
            if vaddr <= tags[DT_STRTAB] < vaddr + filesz:
                self.strtab = offset + tags[DT_STRTAB] - vaddr
                break
        else:
            fail(f"{name}: dynamic string table outside the loaded segments")
        self.strsz = tags[DT_STRSZ]
        # Every other user of .dynstr, so that a rename never changes a string sharing its bytes.
        self.refs = [("dynamic", val) for tag, val in self.entries if tag in DYNAMIC_STRING_TAGS]
        sections = [struct.unpack_from(shdr, data, shoff + i * shentsize) for i in range(shnum)]
        dynstr = [i for i, s in enumerate(sections) if s[1] == SHT_STRTAB and s[4] == self.strtab]
        if not dynstr:
            fail(f"{name}: no section headers for .dynstr; cannot check its users")
        for s in sections:
            sh_type, sh_offset, sh_size, sh_link, sh_info, sh_entsize = s[1], s[4], s[5], s[6], s[7], s[9]
            if sh_link != dynstr[0] or sh_type == SHT_DYNAMIC:
                continue
            if sh_type == SHT_DYNSYM:
                if sh_entsize == 0:
                    fail(f"{name}: .dynsym has no entry size")
                self.refs += [("symbol", struct.unpack_from("<I", data, off)[0])
                              for off in range(sh_offset, sh_offset + sh_size, sh_entsize)]
            elif sh_type == SHT_GNU_VERNEED:
                off = sh_offset
                for _ in range(sh_info):
                    _, cnt, file_name, aux, nxt = struct.unpack_from("<HHIII", data, off)
                    self.refs.append(("version", file_name))
                    a = off + aux
                    for _ in range(cnt):
                        _, _, _, vna_name, vna_next = struct.unpack_from("<IHHII", data, a)
                        self.refs.append(("version", vna_name))
                        a += vna_next
                    off += nxt
            elif sh_type == SHT_GNU_VERDEF:
                off = sh_offset
                for _ in range(sh_info):
                    _, _, _, cnt, _, aux, nxt = struct.unpack_from("<HHHHIII", data, off)
                    a = off + aux
                    for _ in range(cnt):
                        vda_name, vda_next = struct.unpack_from("<II", data, a)
                        self.refs.append(("version", vda_name))
                        a += vda_next
                    off += nxt
            else:
                fail(f"{name}: unexpected section type {sh_type:#x} uses .dynstr")

    def string(self, index):
        start = self.strtab + index
        return self.data[start:self.data.index(b"\0", start)].decode("utf-8", "replace")

    def values(self, tag):
        return [self.string(val) for t, val in self.entries if t == tag]

    def rename(self, tag, old, new):
        """Renames the tag's string old to new in place (new must not be longer)."""
        old_b, new_b = old.encode(), new.encode()
        if len(new_b) > len(old_b):
            fail(f"{self.name}: cannot rename {old} to the longer {new} in place")
        renamed = 0
        for t, val in self.entries:
            if t != tag or self.string(val) != old:
                continue
            for kind, ref in self.refs:
                # Users of the same string are renamed with it (the verdef base name is the
                # SONAME); a reference into its tail would change silently.
                if val < ref < val + len(old_b) or (ref == val and kind == "symbol"):
                    fail(f"{self.name}: {old} shares .dynstr bytes with a {kind} name")
            start = self.strtab + val
            self.data[start:start + len(old_b)] = new_b + b"\0" * (len(old_b) - len(new_b))
            renamed += 1
        return renamed


def extract_libs(abi, apk, out_jni):
    count = 0
    runtime = None
    with zipfile.ZipFile(apk) as z:
        for info in z.infolist():
            parts = info.filename.split("/")
            if len(parts) != 3 or parts[0] != "lib" or not parts[2].endswith(".so"):
                continue
            if parts[1] != abi:
                fail(f"{apk} contains libraries for {parts[1]}, expected only {abi}")
            if parts[2] == KODI_CXX_RUNTIME:
                fail(f"{apk} already contains lib/{abi}/{KODI_CXX_RUNTIME}")
            data = bytearray(z.read(info))
            if parts[2] == NDK_CXX_RUNTIME:
                runtime = DynamicStrings(data, info.filename)
                if runtime.rename(DT_SONAME, NDK_CXX_RUNTIME, KODI_CXX_RUNTIME) != 1:
                    fail(f"{info.filename}: unexpected SONAME {runtime.values(DT_SONAME)}")
                parts[2] = KODI_CXX_RUNTIME
            else:
                DynamicStrings(data, info.filename).rename(DT_NEEDED, NDK_CXX_RUNTIME, KODI_CXX_RUNTIME)
            dest = out_jni / abi / parts[2]
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
            count += 1
    libs = sorted((out_jni / abi).glob("*.so"))
    if not (out_jni / abi / "libkodi.so").is_file():
        fail(f"{apk} has no lib/{abi}/libkodi.so")
    users = []
    for lib in libs:
        needed = DynamicStrings(bytearray(lib.read_bytes()), lib.name).values(DT_NEEDED)
        if NDK_CXX_RUNTIME in needed:
            fail(f"{lib.name} still needs {NDK_CXX_RUNTIME}")
        if KODI_CXX_RUNTIME in needed:
            users.append(lib.name)
    if users and runtime is None:
        fail(f"{apk} has no lib/{abi}/{NDK_CXX_RUNTIME}, needed by {users}")
    log(f"{abi}: {KODI_CXX_RUNTIME} (Kodi's {NDK_CXX_RUNTIME}) used by {', '.join(users) or 'nothing'}")
    return count


PLATFORM_TAG = re.compile(rb"<platform>android-(?:i686|x86_64|aarch64|armv7)</platform>")
ADDON_MANIFEST = "assets/system/addon-manifest.xml"


def headless_skin_entries(skin_dir):
    """{archive name: bytes} of the headless skin, installed as a Kodi system add-on."""
    entries = {}
    for f in sorted(skin_dir.rglob("*")):
        if f.is_file():
            entries[f"assets/addons/{HEADLESS_SKIN}/{f.relative_to(skin_dir).as_posix()}"] = f.read_bytes()
    if f"assets/addons/{HEADLESS_SKIN}/addon.xml" not in entries:
        fail(f"{skin_dir} has no addon.xml")
    return entries


def build_assets(apk, out_assets, kodi_root, provenance, skin_dir):
    kodi_dir = out_assets / "kodi"
    kodi_dir.mkdir(parents=True, exist_ok=True)
    archive = kodi_dir / "kodi-assets.zip"
    entries = 0
    retagged = []
    extra = headless_skin_entries(skin_dir)
    with zipfile.ZipFile(apk) as src, \
            zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as dst:
        items = [(i.filename, i) for i in src.infolist()] + [(n, None) for n in extra]
        for name, info in sorted(items, key=lambda item: item[0]):
            if not name.startswith("assets/") or name.endswith("/"):
                continue
            if any(name.startswith(f"assets/addons/{addon}/") for addon in EXCLUDED_ADDONS):
                continue
            data = src.read(info) if info is not None else extra[name]
            # System add-ons are always enabled, so Kodi can start with the headless skin.
            if name == ADDON_MANIFEST:
                if b"<addons>" not in data:
                    fail(f"unexpected {ADDON_MANIFEST}")
                data = data.replace(b"<addons>", f"<addons>\n  <addon>{HEADLESS_SKIN}</addon>".encode(), 1)
            # One archive serves every ABI. The official per-ABI builds differ only in the binary
            # add-ons' <platform> tag ("android" matches all ABIs) and in x86's unused egg stubs
            # for its two extra Cryptodome modules, which Kodi loads by library name.
            if name.endswith("/addon.xml") and PLATFORM_TAG.search(data):
                data = PLATFORM_TAG.sub(b"<platform>android</platform>", data)
                retagged.append(name)
            # Timestamp-based .pyc files record their source's build time, which changed the
            # archive, and the engine's checksum-keyed extraction, with every Kodi build. Extracted
            # sources get the extraction time, so Python never matched the recorded time anyway.
            if name.endswith(".pyc") and len(data) >= 16 and data[4:8] == b"\0\0\0\0":
                data = data[:8] + b"\0\0\0\0" + data[12:]
            entry = zipfile.ZipInfo(name, date_time=ZIP_TIME)
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.external_attr = 0o644 << 16
            dst.writestr(entry, data)
            entries += 1
    if entries == 0:
        fail(f"{apk} contains no assets")
    (kodi_dir / "kodi-assets.properties").write_text(
        f"entries={entries}\nsha256={sha256_of(archive)}\n", encoding="utf-8")
    copy_file(kodi_root / "LICENSE.md", kodi_dir / "LICENSE.md")
    (kodi_dir / "SOURCES.txt").write_text(provenance, encoding="utf-8")
    return entries, retagged


# --------------------------------------------------------------------------------------------

def main():
    here = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--properties", type=Path, default=here / "kodi.properties")
    cache_dir = os.environ.get("KODILIBANDROID_CACHE") or os.environ.get(
        "MPVLIB_KODI_CACHE", Path.home() / ".cache/kodilibandroid")
    parser.add_argument("--cache", type=Path, default=Path(cache_dir))
    parser.add_argument("--kodi-source", help="existing Kodi source tree (default: sparse clone)")
    parser.add_argument("--abis", help="comma-separated subset of apk.abis")
    parser.add_argument("--apk", action="append", default=[], metavar="ABI=PATH",
                        help="use a local Kodi APK (e.g. a source build) for ABI")
    args = parser.parse_args()

    props = load_properties(args.properties)
    abis = [a for a in props["apk.abis"].split(",") if a]
    if args.abis:
        wanted = [a.strip() for a in args.abis.split(",") if a.strip()]
        unknown = set(wanted) - set(abis)
        if unknown:
            fail(f"unsupported ABIs {sorted(unknown)}; Kodi {props['kodi.version']} ships {abis}")
        abis = wanted
    local_apks = {}
    for item in args.apk:
        abi, _, path = item.partition("=")
        if not path or not Path(path).is_file():
            fail(f"--apk {item}: expected ABI=/path/to/kodi.apk")
        local_apks[abi] = Path(path).resolve()

    args.cache.mkdir(parents=True, exist_ok=True)
    kodi_root = ensure_kodi_source(props, args.cache, args.kodi_source)

    apks = {}
    for abi in abis:
        if abi in local_apks:
            apks[abi] = local_apks[abi]
        else:
            url = props[f"apk.{abi}.url"]
            apks[abi] = download(url, args.cache / "apk" / url.rsplit("/", 1)[1],
                                 props[f"apk.{abi}.sha256"])

    out = args.out.resolve()
    if out.exists():
        shutil.rmtree(out)
    out_java, out_res, out_jni, out_assets = (out / d for d in ("java", "res", "jniLibs", "assets"))

    java_files = generate_java(kodi_root, out_java, here / "src/main/java/org/xbmc/kodi")
    generate_res(kodi_root, out_res)
    defined = prefix_resources(out_res, java_files, out_java)
    for abi in abis:
        log(f"{abi}: {extract_libs(abi, apks[abi], out_jni)} native libraries from {apks[abi].name}")

    asset_abi = CANONICAL_ASSET_ABI if CANONICAL_ASSET_ABI in abis else abis[0]
    provenance = [
        f"Kodi {props['kodi.version']} ({props['kodi.tag']}), source commit {kodi_commit(kodi_root)}",
        "Native libraries and assets repackaged from:",
    ]
    for abi in abis:
        provenance.append(f"  {abi}: {apks[abi].name} sha256={sha256_of(apks[abi])}")
    if local_apks:
        # scripts/build-kodi-source.sh applies every patch in kodi/patches to its checkout.
        provenance.append("Local APKs are source builds of the tag above with these KodiLibAndroid patches:")
        for patch in sorted((here / "patches").glob("*.patch")):
            provenance.append(f"  kodi/patches/{patch.name} sha256={sha256_of(patch)}")
    provenance += [
        f"Assets taken from the {asset_abi} package; binary add-on <platform> tags set to android.",
        "Java glue generated from tools/android/packaging/xbmc/src with package org.xbmc.kodi;",
        "patches: see kodi/scripts/prepare_kodi.py (JAVA_PATCHES); Main, XBMCMainView,",
        "XBMCVideoView and XBMCMediaSession replaced by headless versions; skin.mpvlib.headless added;",
        "left out: " + ", ".join(EXCLUDED_ADDONS) + ".",
        "Wrapper and patches: https://github.com/Riteshp2001/kodilibandroid",
        f"Source code: https://github.com/xbmc/xbmc/tree/{props['kodi.tag']}",
        "",
    ]
    entries, retagged = build_assets(apks[asset_abi], out_assets, kodi_root, "\n".join(provenance),
                                     here / "headless" / HEADLESS_SKIN)
    log(f"assets: {entries} entries from {apks[asset_abi].name}; retagged {retagged}")
    log("resources renamed: " + ", ".join(
        f"{t}={sorted(n)}" for t, n in defined.items() if n))
    log(f"done: {out}")


if __name__ == "__main__":
    main()
