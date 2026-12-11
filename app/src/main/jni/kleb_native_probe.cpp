/*
    SPDX-License-Identifier: GPL-3.0-only

    kleb skeleton proof (issue 15, deliverable 4): probes at runtime that the
    packaged llama.cpp runtime library loads and exposes its public API.
    Replaced by the real model runtime in issue 16 — no inference is wired yet.
*/
#include <jni.h>
#include <dlfcn.h>

extern "C" JNIEXPORT jstring JNICALL
Java_helium314_keyboard_latin_undo_NativeLoadProbe_nativeProbe(JNIEnv* env, jobject /*thiz*/) {
    // Kotlin's NativeLoadProbe.probe() has already loaded the library via the
    // platform loader; dlopen returns the existing handle and resolves the
    // public API symbol.
    void* handle = dlopen("libllama.so", RTLD_NOW | RTLD_LOCAL);
    if (handle == nullptr) {
        return env->NewStringUTF("libllama.so not loadable");
    }
    const void* symbol = dlsym(handle, "llama_backend_init");
    const char* result = (symbol != nullptr)
        ? "libllama.so loaded; llama_backend_init present"
        : "libllama.so loaded; llama_backend_init missing";
    dlclose(handle);
    return env->NewStringUTF(result);
}