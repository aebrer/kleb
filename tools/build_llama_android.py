#!/usr/bin/env python3
"""Cross-compile llama.cpp for kleb's arm64-v8a target and stage the shared
libraries into app/src/main/jniLibs/arm64-v8a/.

This is the reproducible build behind the prebuilt .so files committed to the
repo (issue 15, deliverable 4: native llama.cpp for arm64-v8a). Re-run it after
any update of third_party/llama.cpp and commit the regenerated libraries, so a
plain `./gradlew assembleDebug` keeps working without the cross-build.

Requirements: cmake, ninja, and the pinned NDK (see VENDORS.md).
Usage: python3 tools/build_llama_android.py [--ndk PATH] [--api LEVEL]
"""

import argparse
import glob
import hashlib
import os
import shutil
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
LLAMA_SRC = REPO / "third_party" / "llama.cpp"
BUILD_DIR = LLAMA_SRC / "build"  # matches the repo-wide "build" gitignore rule
OUT_DIR = REPO / "app" / "src" / "main" / "jniLibs" / "arm64-v8a"

# Pinned to the NDK version in app/build.gradle.kts (ndkVersion).
NDK_VERSION = "28.2.13676358"
# bionic only declares posix_madvise/POSIX_MADV_* at API >= 23 (llama-mmap.cpp
# uses them under _POSIX_MAPPED_FILES). kleb's target devices are API 33+;
# libllama.so will not load below API 23 — NativeLoadProbe reports that
# gracefully instead of crashing.
ANDROID_API = 23

LIBS = ["libggml.so", "libggml-base.so", "libggml-cpu.so", "libllama.so"]

# Library-only configuration: no tests/examples/tools/server/app/common, CPU
# backend only, no native-arch optimization (cross-compile), no ccache.
CMAKE_ARGS = [
    "-G", "Ninja",
    "-DCMAKE_BUILD_TYPE=Release",
    "-DBUILD_SHARED_LIBS=ON",
    "-DLLAMA_BUILD_TESTS=OFF",
    "-DLLAMA_BUILD_EXAMPLES=OFF",
    "-DLLAMA_BUILD_TOOLS=OFF",
    "-DLLAMA_BUILD_SERVER=OFF",
    "-DLLAMA_BUILD_APP=OFF",
    "-DLLAMA_BUILD_UI=OFF",
    "-DLLAMA_BUILD_COMMON=OFF",
    "-DGGML_NATIVE=OFF",
    "-DGGML_CCACHE=OFF",
    "-DGGML_BUILD_TESTS=OFF",
    "-DGGML_BUILD_EXAMPLES=OFF",
    # ggml defaults OpenMP ON. The NDK cross-build then "finds" OpenMP in
    # clang's resource dir and links the build-machine-only libomp.so as a
    # DT_NEEDED dependency — libomp is not an Android system library and is
    # never packaged, so the staged .so would fail to load on-device
    # ("library libomp.so not found"). ggml-cpu falls back to its own
    # pthread threadpool without OpenMP; revisit if issue 16's inference
    # throughput ever demands it.
    "-DGGML_OPENMP=OFF",
]


def find_ndk(explicit: str | None) -> Path:
    if explicit:
        ndk = Path(explicit)
    else:
        env = os.environ.get("ANDROID_NDK_HOME") or os.environ.get("ANDROID_NDK_ROOT")
        ndk = Path(env) if env else Path.home() / "Android" / "Sdk" / "ndk" / NDK_VERSION
    toolchain = ndk / "build" / "cmake" / "android.toolchain.cmake"
    if not toolchain.is_file():
        sys.exit(f"error: no NDK CMake toolchain at {toolchain} "
                 f"(pass --ndk or set ANDROID_NDK_HOME; expected {NDK_VERSION})")
    return ndk


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--ndk", help="NDK directory (default: $ANDROID_NDK_HOME or "
                                      f"~/Android/Sdk/ndk/{NDK_VERSION})")
    parser.add_argument("--api", type=int, default=ANDROID_API,
                        help=f"ANDROID_PLATFORM level (default: {ANDROID_API})")
    args = parser.parse_args()

    if not (LLAMA_SRC / "CMakeLists.txt").is_file():
        sys.exit(f"error: {LLAMA_SRC} not found — see VENDORS.md for the vendoring setup")
    ndk = find_ndk(args.ndk)
    print(f"NDK: {ndk}")

    configure = [
        "cmake", "-S", str(LLAMA_SRC), "-B", str(BUILD_DIR),
        f"-DCMAKE_TOOLCHAIN_FILE={ndk / 'build/cmake/android.toolchain.cmake'}",
        "-DANDROID_ABI=arm64-v8a",
        f"-DANDROID_PLATFORM=android-{args.api}",
        *CMAKE_ARGS,
    ]
    print("configuring:", " ".join(configure))
    subprocess.run(configure, check=True)

    print("building...")
    subprocess.run(["cmake", "--build", str(BUILD_DIR), "-j",
                    str(os.cpu_count() or 4)], check=True)

    # Strip and stage.
    strip = glob.glob(str(ndk / "toolchains/llvm/prebuilt/*/bin/llvm-strip"))
    if not strip:
        sys.exit(f"error: llvm-strip not found under {ndk}")
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for lib in LIBS:
        src = BUILD_DIR / "bin" / lib
        if not src.is_file():
            sys.exit(f"error: build did not produce {src}")
        dst = OUT_DIR / lib
        shutil.copy2(src, dst)
        subprocess.run([strip[0], dst], check=True)
        digest = hashlib.sha256(dst.read_bytes()).hexdigest()
        print(f"staged {dst.relative_to(REPO)}  {dst.stat().st_size / 1048576:.1f} MB  sha256:{digest[:16]}")

    print("done. Commit the regenerated libraries under app/src/main/jniLibs/arm64-v8a/.")


if __name__ == "__main__":
    main()