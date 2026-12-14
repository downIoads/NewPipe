#include <jni.h>
#include <string>
#include <cstring>
#include "translate_kit/translate_kit.h"

namespace marian { void setThrowExceptionOnAbort(bool); }

namespace {
// The Java manager confines every call to its translation worker.
tk_context *context = nullptr;

std::string bytes(JNIEnv *env, jbyteArray array) {
    std::string text(env->GetArrayLength(array), '\0');
    env->GetByteArrayRegion(array, 0, text.size(), reinterpret_cast<jbyte *>(text.data()));
    return text;
}

void check(JNIEnv *env, tk_status status) {
    if (status != TK_OK) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), tk_last_error());
    }
}
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_schabi_newpipe_translation_BergamotTranslator_detect(JNIEnv *env, jclass, jbyteArray input) {
    if (!context) {
        marian::setThrowExceptionOnAbort(true);
        check(env, tk_init(&context));
        if (env->ExceptionCheck()) return nullptr;
    }
    tk_language_result result{};
    check(env, tk_detect_language(context, bytes(env, input).c_str(), &result));
    return env->ExceptionCheck() ? nullptr : env->NewStringUTF(result.confidence > 0.5f ? result.language : "und");
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_schabi_newpipe_translation_BergamotTranslator_load(JNIEnv *env, jclass, jbyteArray directory, jboolean shared) {
    const std::string dir = bytes(env, directory);
    const auto weights = dir + "/model.bin", vocab = dir + "/vocab.spm", shortlist = dir + "/lex.bin";
    const auto src = dir + "/srcvocab.spm", trg = dir + "/trgvocab.spm";
    const char *vocabs[] = {shared ? vocab.c_str() : src.c_str(), trg.c_str()};
    tk_model_spec spec{};
    spec.model_path = weights.c_str();
    spec.vocab_paths = vocabs;
    spec.vocab_count = shared ? 1 : 2;
    spec.shortlist_path = shortlist.c_str();
    spec.num_workers = 1;
    tk_model *model = nullptr;
    check(env, tk_load_model(context, &spec, &model));
    return reinterpret_cast<jlong>(model);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_schabi_newpipe_translation_BergamotTranslator_translate(JNIEnv *env, jclass, jlong handle,
                                                                jbyteArray input) {
    tk_translation_result result{};
    check(env, tk_translate(reinterpret_cast<tk_model *>(handle), bytes(env, input).c_str(), 0, &result));
    if (env->ExceptionCheck()) return nullptr;
    const auto len = static_cast<jsize>(std::strlen(result.text));
    jbyteArray out = env->NewByteArray(len);
    if (out) env->SetByteArrayRegion(out, 0, len, reinterpret_cast<const jbyte *>(result.text));
    tk_translation_result_free(&result);
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_org_schabi_newpipe_translation_BergamotTranslator_close(JNIEnv *, jclass, jlong handle) {
    tk_model_close(reinterpret_cast<tk_model *>(handle));
}
