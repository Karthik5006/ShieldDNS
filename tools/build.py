#!/usr/bin/env python3
"""Builds, signs (v2/v3), verifies, and packages ShieldDNS v2.7.0 Android APK."""
import os
import shutil
import sys
import subprocess
import xml.etree.ElementTree as ET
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
VERSION = ET.parse(ROOT / "AndroidManifest.xml").getroot().get(
    "{http://schemas.android.com/apk/res/android}versionName")
RELEASE = sys.argv[1:] == ["--release"]
VARIANT = "release" if RELEASE else "debug"
APK_NAME = f"ShieldDNS-{VERSION}-{VARIANT}.apk"
OUTPUT_DIR = BUILD_DIR / "outputs"


def run(cmd):
    print("+", " ".join(str(c) for c in cmd))
    subprocess.run([str(c) for c in cmd], check=True)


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


def signing_options():
    if not RELEASE:
        ensure_keystore()
        return [KEYSTORE, "pass:android", "pass:android", "shielddns"]
    variables = ["SHIELD_KEYSTORE", "SHIELD_STORE_PASSWORD", "SHIELD_KEY_PASSWORD", "SHIELD_ALIAS"]
    missing = [k for k in variables if not os.environ.get(k)]
    if missing:
        sys.exit("Release signing requires " + ", ".join(missing))
    key = Path(os.environ["SHIELD_KEYSTORE"]).expanduser().resolve()
    if not key.is_file() or ROOT in key.parents:
        sys.exit("Use a private keystore outside the source tree")
    return [key, "env:SHIELD_STORE_PASSWORD", "env:SHIELD_KEY_PASSWORD", os.environ["SHIELD_ALIAS"]]


def main():
    if sys.argv[1:] not in ([], ["--release"]):
        sys.exit("Usage: build.py [--release]")
    key, store_pass, key_pass, alias = signing_options()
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

    final_apk = BUILD_DIR / APK_NAME
    run([
        APKSIGNER, "sign",
        "--ks", key,
        "--ks-pass", store_pass,
        "--key-pass", key_pass,
        "--ks-key-alias", alias,
        "--v1-signing-enabled", "true",
        "--v2-signing-enabled", "true",
        "--v3-signing-enabled", "true",
        "--out", final_apk,
        aligned_apk,
    ])
    run([ZIPALIGN, "-c", "4", final_apk])
    run([APKSIGNER, "verify", "--verbose", "--print-certs", final_apk])

    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    apk_zip = OUTPUT_DIR / (APK_NAME + ".zip")
    src_zip = OUTPUT_DIR / f"ShieldDNS-{VERSION}-source.zip"

    with zipfile.ZipFile(apk_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(final_apk, APK_NAME)

    with zipfile.ZipFile(src_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in sorted(ROOT.rglob("*")):
            if not p.is_file():
                continue
            rel = p.relative_to(ROOT)
            if rel.parts[0] not in {"src","res","assets","tests","tools","README.md","AndroidManifest.xml","dev","env.sh",".gitignore","docs"} or p.suffix in {".jks",".keystore",".pyc",".p12",".pfx",".key",".pem"}:
                continue
            zf.write(p, f"ShieldDNS-{VERSION}-source/{rel.as_posix()}")

    print(f"\nSUCCESS: {final_apk} ({final_apk.stat().st_size:,} bytes)")
    print(f"APK ZIP: {apk_zip} ({apk_zip.stat().st_size:,} bytes)")
    print(f"SRC ZIP: {src_zip} ({src_zip.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
