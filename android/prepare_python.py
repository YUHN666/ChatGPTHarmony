"""Build the Android CPython runtime for both the SDK-only and Gradle builds."""
import argparse
import hashlib
import os
from pathlib import Path, PurePosixPath
import shutil
import subprocess
import tarfile
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent
CACHE = ROOT.parent / ".build-tools" / "android" / "python"
VERSION = "3.14.11"
TARGETS = {
    "arm64-v8a": ("aarch64", "7d4ee7897a964d7045a4f0938d19491583a5e747165d69ad25dfa038189e8ab4"),
    "x86_64": ("x86_64", "01b813a6500a0408a5294883dec293ccd8aff1c8a906e4701aa097176c4b0cd0"),
}
MODULES = set("""math cmath array binascii zlib unicodedata _statistics _decimal
    _random _json _bisect _heapq _struct _datetime _csv _pickle _queue _elementtree
    _md5 _sha1 _sha2 _sha3 _blake2 _multibytecodec _codecs_cn _codecs_jp _codecs_kr
    _codecs_hk _codecs_tw _codecs_iso2022""".split())
OMIT = set("""test tests idlelib turtledemo ensurepip venv site-packages tkinter
    ctypes concurrent multiprocessing subprocess.py socket.py ssl.py pydoc_data
    asyncio http xmlrpc ftplib.py smtplib.py imaplib.py poplib.py sqlite3
    _pyrepl unittest distutils webbrowser.py""".split())


def distribution(cpu, digest):
    CACHE.mkdir(parents=True, exist_ok=True)
    name = f"python-{VERSION}-{cpu}-linux-android.tar.gz"
    path = CACHE / name
    if path.exists() and hashlib.sha256(path.read_bytes()).hexdigest() == digest:
        return path
    url = f"https://www.python.org/ftp/python/{VERSION}/{name}"
    print(f"Downloading {url}", flush=True)
    with urllib.request.urlopen(url, timeout=120) as response:
        data = response.read(32 << 20)
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f"SHA-256 mismatch: {name}")
    path.write_bytes(data)
    return path


def llvm(tool):
    exe = tool + (".exe" if os.name == "nt" else "")
    bins = []
    if os.getenv("LIGHTCHAT_LLVM"):
        bins.append(Path(os.environ["LIGHTCHAT_LLVM"]))
    if os.getenv("ANDROID_NDK_HOME"):
        bins.extend(Path(os.environ["ANDROID_NDK_HOME"]).glob("toolchains/llvm/prebuilt/*/bin"))
    if os.name == "nt":
        for drive in ("C:", "D:"):
            bins.append(Path(drive + "/DevEco Studio/sdk/default/openharmony/native/llvm/bin"))
    for folder in bins:
        if (folder / exe).is_file():
            return folder / exe
    if shutil.which(exe):
        return Path(shutil.which(exe))
    raise RuntimeError(f"Set LIGHTCHAT_LLVM to the LLVM bin directory containing {exe}")


def bridge(cpu, lib, jdk):
    # The JDK's JNI function table is portable. Use Android LP64 types, never
    # the host-specific Windows calling convention or host C library headers.
    with tempfile.TemporaryDirectory() as temp:
        tmp = Path(temp)
        (tmp / "stdio.h").write_text("", encoding="ascii")
        (tmp / "jni_md.h").write_text(
            '#define JNIEXPORT __attribute__((visibility("default")))\n'
            '#define JNIIMPORT\n#define JNICALL\n'
            'typedef int jint; typedef long long jlong; typedef signed char jbyte;\n',
            encoding="ascii")
        obj = tmp / "bridge.o"
        subprocess.run([llvm("clang"), f"--target={cpu}-linux-android26", "-fPIC",
                        "-ffreestanding", "-fno-stack-protector", "-fvisibility=hidden",
                        "-O2", "-Wall", "-Werror", "-I", tmp, "-I", jdk / "include",
                        "-c", ROOT / "python/bridge.c", "-o", obj], check=True)
        subprocess.run([llvm("ld.lld"), "-shared", "-z", "max-page-size=16384",
                        "-z", "relro", "-z", "now", "-z", "noexecstack", "--hash-style=both",
                        "-soname", "liblightpy.so", "-o", lib / "liblightpy.so",
                        obj, "-L", lib, "-lpython3.14"], check=True)


def collect(archive, lib, assets, common):
    lib.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive, "r:gz") as tg:
        for member in tg:
            name = PurePosixPath(member.name)
            if not member.isfile() or ".." in name.parts:
                continue
            if str(name) == "prefix/lib/libpython3.14.so":
                dest = lib / name.name
            elif name.is_relative_to("prefix/lib/python3.14"):
                path = name.relative_to("prefix/lib/python3.14")
                mod = name.name.split(".")[0]
                if path.parts[0] == "lib-dynload" and mod in MODULES and name.suffix == ".so":
                    dest = lib / f"libpy_{mod}.so"
                elif common and name.name == "LICENSE.txt":
                    dest = assets / "PYTHON-LICENSE.txt"
                elif (common and name.suffix == ".py" and not set(path.parts) & OMIT
                      and not name.name.startswith("_sysconfigdata_")):
                    dest = assets / "python" / path
                else:
                    continue
            else:
                continue
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(tg.extractfile(member).read())
    for item in ("math", "_random", "_statistics", "_decimal", "_struct"):
        if not (lib / f"libpy_{item}.so").is_file():
            raise ValueError(f"Missing extension {item}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    assets = args.out / "assets"
    assets.mkdir(parents=True, exist_ok=True)
    bootstrap = (ROOT / "python/runner.py").read_text(encoding="utf-8")
    extensions = None
    for abi, (cpu, sha) in TARGETS.items():
        lib = args.out / "lib" / abi
        collect(distribution(cpu, sha), lib, assets, abi == "arm64-v8a")
        bridge(cpu, lib, args.jdk)
        packaged = sorted(f.stem[6:] for f in lib.glob("libpy_*.so") if f.stem[6:] in MODULES)
        if extensions is not None and extensions != packaged:
            raise ValueError(f"Different bundled extensions for {abi}")
        extensions = packaged
    (assets / "lightchat_runner.py").write_text(
        f"_extensions = {extensions!r}\n" + bootstrap, encoding="utf-8")
    for entry in ("PYTHON-LICENSE.txt", "python/encodings/__init__.py", "python/_android_support.py"):
        if not (assets / entry).is_file():
            raise ValueError(f"Missing {entry}")
    if args.apk:
        with zipfile.ZipFile(args.apk, "a") as apk:
            for file in sorted(args.out.rglob("*")):
                if file.is_file():
                    # zipimport must load encodings before zlib is available.
                    mode = zipfile.ZIP_STORED if file.suffix == ".py" else zipfile.ZIP_DEFLATED
                    apk.write(file, file.relative_to(args.out).as_posix(), compress_type=mode)


if __name__ == "__main__":
    main()
