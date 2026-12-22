/*
    SPDX-License-Identifier: GPL-3.0-only

    kleb undo runtime (issue 16): native inference over the vendored llama.cpp.

    Implements the two-choice commit shape validated on the OnePlus 11 by the
    wayfinder prototype (issue 8, branch prototype/op11-latency, never merged):
    one forward pass over the prompt, then a calibrated comparison of the TWO
    candidate tokens' logits at the last position — undo ("no") fires only
    above the margin bar (kUndoMarginBar); never free generation, never raw
    argmax. The Kotlin
    side (LlamaUndoModelRuntime) builds the prompt, maps the verdict to an undo
    decision, and confines every call to a single worker thread; this file keeps
    all model state on that thread too.

    The llama.cpp API is resolved through the platform loader (dlopen/dlsym),
    following NativeLoadProbe's pattern: the prebuilt libraries are packaged for
    arm64-v8a only, so a link-time dependency would break the other ABIs' builds.
    Kotlin loads libllama.so via System.loadLibrary first; the dlopen below then
    returns the existing handle. Non-arm64 ABIs build fine and fail gracefully
    at runtime (the Kotlin bridge reports the load failure; nothing crashes).
*/
#include <jni.h>
#include <dlfcn.h>
#include <math.h>
#include <string.h>
#include <time.h>

#include <pthread.h>

#include <llama.h>

/* ---- llama.cpp C API resolved via dlsym (see header comment) ---- */

typedef void (*fn_llama_log_set)(ggml_log_callback, void*);
typedef void (*fn_llama_backend_init)(void);
typedef struct llama_model_params (*fn_llama_model_default_params)(void);
typedef struct llama_context_params (*fn_llama_context_default_params)(void);
typedef struct llama_model* (*fn_llama_model_load_from_file)(const char*, struct llama_model_params);
typedef const struct llama_vocab* (*fn_llama_model_get_vocab)(const struct llama_model*);
typedef struct llama_context* (*fn_llama_init_from_model)(struct llama_model*, struct llama_context_params);
typedef struct llama_batch_ext* (*fn_llama_batch_ext_init)(struct llama_context*);
typedef void (*fn_llama_batch_ext_clear)(struct llama_batch_ext*);
typedef int32_t (*fn_llama_batch_ext_add_token)(struct llama_batch_ext*, llama_seq_id, llama_token);
typedef bool (*fn_llama_batch_ext_set_pos)(struct llama_batch_ext*, int32_t, const llama_pos*);
typedef bool (*fn_llama_batch_ext_set_output_logits)(struct llama_batch_ext*, int32_t, bool);
typedef void (*fn_llama_batch_ext_free)(struct llama_batch_ext*);
typedef int32_t (*fn_llama_process)(struct llama_context*, enum llama_process_type, struct llama_batch_ext*);
typedef llama_memory_t (*fn_llama_get_memory)(const struct llama_context*);
typedef void (*fn_llama_memory_clear)(llama_memory_t, bool);
typedef float* (*fn_llama_get_logits_ith)(struct llama_context*, int32_t);
typedef int32_t (*fn_llama_tokenize)(const struct llama_vocab*, const char*, int32_t, llama_token*, int32_t, bool, bool);
typedef int32_t (*fn_llama_vocab_n_tokens)(const struct llama_vocab*);
typedef struct llama_adapter_lora* (*fn_llama_adapter_lora_init)(struct llama_model*, const char*);
typedef int32_t (*fn_llama_set_adapters_lora)(struct llama_context*, struct llama_adapter_lora**, size_t, float*);
typedef void (*fn_llama_adapter_lora_free)(struct llama_adapter_lora*);
typedef void (*fn_llama_free)(struct llama_context*);
typedef void (*fn_llama_model_free)(struct llama_model*);

struct api {
    fn_llama_log_set log_set;
    fn_llama_backend_init backend_init;
    fn_llama_model_default_params model_default_params;
    fn_llama_context_default_params context_default_params;
    fn_llama_model_load_from_file model_load_from_file;
    fn_llama_model_get_vocab model_get_vocab;
    fn_llama_init_from_model init_from_model;
    fn_llama_batch_ext_init batch_ext_init;
    fn_llama_batch_ext_clear batch_ext_clear;
    fn_llama_batch_ext_add_token batch_ext_add_token;
    fn_llama_batch_ext_set_pos batch_ext_set_pos;
    fn_llama_batch_ext_set_output_logits batch_ext_set_output_logits;
    fn_llama_batch_ext_free batch_ext_free;
    fn_llama_process process;
    fn_llama_get_memory get_memory;
    fn_llama_memory_clear memory_clear;
    fn_llama_get_logits_ith get_logits_ith;
    fn_llama_tokenize tokenize;
    fn_llama_vocab_n_tokens vocab_n_tokens;
    fn_llama_adapter_lora_init adapter_lora_init;
    fn_llama_set_adapters_lora set_adapters_lora;
    fn_llama_adapter_lora_free adapter_lora_free;
    fn_llama_free free;
    fn_llama_model_free model_free;
};

