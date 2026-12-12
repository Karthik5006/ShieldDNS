#!/usr/bin/env python3
"""Builds, signs (v2/v3), verifies, and packages ShieldDNS v2.6.0 Android APK."""
import os
import shutil
import struct
import subprocess
import zlib
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get("ANDROID_HOME", str(Path.home() / "android-sdk")))
BUILD_TOOLS = SDK / "build-tools" / "35.0.0"
PLATFORM_JAR = SDK / "platforms" / "android-35" / "android.jar"

AAPT2 = BUILD_TOOLS / "aapt2"
D8 = BUILD_TOOLS / "d8"
ZIPALIGN = BUILD_TOOLS / "zipalign"
APKSIGNER = BUILD_TOOLS / "apksigner"

BUILD_DIR = ROOT / "build"
KEYSTORE = ROOT / "debug.jks"
APK_NAME = "ShieldDNS-2.6.0-debug.apk"
OUTPUT_DIR = BUILD_DIR / "outputs"


def run(cmd):
    print("+", " ".join(str(c) for c in cmd))
    subprocess.run([str(c) for c in cmd], check=True)


def make_shield_icon(path: Path, size: int = 192):
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = bytearray()
    cx = size / 2.0
    cy = size / 2.0

    for y in range(size):
        raw.append(0)
        ny = (y - cy) / (size * 0.42)
        for x in range(size):
            nx = (x - cx) / (size * 0.42)
            r, g, b, a = 9, 13, 20, 255
            in_shield = False
            in_inner = False
            if -0.88 <= ny <= 0.92:
                half_w = 0.78 if ny < 0.05 else max(0.0, 0.78 * (1.0 - ((ny - 0.05) / 0.87) ** 1.35))
                if abs(nx) <= half_w:
                    in_shield = True
                    if -0.74 <= ny <= 0.76 and abs(nx) <= max(0.0, half_w - 0.13):
                        in_inner = True
            if in_shield:
                if in_inner:
                    r, g, b = 17, 24, 38
                    d1 = abs((ny - 0.18) - (nx + 0.06))
                    d2 = abs((ny - 0.18) + (nx + 0.06))
                    if (-0.34 <= nx <= -0.05 and -0.02 <= ny <= 0.28 and d1 < 0.11) or (
                        -0.08 <= nx <= 0.36 and -0.26 <= ny <= 0.25 and d2 < 0.11
                    ):
                        r, g, b = 16, 185, 129
                else:
                    r, g, b = 16, 185, 129
            raw.extend((r, g, b, a))

    def chunk(tag, data):
        return (
            struct.pack(">I", len(data))
            + tag
            + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
        )

    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + chunk(b"IEND", b"")
    )
    path.write_bytes(png)


def ensure_keystore():
    if KEYSTORE.exists():
        return
    run([
        "keytool", "-genkeypair", "-v",
        "-keystore", KEYSTORE,
        "-storepass", "android",
        "-keypass", "android",
        "-alias", "shielddns",
        "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
        "-dname", "CN=Android Debug, O=Android, C=US",
    ])


def main():
    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    BUILD_DIR.mkdir(parents=True)
    gen_dir = BUILD_DIR / "gen"
    obj_dir = BUILD_DIR / "obj"
    dex_dir = BUILD_DIR / "dex"
    flat_dir = BUILD_DIR / "flat"
    for d in (gen_dir, obj_dir, dex_dir, flat_dir):
        d.mkdir(parents=True)


    for rf in sorted((ROOT / "res").rglob("*")):
        if rf.is_file():
            run([AAPT2, "compile", rf, "-o", flat_dir])
    flat_files = sorted(flat_dir.glob("*.flat"))

    res_apk = BUILD_DIR / "res.apk"
    run([
        AAPT2, "link",
        "-A", ROOT / "assets",
        "-o", res_apk,
        "-I", PLATFORM_JAR,
        "--manifest", ROOT / "AndroidManifest.xml",
        "--java", gen_dir,
        "--min-sdk-version", "26",
        "--target-sdk-version", "35",
        *flat_files,
    ])

    java_files = sorted(list((ROOT / "src").rglob("*.java")) + list(gen_dir.rglob("*.java")))
    run([
        "javac", "--release", "17",
        "-classpath", PLATFORM_JAR,
        "-d", obj_dir,
        *java_files,
    ])

    class_files = sorted(obj_dir.rglob("*.class"))
    run([
        D8, "--release", "--min-api", "26",
        "--lib", PLATFORM_JAR,
        "--output", dex_dir,
        *class_files,
    ])

    unsigned_apk = BUILD_DIR / "unsigned.apk"
    shutil.copyfile(res_apk, unsigned_apk)
    with zipfile.ZipFile(unsigned_apk, "a", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(dex_dir / "classes.dex", "classes.dex")

    aligned_apk = BUILD_DIR / "aligned.apk"
    run([ZIPALIGN, "-f", "4", unsigned_apk, aligned_apk])

    ensure_keystore()
    final_apk = BUILD_DIR / APK_NAME
    run([
        APKSIGNER, "sign",
        "--ks", KEYSTORE,
        "--ks-pass", "pass:android",
        "--key-pass", "pass:android",
        "--ks-key-alias", "shielddns",
        "--v1-signing-enabled", "true",
        "--v2-signing-enabled", "true",
        "--v3-signing-enabled", "true",
        "--out", final_apk,
        aligned_apk,
    ])
    run([APKSIGNER, "verify", "--verbose", final_apk])

    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    apk_zip = OUTPUT_DIR / "ShieldDNS-2.6.0-debug.apk.zip"
    src_zip = OUTPUT_DIR / "ShieldDNS-2.6.0-source.zip"

    with zipfile.ZipFile(apk_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(final_apk, APK_NAME)

    with zipfile.ZipFile(src_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in sorted(ROOT.rglob("*")):
            if not p.is_file():
                continue
            rel = p.relative_to(ROOT)
            if rel.parts[0] not in {"src","res","assets","tests","tools","README.md","AndroidManifest.xml","dev","env.sh",".gitignore","docs"} or p.suffix in {".jks",".keystore",".pyc"}:
                continue
            zf.write(p, f"ShieldDNS-2.6.0-source/{rel.as_posix()}")

    print(f"\nSUCCESS: {final_apk} ({final_apk.stat().st_size:,} bytes)")
    print(f"APK ZIP: {apk_zip} ({apk_zip.stat().st_size:,} bytes)")
    print(f"SRC ZIP: {src_zip} ({src_zip.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
