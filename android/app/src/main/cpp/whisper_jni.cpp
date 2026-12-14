#include <jni.h>
#include <whisper.h>
#include <string>
#include <thread>
#include <vector>

namespace {
void fail(JNIEnv *env, const char *message) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

struct Callback {
    JNIEnv *env;
    jobject target;
    jmethodID update;
    std::thread::id owner = std::this_thread::get_id();

    bool stopped(int progress) const {
        if (owner != std::this_thread::get_id()) return false;
        if (env->ExceptionCheck()) return true;
        env->CallVoidMethod(target, update, progress);
        return env->ExceptionCheck();
    }
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_callscribe_app_summary_WhisperNative_load(JNIEnv *env, jobject, jstring path) {
    auto file = env->GetStringUTFChars(path, nullptr);
    if (!file) return 0;
    whisper_context *ctx = nullptr;
    try {
        whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        auto params = whisper_context_default_params();
        params.use_gpu = false;
        ctx = whisper_init_from_file_with_params(file, params);
    } catch (...) { /* Report load errors through the same Java exception. */ }
    env->ReleaseStringUTFChars(path, file);
    if (!ctx) fail(env, "Could not load speech model. Download it again.");
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_callscribe_app_summary_WhisperNative_run(JNIEnv *env, jobject, jlong handle, jfloatArray samples,
                                                jstring language, jint threads, jobject callback) {
    auto ctx = reinterpret_cast<whisper_context *>(handle);
    if (!ctx) { fail(env, "Speech model unavailable"); return nullptr; }
    try {
        auto update = env->GetMethodID(env->GetObjectClass(callback), "update", "(I)V");
        if (!update) return nullptr;
        Callback cb{env, callback, update};
        std::vector<float> pcm(env->GetArrayLength(samples));
        env->GetFloatArrayRegion(samples, 0, pcm.size(), pcm.data());
        if (env->ExceptionCheck()) return nullptr;
        auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.print_progress = params.print_realtime = params.print_timestamps = params.print_special = false;
        params.no_context = true;
        params.n_threads = threads;
        params.progress_callback_user_data = params.abort_callback_user_data = &cb;
        params.progress_callback = [](whisper_context *, whisper_state *, int p, void *data) {
            static_cast<Callback *>(data)->stopped(p);
        };
        params.abort_callback = [](void *data) { return static_cast<Callback *>(data)->stopped(-1); };
        params.language = env->GetStringUTFChars(language, nullptr);
        if (!params.language) return nullptr;
        int status;
        try { status = whisper_full(ctx, params, pcm.data(), pcm.size()); }
        catch (...) { status = -1; }
        env->ReleaseStringUTFChars(language, params.language);
        if (env->ExceptionCheck()) return nullptr;
        if (status != 0) { fail(env, "Speech transcription failed"); return nullptr; }
        std::string text;
        for (int i = 0; i < whisper_full_n_segments(ctx); ++i) text += whisper_full_get_segment_text(ctx, i);
        // Whisper returns standard UTF-8, not JNI modified UTF-8.
        auto result = env->NewByteArray(text.size());
        if (result) env->SetByteArrayRegion(result, 0, text.size(), reinterpret_cast<const jbyte *>(text.data()));
        return result;
    } catch (...) { fail(env, "Speech transcription failed"); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_callscribe_app_summary_WhisperNative_free(JNIEnv *, jobject, jlong handle) {
    if (handle) whisper_free(reinterpret_cast<whisper_context *>(handle));
}