/* ---- model state: confined to the single Kotlin worker thread ---- */

struct kur_state {
    struct llama_model* model;
    struct llama_context* ctx;
    const struct llama_vocab* vocab;
    struct llama_batch_ext* batch;
    struct llama_adapter_lora* adapter;
    int32_t n_past;
};

static struct kur_state g_st;
static struct api g_api;
static int g_loaded = 0;
static int g_backend_started = 0;

/* Serializes load/commit/unload across runtime instances: a replacement
 * runtime runs on a different Kotlin worker, so worker confinement alone
 * cannot stop a new load overlapping an old unload. Every JNI entry holds
 * this for the whole call. */
static pthread_mutex_t g_kur_mutex = PTHREAD_MUTEX_INITIALIZER;

/* RAII guard over g_kur_mutex (no C++ STL dependency in this NDK build). */
struct kur_lock {
    kur_lock() { pthread_mutex_lock(&g_kur_mutex); }
    ~kur_lock() { pthread_mutex_unlock(&g_kur_mutex); }
};

/* Undo fires only above this no-over-yes logit margin. Calibrated 2026-12-13
 * as the single-objective argmin over 603 labeled rows (1 wrong of 603). */
static constexpr float kUndoMarginBar = 7.28f;

static double now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000.0 + ts.tv_nsec / 1e6;
}

/* Suppress llama.cpp's per-graph debug spam; keep warnings and errors. */
static void kur_log(enum ggml_log_level level, const char* text, void* ud) {
    (void)ud;
    if (level >= GGML_LOG_LEVEL_WARN) {
        fputs(text, stderr);
    }
}

/* Resolve the API surface from the loaded libllama.so. Returns 0 on success. */
static int kur_resolve_api(void) {
    void* handle = dlopen("libllama.so", RTLD_NOW | RTLD_LOCAL);
    if (handle == nullptr) {
        return 1;
    }
#define KUR_SYM(field, name) g_api.field = (fn_##name)dlsym(handle, #name); \
    if (g_api.field == nullptr) return 2;
    KUR_SYM(log_set, llama_log_set)
    KUR_SYM(backend_init, llama_backend_init)
    KUR_SYM(model_default_params, llama_model_default_params)
    KUR_SYM(context_default_params, llama_context_default_params)
    KUR_SYM(model_load_from_file, llama_model_load_from_file)
    KUR_SYM(model_get_vocab, llama_model_get_vocab)
    KUR_SYM(init_from_model, llama_init_from_model)
    KUR_SYM(batch_ext_init, llama_batch_ext_init)
    KUR_SYM(batch_ext_clear, llama_batch_ext_clear)
    KUR_SYM(batch_ext_add_token, llama_batch_ext_add_token)
    KUR_SYM(batch_ext_set_pos, llama_batch_ext_set_pos)
    KUR_SYM(batch_ext_set_output_logits, llama_batch_ext_set_output_logits)
    KUR_SYM(batch_ext_free, llama_batch_ext_free)
    KUR_SYM(process, llama_process)
    KUR_SYM(get_memory, llama_get_memory)
    KUR_SYM(memory_clear, llama_memory_clear)
    KUR_SYM(get_logits_ith, llama_get_logits_ith)
    KUR_SYM(tokenize, llama_tokenize)
    KUR_SYM(vocab_n_tokens, llama_vocab_n_tokens)
    KUR_SYM(adapter_lora_init, llama_adapter_lora_init)
    KUR_SYM(set_adapters_lora, llama_set_adapters_lora)
    KUR_SYM(adapter_lora_free, llama_adapter_lora_free)
    KUR_SYM(free, llama_free)
    KUR_SYM(model_free, llama_model_free)
#undef KUR_SYM
    dlclose(handle); /* the platform loader keeps the library alive */
    return 0;
}

/* Returns 0 on success; cold_ms receives wall-clock load time. [lora] may be
 * null/empty for the bare base model; a non-empty path attaches the judgment
 * adapter to the model (the vendored API: llama_adapter_lora_init, valid until
 * the model is freed). */
