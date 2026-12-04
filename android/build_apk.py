#!/usr/bin/env python3
"""Build Garden Tracker.apk with the raw Android build tools (no Gradle)."""
import argparse, json, os, re, secrets, shutil, subprocess, sys, time, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
OPT = Path.home() / ".local/opt"
JDK = OPT / "jdk21"
SDK = OPT / "android-sdk"
BT = SDK / "build-tools/35.0.1"
ANDROID_JAR = SDK / "platforms/android-35/android.jar"
PKG = "io.github.rodavok.garden"
NAME = "GardenTracker"
DEFAULT_SERVER = "http://garden.local/"

env = dict(os.environ, JAVA_HOME=str(JDK), PATH=f"{JDK}/bin:{os.environ['PATH']}")


def run(*cmd):
    subprocess.run([str(c) for c in cmd], check=True, env=env)


def normalize(s):
    s = s.strip()
    if not re.match(r"(?i)^https?://", s):
        s = "http://" + s
    return s if s.endswith("/") else s + "/"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--server", default=DEFAULT_SERVER)
    server = normalize(ap.parse_args().server)

    build, dist, ks = HERE / "build", HERE / "dist", HERE / "keystore"
    shutil.rmtree(build, ignore_errors=True)
    for d in (build / "classes", dist):
        d.mkdir(parents=True, exist_ok=True)

    # 0. unit test on the desktop JVM
    tdir = build / "test"
    tdir.mkdir()
    sa = HERE / "src" / Path(*PKG.split(".")) / "ServerAddress.java"
    tt = HERE / "test" / Path(*PKG.split(".")) / "ServerAddressTest.java"
    run(JDK / "bin/javac", "-d", tdir, sa, tt)
    run(JDK / "bin/java", "-cp", tdir, f"{PKG}.ServerAddressTest")

    # 1. BuildConfig
    gen = build / "gen" / Path(*PKG.split("."))
    gen.mkdir(parents=True)
    (gen / "BuildConfig.java").write_text(
        f"package {PKG};\npublic final class BuildConfig {{\n"
        f"    public static final String DEFAULT_SERVER = {json.dumps(server)};\n}}\n")

    # 2. resources + manifest
    run(BT / "aapt2", "compile", "--dir", HERE / "res", "-o", build / "res.zip")
    now = int(time.time() // 60) - 29_000_000  # minutes since a fixed-ish epoch; always increasing
    unsigned = build / "unsigned.apk"
    run(BT / "aapt2", "link", "-I", ANDROID_JAR, "--manifest", HERE / "AndroidManifest.xml",
        "--min-sdk-version", "26", "--target-sdk-version", "34",
        "--version-code", now, "--version-name", time.strftime("%Y.%m.%d"),
        "--java", build / "gen", "-o", unsigned, build / "res.zip")

    # 3. code
    srcs = [str(p) for p in (HERE / "src").rglob("*.java")] + [str(p) for p in (build / "gen").rglob("*.java")]
    run(JDK / "bin/javac", "--release", "11", "-classpath", ANDROID_JAR, "-d", build / "classes", *srcs)
    classes = [str(p) for p in (build / "classes").rglob("*.class")]
    run(BT / "d8", "--release", "--min-api", "26", "--lib", ANDROID_JAR, "--output", build, *classes)
    with zipfile.ZipFile(unsigned, "a") as z:
        z.write(build / "classes.dex", "classes.dex")

    # 4. align + sign
    aligned = build / "aligned.apk"
    run(BT / "zipalign", "-p", "-f", "4", unsigned, aligned)
    ks.mkdir(exist_ok=True)
    keystore, pwfile = ks / "garden.jks", ks / "password.txt"
    if not keystore.exists():
        pw = secrets.token_urlsafe(18)
        pwfile.write_text(pw)
        pwfile.chmod(0o600)
        run(JDK / "bin/keytool", "-genkeypair", "-keystore", keystore, "-alias", "garden",
            "-keyalg", "RSA", "-keysize", "3072", "-validity", "36500",
            "-storepass", pw, "-keypass", pw, "-dname", "CN=Garden Tracker")
    pw = pwfile.read_text().strip()
    out = dist / f"{NAME}-{time.strftime('%Y%m%d')}.apk"
    run(BT / "apksigner", "sign", "--ks", keystore, "--ks-key-alias", "garden",
        "--ks-pass", f"pass:{pw}", "--out", out, aligned)
    run(BT / "apksigner", "verify", out)
    out.with_name(out.name + ".idsig").unlink(missing_ok=True)
    shutil.rmtree(build)
    print(f"\nBuilt {out} ({out.stat().st_size // 1024} KB), server {server}")


if __name__ == "__main__":
    main()
