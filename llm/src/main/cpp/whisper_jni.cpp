// SPDX-License-Identifier: GPL-3.0-only
// The part of whisper.cpp dictation needs: load a model and turn recorded speech into text.
// The compute backends are loaded by LlamaNative.init.

#include <jni.h>

#include <atomic>
#include <string>
#include <vector>

#include "whisper.h"

namespace {

struct Recognizer {
    whisper_context * context = nullptr;
    std::atomic<bool> cancelled{false};
};

bool is_cancelled(void * data) {
    return static_cast<Recognizer *>(data)->cancelled.load();
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_helium314_keyboard_llm_WhisperNative_load(JNIEnv * env, jobject, jstring model_path) {
    whisper_context_params context_params = whisper_context_default_params();
    context_params.use_gpu = false;
    const char * path = env->GetStringUTFChars(model_path, nullptr);
    auto * context = whisper_init_from_file_with_params(path, context_params);
    env->ReleaseStringUTFChars(model_path, path);
    if (!context) return 0;
    auto * recognizer = new Recognizer();
    recognizer->context = context;
    return reinterpret_cast<jlong>(recognizer);
}

// samples are 16 kHz mono. Returns the text as UTF-8, or null if it failed or was cancelled
JNIEXPORT jbyteArray JNICALL
Java_helium314_keyboard_llm_WhisperNative_transcribe(JNIEnv * env, jobject, jlong handle, jfloatArray samples,
                                                     jstring language, jint threads, jint audio_context) {
    auto * recognizer = reinterpret_cast<Recognizer *>(handle);
    recognizer->cancelled = false;

    const jsize count = env->GetArrayLength(samples);
    std::vector<float> audio(static_cast<size_t>(count));
    if (count > 0) env->GetFloatArrayRegion(samples, 0, count, audio.data());
    const char * language_chars = env->GetStringUTFChars(language, nullptr);
    const std::string language_code = language_chars;
    env->ReleaseStringUTFChars(language, language_chars);

    // always the most likely words, like the writing assistant
    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.language = language_code.c_str();
    params.n_threads = threads;
    params.audio_ctx = audio_context;
    params.translate = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.abort_callback = is_cancelled;
    params.abort_callback_user_data = recognizer;

    if (whisper_full(recognizer->context, params, audio.data(), count) != 0 || recognizer->cancelled) return nullptr;

    std::string text;
    const int segments = whisper_full_n_segments(recognizer->context);
    for (int i = 0; i < segments; i++) text += whisper_full_get_segment_text(recognizer->context, i);
    jbyteArray result = env->NewByteArray(static_cast<jsize>(text.size()));
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    return result;
}

JNIEXPORT void JNICALL
Java_helium314_keyboard_llm_WhisperNative_cancel(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<Recognizer *>(handle)->cancelled = true;
}

JNIEXPORT void JNICALL
Java_helium314_keyboard_llm_WhisperNative_free(JNIEnv *, jobject, jlong handle) {
    auto * recognizer = reinterpret_cast<Recognizer *>(handle);
    whisper_free(recognizer->context);
    delete recognizer;
}

} // extern "C"