static int kur_load(const char* path, const char* lora, uint32_t n_ctx, int32_t n_threads, double* cold_ms) {
    double t0 = now_ms();

    if (g_loaded) {
        *cold_ms = 0.0;
        return 0; /* idempotent: already loaded — state stays intact */
    }
    /* Zeroed only on the real load path: zeroing before the guard above would
     * destroy the live model/ctx/vocab/batch on a second in-process load and
     * still report success, crashing the next commit on a null vocab. */
    memset(&g_st, 0, sizeof(g_st));
    int rc = kur_resolve_api();
    if (rc != 0) {
        *cold_ms = now_ms() - t0;
        return rc;
    }

    if (!g_backend_started) {
        g_api.log_set(kur_log, nullptr);
        g_api.backend_init();
        g_backend_started = 1;
    }

    struct llama_model_params mparams = g_api.model_default_params();
    mparams.n_gpu_layers = 0; /* CPU-only: the validated shape (issue 8) */
    g_st.model = g_api.model_load_from_file(path, mparams);
    if (!g_st.model) {
        *cold_ms = now_ms() - t0;
        return 3;
    }
    g_st.vocab = g_api.model_get_vocab(g_st.model);

    if (lora != nullptr && lora[0] != '\0') {
        g_st.adapter = g_api.adapter_lora_init(g_st.model, lora);
        if (!g_st.adapter) {
            g_api.model_free(g_st.model);
            g_st.model = nullptr;
            *cold_ms = now_ms() - t0;
            return 6; /* adapter attach failed */
        }
    }

    struct llama_context_params cparams = g_api.context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_threads = n_threads;
    cparams.n_batch = 512;
    g_st.ctx = g_api.init_from_model(g_st.model, cparams);
    if (!g_st.ctx) {
        g_api.model_free(g_st.model);
        g_st.model = nullptr;
        *cold_ms = now_ms() - t0;
        return 4;
    }

    g_st.batch = g_api.batch_ext_init(g_st.ctx);
    /* Init alone only registers the adapter: this llama.cpp generation applies
     * adapters per context with explicit scales (measured: init-only leaves the
     * base model's logits untouched, and the judgment silently runs base). */
    if (g_st.adapter) {
        struct llama_adapter_lora* adapters[1] = { g_st.adapter };
        float scale = 1.0f;
        if (g_api.set_adapters_lora(g_st.ctx, adapters, 1, &scale) != 0) {
            *cold_ms = now_ms() - t0;
            return 6; /* adapter not applied */
        }
    }
    g_st.n_past = 0;
    g_loaded = 1;
    *cold_ms = now_ms() - t0;
    return 0;
}

/* Tokenize to exactly one token; -1 if the candidate is not a single token
 * (the two-choice contract requires single-token candidates). */
static int32_t kur_one_token(const char* s) {
    llama_token tok[4];
    int32_t n = g_api.tokenize(g_st.vocab, s, (int32_t)strlen(s), tok, 4, false, false);
    if (n != 1) return -1;
    return tok[0];
}

struct kur_result {
    int prompt_tokens;
    double prompt_ms;
    double total_ms;
    char verdict[64];
    double p_a;
    double p_b;
    int error;
};

/* One two-choice judgment (issue 16 contract, CommitPrompt): ONE prompt
 * prefill on a fresh context, then a calibrated comparison of the two
 * single-token candidates' logits at the last position — undo fires only
 * when (logit_no - logit_yes) exceeds kUndoMarginBar; below the bar the
 * suggestion stands even if "yes" led. No decode step — the single-token
 * guarantee is what keeps verbose answers structurally impossible. */
