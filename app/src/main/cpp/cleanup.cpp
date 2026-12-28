#include "llama.h"
#include <algorithm>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#ifdef __ANDROID__
#include <jni.h>
#else
#include <iostream>
#endif

namespace {
using Clock = std::chrono::steady_clock;

bool expired(void *p) {
    return Clock::now() > *static_cast<Clock::time_point *>(p);
}

struct PersistentState {
    std::mutex mutex;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};
    std::string model_path;
    std::vector<llama_token> cached_tokens;
    Clock::time_point deadline = Clock::time_point::max();
};

PersistentState &state() {
    static PersistentState instance;
    return instance;
}

struct BatchGuard {
    llama_batch batch;
    explicit BatchGuard(int32_t capacity) : batch(llama_batch_init(capacity, 0, 1)) {}
    ~BatchGuard() { llama_batch_free(batch); }
    BatchGuard(const BatchGuard &) = delete;
    BatchGuard &operator=(const BatchGuard &) = delete;
};

void reset_context_locked(PersistentState &st) {
    st.cached_tokens.clear();
    st.ctx.reset();
}

bool ensure_context_locked(PersistentState &st, const char *path) {
    if (!st.model || st.model_path != path) {
        reset_context_locked(st);
        llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        llama_backend_init();
        auto mparams = llama_model_default_params();
        mparams.n_gpu_layers = 0;
        mparams.use_mmap = true;
        st.model.reset(llama_model_load_from_file(path, mparams));
        if (!st.model) {
            st.model_path.clear();
            return false;
        }
        st.model_path = path;
    }
    if (!st.ctx) {
        auto cparams = llama_context_default_params();
        cparams.n_ctx = 1024;
        cparams.n_batch = 768;
        cparams.n_ubatch = 512;
        cparams.flash_attn = true;
#ifdef __ANDROID__
        int cores = static_cast<int>(std::thread::hardware_concurrency());
        if (cores <= 0) cores = 4;
        cparams.n_threads = std::clamp(cores / 2, 2, 4);
        cparams.n_threads_batch = std::clamp(cores > 2 ? cores - 2 : cores, 2, 6);
#else
        cparams.n_threads = cparams.n_threads_batch = 2;
#endif
        cparams.abort_callback = expired;
        cparams.abort_callback_data = &st.deadline;
        st.ctx.reset(llama_init_from_model(st.model.get(), cparams));
        st.cached_tokens.clear();
        if (!st.ctx) return false;
    }
    return true;
}

// Only the serial post-processing worker enters this function. Keep weights mapped and
// reuse the persistent llama_context + KV cache for matching system-prompt prefixes.
std::string complete(const char *path, const std::string &prompt, int limit) {
    auto &st = state();
    std::lock_guard<std::mutex> lock(st.mutex);
    if (!path || limit <= 0 || limit > 256) return {};
    if (!ensure_context_locked(st, path)) return {};

    const llama_vocab *vocab = llama_model_get_vocab(st.model.get());
    std::vector<llama_token> tokens(768);
    int count = llama_tokenize(vocab, prompt.data(), prompt.size(),
                               tokens.data(), tokens.size(), false, true);
    if (count <= 0 || count >= 768 || count + limit > 1024) return {};

    st.deadline = Clock::now() + std::chrono::seconds(20);
    llama_memory_t mem = llama_get_memory(st.ctx.get());

    size_t common = 0;
    const size_t max_common = std::min(st.cached_tokens.size(), static_cast<size_t>(count));
    while (common < max_common && st.cached_tokens[common] == tokens[common]) ++common;
    // Always evaluate at least one suffix token so logits at the final prompt position exist.
    if (common == static_cast<size_t>(count) && common > 0) --common;

    if (common == 0) {
        llama_memory_clear(mem, true);
        st.cached_tokens.clear();
    } else if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common), -1)) {
        llama_memory_clear(mem, true);
        st.cached_tokens.clear();
        common = 0;
    } else {
        st.cached_tokens.resize(common);
    }

    const int32_t prefill_count = static_cast<int32_t>(static_cast<size_t>(count) - common);
    {
        BatchGuard guard(prefill_count);
        guard.batch.n_tokens = prefill_count;
        for (int32_t i = 0; i < prefill_count; ++i) {
            guard.batch.token[i] = tokens[common + static_cast<size_t>(i)];
            guard.batch.pos[i] = static_cast<llama_pos>(common + static_cast<size_t>(i));
            guard.batch.n_seq_id[i] = 1;
            guard.batch.seq_id[i][0] = 0;
            guard.batch.logits[i] = (i == prefill_count - 1) ? 1 : 0;
        }
        if (expired(&st.deadline) || llama_decode(st.ctx.get(), guard.batch) != 0) {
            llama_memory_clear(mem, true);
            st.cached_tokens.clear();
            return {};
        }
    }
    st.cached_tokens.assign(tokens.begin(), tokens.begin() + count);

    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_init_greedy(), llama_sampler_free);
    std::string output;
    BatchGuard step(1);
    step.batch.n_tokens = 1;
    step.batch.n_seq_id[0] = 1;
    step.batch.seq_id[0][0] = 0;
    step.batch.logits[0] = 1;

    for (int i = 0; i < limit; ++i) {
        if (expired(&st.deadline)) return {};
        llama_token next = llama_sampler_sample(sampler.get(), st.ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, next)) return output;
        char buf[256];
        int n = llama_token_to_piece(vocab, next, buf, sizeof(buf), 0, false);
        if (n <= 0 || n > static_cast<int>(sizeof(buf))) return {};
        output.append(buf, n);

        step.batch.token[0] = next;
        step.batch.pos[0] = static_cast<llama_pos>(count + i);
        if (expired(&st.deadline) || llama_decode(st.ctx.get(), step.batch) != 0) {
            llama_memory_clear(mem, true);
            st.cached_tokens.clear();
            return {};
        }
        st.cached_tokens.push_back(next);
    }
    return {}; // Reject partial completions.
}
} // namespace

#ifdef __ANDROID__
extern "C" JNIEXPORT jbyteArray JNICALL
Java_app_meedow_stt_engine_LocalCleanup_generate(JNIEnv *env, jclass, jstring file, jbyteArray data, jint limit) {
    try {
        std::string prompt(env->GetArrayLength(data), '\0');
        env->GetByteArrayRegion(data, 0, prompt.size(), reinterpret_cast<jbyte *>(prompt.data()));
        const char *path = env->GetStringUTFChars(file, nullptr);
        if (!path) return nullptr;
        std::string name(path);
        env->ReleaseStringUTFChars(file, path);
        auto result = complete(name.c_str(), prompt, limit);
        jbyteArray out = env->NewByteArray(result.size());
        if (out) env->SetByteArrayRegion(out, 0, result.size(), reinterpret_cast<const jbyte *>(result.data()));
        return out;
    } catch (...) { return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_app_meedow_stt_engine_LocalCleanup_release(JNIEnv *, jclass) {
    try {
        auto &st = state();
        std::lock_guard<std::mutex> lock(st.mutex);
        reset_context_locked(st);
    } catch (...) {}
}
#else
int main(int argc, char **argv) {
    if (argc != 2) return 1;
    std::string prompt;
    while (std::getline(std::cin, prompt, '\0')) std::cout << complete(argv[1], prompt, 160) << std::endl;
}
#endif
