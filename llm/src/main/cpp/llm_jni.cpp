// SPDX-License-Identifier: GPL-3.0-only
// The part of llama.cpp the writing assistant needs: load a model and answer one chat at a time.
// Text crosses the boundary as UTF-8 bytes, as Java's own encoding in JNI breaks emojis.

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace {

// keep in sync with LlamaEngine.kt
enum Status {
    DONE = 0,
    CANCELLED = 1,
    TOO_LONG = 2,
    FAILED = 3,
    CUT_OFF = 4,
};

constexpr int BATCH_SIZE = 512;

struct Engine {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    llama_sampler * sampler = nullptr;
    std::atomic<bool> cancelled{false};
};

void log_errors(ggml_log_level level, const char * text, void *) {
    if (level != GGML_LOG_LEVEL_ERROR) return;
#ifdef __ANDROID__
    __android_log_print(ANDROID_LOG_ERROR, "llm", "%s", text);
#else
    fputs(text, stderr);
#endif
}

bool is_cancelled(void * data) {
    return static_cast<Engine *>(data)->cancelled.load();
}

std::string to_string(JNIEnv * env, jbyteArray bytes) {
    const jsize length = env->GetArrayLength(bytes);
    std::string text(static_cast<size_t>(length), '\0');
    if (length > 0) env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte *>(&text[0]));
    return text;
}

// number of bytes at the start of text which form complete UTF-8 characters
size_t complete_utf8_length(const std::string & text) {
    const size_t size = text.size();
    // look for the start of the last character, it has at most 4 bytes
    for (size_t back = 1; back <= std::min<size_t>(4, size); back++) {
        const auto byte = static_cast<unsigned char>(text[size - back]);
        if ((byte & 0xC0) == 0x80) continue; // continuation byte
        const size_t expected = byte < 0x80 ? 1 : (byte >> 5) == 0x6 ? 2 : (byte >> 4) == 0xE ? 3 : 4;
        return expected > back ? size - back : size;
    }
    return size;
}

std::string apply_chat_template(const char * chat_template, const std::vector<llama_chat_message> & chat) {
    std::vector<char> buffer(4096);
    int32_t length = llama_chat_apply_template(chat_template, chat.data(), chat.size(), true, buffer.data(), buffer.size());
    if (length > static_cast<int32_t>(buffer.size())) {
        buffer.resize(length);
        length = llama_chat_apply_template(chat_template, chat.data(), chat.size(), true, buffer.data(), buffer.size());
    }
    if (length < 0) return "";
    return std::string(buffer.data(), length);
}

std::string trim(const std::string & text) {
    const size_t start = text.find_first_not_of(" \t\r\n");
    if (start == std::string::npos) return "";
    return text.substr(start, text.find_last_not_of(" \t\r\n") + 1 - start);
}

// Gemma 4 has turn markers of its own, which llama_chat_apply_template does not know. This is its chat
// template without thinking and tools
std::string gemma4_prompt(const std::vector<llama_chat_message> & chat) {
    std::string prompt;
    for (const auto & message : chat) {
        const std::string role = strcmp(message.role, "assistant") == 0 ? "model" : message.role;
        prompt += "<|turn>" + role + "\n" + trim(message.content) + "<turn|>\n";
    }
    return prompt + "<|turn>model\n";
}

std::string build_prompt(const llama_model * model, const std::vector<llama_chat_message> & chat) {
    const char * chat_template = llama_model_chat_template(model, nullptr);
    if (chat_template && strstr(chat_template, "<|turn>")) return gemma4_prompt(chat);
    std::string prompt = chat_template ? apply_chat_template(chat_template, chat) : "";
    if (prompt.empty()) prompt = apply_chat_template("chatml", chat);
    // models which think before answering would take very long, an empty thought skips that
    const bool thinks = chat_template && strstr(chat_template, "<think>");
    const std::string assistant = "<|im_start|>assistant\n";
    if (thinks && prompt.size() >= assistant.size()
            && prompt.compare(prompt.size() - assistant.size(), assistant.size(), assistant) == 0) {
        prompt += "<think>\n\n</think>\n\n";
    }
    return prompt;
}

bool process(Engine * engine, llama_batch_ext * batch, const llama_token * tokens, int32_t count, llama_pos position,
             bool want_output) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; i++) {
        const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = position + i;
        llama_batch_ext_set_pos(batch, index, &pos);
    }
    if (want_output) llama_batch_ext_set_output_logits(batch, count - 1, true);
    return llama_process(engine->context, LLAMA_PROCESS_TYPE_DECODE, batch) == 0;
}