static int kur_commit(const char* prompt, const char* cand_a, const char* cand_b,
                      struct kur_result* out) {
    memset(out, 0, sizeof(*out));
    if (!g_loaded) {
        out->error = 99;
        return 99;
    }
    double t_start = now_ms();

    const int vocab_max = 4096;
    llama_token tokens[vocab_max];
    int32_t n_prompt = g_api.tokenize(g_st.vocab, prompt, (int32_t)strlen(prompt),
                                      tokens, vocab_max, true /* add_special */, false /* parse_special */);
    if (n_prompt < 0) {
        out->error = 1;
        return 1;
    }

    int32_t tok_a = kur_one_token(cand_a);
    int32_t tok_b = kur_one_token(cand_b);
    if (tok_a < 0 || tok_b < 0) {
        out->error = 6; /* candidates must be single tokens */
        return 6;
    }

    /* Fresh context window per commit: a word-boundary decision sees only
     * its own prompt, never a previous commit's KV. */
    g_api.memory_clear(g_api.get_memory(g_st.ctx), true);
    g_st.n_past = 0;
    g_api.batch_ext_clear(g_st.batch);

    double t_prompt = now_ms();
    int32_t idx_prompt[4096];
    for (int32_t i = 0; i < n_prompt; i++) {
        idx_prompt[i] = g_api.batch_ext_add_token(g_st.batch, 0, tokens[i]);
        if (idx_prompt[i] < 0) {
            out->error = 2;
            return 2;
        }
        llama_pos pos = i;
        g_api.batch_ext_set_pos(g_st.batch, idx_prompt[i], &pos);
    }
    /* The verdict lives in the last position's logits: flag exactly it. */
    g_api.batch_ext_set_output_logits(g_st.batch, idx_prompt[n_prompt - 1], true);
    if (g_api.process(g_st.ctx, LLAMA_PROCESS_TYPE_DECODE, g_st.batch) != 0) {
        out->error = 4;
        return 4;
    }
    out->prompt_ms = now_ms() - t_prompt;
    out->prompt_tokens = n_prompt;

    /* Verdict: calibrated margin threshold, not raw argmax. Undo ("no") fires
     * only when the no-over-yes logit margin exceeds the bar; at or below the
     * bar the swap stands. Bar measured 2026-12-13 as the single-objective
     * argmin on 603 labeled rows (missed annnoy and false undo counted equal). */
    const float* lg = g_api.get_logits_ith(g_st.ctx, idx_prompt[n_prompt - 1]);
    if (!lg) {
        out->error = 7;
        return 7;
    }
    float la = lg[tok_a];
    float lb = lg[tok_b];
    double m = la > lb ? la : lb;
    double ea = exp((double)la - m);
    double eb = exp((double)lb - m);
    out->p_a = ea / (ea + eb);
    out->p_b = 1.0 - out->p_a;
    const bool undo = (lb - la) > kUndoMarginBar;
    snprintf(out->verdict, sizeof out->verdict, "%s", undo ? cand_b : cand_a);
    out->total_ms = now_ms() - t_start;
    out->error = 0;
    return 0;
}

static void kur_unload(void) {
    if (g_loaded) {
        if (g_st.batch) g_api.batch_ext_free(g_st.batch);
        if (g_st.ctx) g_api.free(g_st.ctx);
        if (g_st.adapter) g_api.adapter_lora_free(g_st.adapter);
        if (g_st.model) g_api.model_free(g_st.model);
        memset(&g_st, 0, sizeof(g_st));
        g_loaded = 0;
    }
}

/* ---- JNI surface (matches JniUndoNativeBridge's @JvmStatic externals) ---- */

extern "C" JNIEXPORT jdouble JNICALL
Java_com_wasimaster_wmkeyboard_ime_undo_JniUndoNativeBridge_nativeLoad(JNIEnv* env, jclass /*cls*/,
                                                                  jstring path, jstring lora,
                                                                  jint n_ctx, jint n_threads) {
    kur_lock lock;
    const char* p = env->GetStringUTFChars(path, nullptr);
    const char* lp = env->GetStringUTFChars(lora, nullptr);
    double cold_ms = 0.0;
    int rc = kur_load(p, lp, (uint32_t)n_ctx, (int32_t)n_threads, &cold_ms);
    env->ReleaseStringUTFChars(lora, lp);
    env->ReleaseStringUTFChars(path, p);
    if (rc != 0) return -1.0;
    return cold_ms;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_wasimaster_wmkeyboard_ime_undo_JniUndoNativeBridge_nativeCommit(JNIEnv* env, jclass /*cls*/,
                                                                    jstring prompt, jstring cand_a, jstring cand_b) {
    kur_lock lock;
    const char* p = env->GetStringUTFChars(prompt, nullptr);
    const char* ca = env->GetStringUTFChars(cand_a, nullptr);
    const char* cb = env->GetStringUTFChars(cand_b, nullptr);
    struct kur_result r;
    kur_commit(p, ca, cb, &r);
    env->ReleaseStringUTFChars(prompt, p);
    env->ReleaseStringUTFChars(cand_a, ca);
    env->ReleaseStringUTFChars(cand_b, cb);
    char buf[1200];
    snprintf(buf, sizeof buf, "%d|%.2f|%.2f|%s|%.4f|%.4f|%d",
             r.prompt_tokens, r.prompt_ms, r.total_ms,
             r.verdict, r.p_a, r.p_b, r.error);
    return env->NewStringUTF(buf);
}

extern "C" JNIEXPORT void JNICALL
Java_com_wasimaster_wmkeyboard_ime_undo_JniUndoNativeBridge_nativeUnload(JNIEnv* /*env*/, jclass /*cls*/) {
    kur_lock lock;
    kur_unload();
}