void release(Engine * engine) {
    if (engine->sampler) llama_sampler_free(engine->sampler);
    if (engine->context) llama_free(engine->context);
    if (engine->model) llama_model_free(engine->model);
    delete engine;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_helium314_keyboard_llm_LlamaNative_init(JNIEnv * env, jobject, jstring library_dir) {
    static std::once_flag once;
    std::call_once(once, [&] {
        llama_log_set(log_errors, nullptr);
        const char * dir = env->GetStringUTFChars(library_dir, nullptr);
        ggml_backend_load_all_from_path(dir);
        env->ReleaseStringUTFChars(library_dir, dir);
        llama_backend_init();
    });
}

JNIEXPORT jlong JNICALL
Java_helium314_keyboard_llm_LlamaNative_load(JNIEnv * env, jobject, jstring model_path, jint context_size,
                                             jint threads, jboolean repack) {
    auto * engine = new Engine();
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    // repacked weights are faster, but then the whole model has to stay in memory
    model_params.use_extra_bufts = repack;

    const char * path = env->GetStringUTFChars(model_path, nullptr);
    engine->model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(model_path, path);
    if (!engine->model) {
        release(engine);
        return 0;
    }

    llama_context_params context_params = llama_context_default_params();
    context_params.n_ctx = context_size;
    context_params.n_batch = BATCH_SIZE;
    context_params.n_ubatch = BATCH_SIZE;
    context_params.n_threads = threads;
    context_params.n_threads_batch = threads;
    engine->context = llama_init_from_model(engine->model, context_params);
    if (!engine->context) {
        release(engine);
        return 0;
    }
    llama_set_abort_callback(engine->context, is_cancelled, engine);

    // always the most likely token, a writing assistant should not be creative with the user's words
    engine->sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(engine->sampler, llama_sampler_init_greedy());
    return reinterpret_cast<jlong>(engine);
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_llm_LlamaNative_generate(JNIEnv * env, jobject, jlong handle, jobjectArray roles,
                                                 jobjectArray contents, jint max_tokens, jobject listener) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    engine->cancelled = false;

    const jsize count = env->GetArrayLength(roles);
    std::vector<std::string> texts;
    texts.reserve(2 * count);
    for (jsize i = 0; i < count; i++) {
        auto role = static_cast<jbyteArray>(env->GetObjectArrayElement(roles, i));
        auto content = static_cast<jbyteArray>(env->GetObjectArrayElement(contents, i));
        texts.push_back(to_string(env, role));
        texts.push_back(to_string(env, content));
        env->DeleteLocalRef(role);
        env->DeleteLocalRef(content);
    }
    std::vector<llama_chat_message> chat;
    for (jsize i = 0; i < count; i++) chat.push_back({texts[2 * i].c_str(), texts[2 * i + 1].c_str()});

    const jmethodID on_text = env->GetMethodID(env->GetObjectClass(listener), "onText", "([B)Z");
    if (!on_text) return FAILED;

    const llama_vocab * vocab = llama_model_get_vocab(engine->model);
    const std::string prompt = build_prompt(engine->model, chat);
    const int32_t needed = -llama_tokenize(vocab, prompt.c_str(), prompt.size(), nullptr, 0, true, true);
    if (needed <= 0) return FAILED;
    std::vector<llama_token> tokens(needed);
    if (llama_tokenize(vocab, prompt.c_str(), prompt.size(), tokens.data(), tokens.size(), true, true) < 0) return FAILED;

    const auto context_size = static_cast<int32_t>(llama_n_ctx(engine->context));
    const int32_t room = context_size - needed;
    if (room < 16) return TOO_LONG;
    const int32_t limit = std::min<int32_t>(room, max_tokens);

    llama_memory_clear(llama_get_memory(engine->context), true);
    llama_batch_ext * batch = llama_batch_ext_init(engine->context);
    llama_sampler_reset(engine->sampler);

    int status = CUT_OFF;
    for (int32_t start = 0; start < needed; start += BATCH_SIZE) {
        const int32_t size = std::min<int32_t>(BATCH_SIZE, needed - start);
        if (engine->cancelled || !process(engine, batch, tokens.data() + start, size, start, start + size == needed)) {
            status = engine->cancelled ? CANCELLED : FAILED;
            break;
        }
    }

    std::string pending;
    // hands the finished characters over, returns false if the listener wants to stop
    const auto deliver = [&](size_t length) {
        if (length == 0) return true;
        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(length));
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte *>(pending.data()));
        const jboolean go_on = env->CallBooleanMethod(listener, on_text, bytes);
        env->DeleteLocalRef(bytes);
        pending.erase(0, length);
        return !env->ExceptionCheck() && go_on;
    };

    if (status == CUT_OFF) {
        llama_pos position = needed;
        for (int32_t generated = 0; generated < limit; generated++) {
            const llama_token token = llama_sampler_sample(engine->sampler, engine->context, -1);
            if (llama_vocab_is_eog(vocab, token)) {
                status = DONE;
                break;
            }
            char piece[256];
            const int32_t length = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
            if (length > 0) pending.append(piece, length);
            if (!deliver(complete_utf8_length(pending))) {
                status = CANCELLED;
                break;
            }
            if (engine->cancelled) {
                status = CANCELLED;
                break;
            }
            if (generated + 1 == limit) break;
            if (!process(engine, batch, &token, 1, position++, true)) {
                status = engine->cancelled ? CANCELLED : FAILED;
                break;
            }
        }
    }
    llama_batch_ext_free(batch);
    if (env->ExceptionCheck()) return FAILED;
    return status;
}

JNIEXPORT void JNICALL
Java_helium314_keyboard_llm_LlamaNative_cancel(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<Engine *>(handle)->cancelled = true;
}

JNIEXPORT void JNICALL
Java_helium314_keyboard_llm_LlamaNative_free(JNIEnv *, jobject, jlong handle) {
    release(reinterpret_cast<Engine *>(handle));
}

} // extern "C"
