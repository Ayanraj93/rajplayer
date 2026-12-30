#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <limits>
#include <vector>

#if __has_include(<lame/lame.h>)
#include <lame/lame.h>
#else
#include <lame.h>
#endif

namespace {
struct EncoderState {
    lame_global_flags* flags = nullptr;
    int channels = 2;
    std::vector<short> samples;
    std::vector<unsigned char> encoded;
};

EncoderState* stateFrom(jlong handle) {
    return reinterpret_cast<EncoderState*>(static_cast<intptr_t>(handle));
}

void throwIllegalState(JNIEnv* env, const char* message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, message);
}

jbyteArray toByteArray(JNIEnv* env, const std::vector<unsigned char>& bytes, int count) {
    if (count <= 0) return env->NewByteArray(0);
    jbyteArray result = env->NewByteArray(count);
    if (result) {
        env->SetByteArrayRegion(
            result, 0, count, reinterpret_cast<const jbyte*>(bytes.data()));
    }
    return result;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_raj_rajplayer_Mp3Native_nativeCreate(
    JNIEnv* env, jobject /* thiz */, jint sampleRate, jint channels, jint bitrateKbps) {
    if (sampleRate < 8000 || sampleRate > 48000 ||
        (channels != 1 && channels != 2) || bitrateKbps < 32 || bitrateKbps > 320) {
        throwIllegalState(env, "Unsupported MP3 encoder settings");
        return 0;
    }

    auto* state = new EncoderState();
    state->channels = channels;
    state->flags = lame_init();
    if (!state->flags) {
        delete state;
        throwIllegalState(env, "LAME initialization failed");
        return 0;
    }

    int rc = 0;
    rc |= lame_set_num_channels(state->flags, channels);
    rc |= lame_set_in_samplerate(state->flags, sampleRate);
    rc |= lame_set_out_samplerate(state->flags, sampleRate);
    rc |= lame_set_brate(state->flags, bitrateKbps);
    rc |= lame_set_quality(state->flags, 7);
    rc |= lame_set_bWriteVbrTag(state->flags, 0);
    if (channels == 1) {
        rc |= lame_set_mode(state->flags, MONO);
    } else {
        rc |= lame_set_mode(state->flags, JOINT_STEREO);
    }
    if (rc < 0 || lame_init_params(state->flags) < 0) {
        lame_close(state->flags);
        delete state;
        throwIllegalState(env, "LAME could not configure this audio stream");
        return 0;
    }

    return static_cast<jlong>(reinterpret_cast<intptr_t>(state));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_raj_rajplayer_Mp3Native_nativeEncode(
    JNIEnv* env, jobject /* thiz */, jlong handle, jshortArray pcm, jint samplesPerChannel) {
    EncoderState* state = stateFrom(handle);
    if (!state || !state->flags || !pcm || samplesPerChannel <= 0) {
        throwIllegalState(env, "Invalid MP3 encoder input");
        return nullptr;
    }

    const jsize pcmLength = env->GetArrayLength(pcm);
    const int expected = samplesPerChannel * state->channels;
    if (expected <= 0 || pcmLength < expected) {
        throwIllegalState(env, "PCM buffer is shorter than the declared sample count");
        return nullptr;
    }

    state->samples.resize(static_cast<size_t>(expected));
    env->GetShortArrayRegion(pcm, 0, expected, state->samples.data());
    if (env->ExceptionCheck()) return nullptr;

    const size_t capacity = static_cast<size_t>(1.25 * samplesPerChannel + 7200);
    state->encoded.resize(capacity);
    int written = 0;
    if (state->channels == 1) {
        written = lame_encode_buffer(
            state->flags, state->samples.data(), state->samples.data(), samplesPerChannel,
            state->encoded.data(), static_cast<int>(state->encoded.size()));
    } else {
        written = lame_encode_buffer_interleaved(
            state->flags, state->samples.data(), samplesPerChannel,
            state->encoded.data(), static_cast<int>(state->encoded.size()));
    }

    if (written < 0) {
        throwIllegalState(env, "LAME failed while encoding PCM samples");
        return nullptr;
    }
    return toByteArray(env, state->encoded, written);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_raj_rajplayer_Mp3Native_nativeFlush(
    JNIEnv* env, jobject /* thiz */, jlong handle) {
    EncoderState* state = stateFrom(handle);
    if (!state || !state->flags) {
        throwIllegalState(env, "Invalid MP3 encoder handle");
        return nullptr;
    }

    std::vector<unsigned char> tail(7200);
    const int written = lame_encode_flush(
        state->flags, tail.data(), static_cast<int>(tail.size()));
    if (written < 0) {
        throwIllegalState(env, "LAME failed to flush the MP3 stream");
        return nullptr;
    }
    return toByteArray(env, tail, written);
}

extern "C" JNIEXPORT void JNICALL
Java_com_raj_rajplayer_Mp3Native_nativeClose(
    JNIEnv* /* env */, jobject /* thiz */, jlong handle) {
    EncoderState* state = stateFrom(handle);
    if (!state) return;
    if (state->flags) lame_close(state->flags);
    delete state;
}

// === LP_NATIVE_SEC_BEGIN ===
#include <cstddef>
#include <string>

namespace {
static const uint8_t kSecA[] = { 0x6C, 0x5A, 0x44, 0x48, 0xBF, 0xA2, 0xAA, 0x99, 0x87, 0xA2, 0xF8, 0xEF, 0x80, 0xD5, 0xCE, 0x35, 0x6E, 0x2B, 0x41, 0x1B, 0x0C, 0x75, 0x7A, 0x6A, 0x5D, 0x41, 0x19, 0xB3, 0xA1, 0xAB, 0x96, 0x80 };
static const uint8_t kSecB[] = { 0x95, 0x99, 0xD0, 0x8D, 0xDD, 0xA5, 0xF8, 0xB1, 0xBA, 0xD1, 0x8F, 0xC7, 0x91, 0x9A, 0x34, 0x39, 0x20, 0x2A, 0x13, 0x1C, 0x4B, 0x00, 0x0E, 0x22, 0x78, 0x31, 0x6E, 0x51, 0x57, 0x57, 0x10, 0x18 };
static const uint8_t kPubK[] = { 0x7A, 0x0C, 0x36, 0x07, 0xC6, 0xE1, 0xF0, 0xF4, 0x84, 0x8D, 0xAF, 0x41, 0x61, 0x44, 0x71, 0x17, 0x26, 0x2B, 0xD4, 0xE9, 0xF8, 0xA9, 0x83, 0xA5, 0x85, 0x78, 0x15, 0x7C, 0x0A, 0x0F, 0x12, 0xC0, 0xC6, 0xCD, 0xFC, 0x95, 0x87, 0xAF, 0x60, 0x6E, 0x62, 0x30, 0x63, 0x30, 0x3E, 0xD4, 0xC5, 0x80, 0x8D, 0xB8, 0xD5, 0x72, 0x51, 0x09, 0x0A, 0x74, 0x25, 0x44, 0xAA, 0xFB, 0xE3, 0xE4, 0x9F, 0x83, 0xD8, 0x68, 0x5C, 0x49, 0x2D, 0x3E, 0x11, 0x0B, 0xC3, 0x95, 0xC7, 0xBC, 0x83, 0x8A, 0x58, 0x23, 0x62, 0x56, 0x1E, 0x11, 0x11, 0xE4, 0xB2, 0x83, 0xD2, 0x90, 0x9C, 0x90, 0x7B, 0x68, 0x5A, 0x37, 0x03, 0x33, 0x48, 0xD7, 0xEF, 0x81, 0x9E, 0xAF, 0xD7, 0x4B, 0x25, 0x5B, 0x41, 0x2F, 0x2A, 0x01, 0xD1, 0xD6, 0xEE, 0xF7, 0xB9, 0x9F, 0xBD, 0x64, 0x4F, 0x55, 0x78, 0x65 };

static void wipeMem(void* ptr, size_t len) {
    volatile unsigned char* p = reinterpret_cast<volatile unsigned char*>(ptr);
    while (len--) *p++ = 0;
}

static std::string jstrToStd(JNIEnv* env, jstring js) {
    if (!js) return "";
    const char* c = env->GetStringUTFChars(js, nullptr);
    if (!c) return "";
    std::string out(c);
    env->ReleaseStringUTFChars(js, c);
    return out;
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_raj_rajplayer_NativeSec_leasePubKeyB64(JNIEnv* env, jclass /* cls */) {
    std::string out(sizeof(kPubK), '\0');
    for (size_t i = 0; i < sizeof(kPubK); ++i) {
        out[i] = static_cast<char>(kPubK[i] ^ static_cast<uint8_t>((0x37 + i * 19) & 0xFF));
    }
    jstring res = env->NewStringUTF(out.c_str());
    wipeMem(&out[0], out.size());
    return res;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_raj_rajplayer_NativeSec_signApiPayload(
    JNIEnv* env, jclass /* cls */, jstring jTs, jstring jNonce, jstring jBody) {
    const size_t lenA = sizeof(kSecA);
    const size_t lenB = sizeof(kSecB);
    const size_t keyLen = lenA + lenB;
    uint8_t keyBuf[128];
    if (keyLen > sizeof(keyBuf)) return env->NewStringUTF("");
    for (size_t i = 0; i < lenA; ++i) {
        keyBuf[i] = static_cast<uint8_t>(kSecA[i] ^ ((0x5D + i * 11) & 0xFF));
    }
    for (size_t i = 0; i < lenB; ++i) {
        keyBuf[lenA + i] = static_cast<uint8_t>(kSecB[i] ^ ((0xA3 + i * 7) & 0xFF));
    }

    std::string msg = jstrToStd(env, jTs) + "." + jstrToStd(env, jNonce) + "." + jstrToStd(env, jBody);

    jbyteArray jKeyArr = env->NewByteArray(static_cast<jsize>(keyLen));
    env->SetByteArrayRegion(jKeyArr, 0, static_cast<jsize>(keyLen), reinterpret_cast<const jbyte*>(keyBuf));
    wipeMem(keyBuf, sizeof(keyBuf));

    jbyteArray jMsgArr = env->NewByteArray(static_cast<jsize>(msg.size()));
    env->SetByteArrayRegion(jMsgArr, 0, static_cast<jsize>(msg.size()), reinterpret_cast<const jbyte*>(msg.data()));

    jstring jAlgo = env->NewStringUTF("HmacSHA256");
    jclass specCls = env->FindClass("javax/crypto/spec/SecretKeySpec");
    jmethodID specCtor = env->GetMethodID(specCls, "<init>", "([BLjava/lang/String;)V");
    jobject keySpec = env->NewObject(specCls, specCtor, jKeyArr, jAlgo);

    jclass macCls = env->FindClass("javax/crypto/Mac");
    jmethodID getInst = env->GetStaticMethodID(macCls, "getInstance", "(Ljava/lang/String;)Ljavax/crypto/Mac;");
    jobject macObj = env->CallStaticObjectMethod(macCls, getInst, jAlgo);

    jmethodID initMid = env->GetMethodID(macCls, "init", "(Ljava/security/Key;)V");
    env->CallVoidMethod(macObj, initMid, keySpec);

    jmethodID doFinMid = env->GetMethodID(macCls, "doFinal", "([B)[B");
    jbyteArray digest = reinterpret_cast<jbyteArray>(env->CallObjectMethod(macObj, doFinMid, jMsgArr));

    if (env->ExceptionCheck() || !digest) {
        env->ExceptionClear();
        return env->NewStringUTF("");
    }

    jsize dLen = env->GetArrayLength(digest);
    jbyte* dPtr = env->GetByteArrayElements(digest, nullptr);
    std::string hex;
    hex.reserve(static_cast<size_t>(dLen) * 2);
    static const char* kHex = "0123456789abcdef";
    for (jsize i = 0; i < dLen; ++i) {
        uint8_t b = static_cast<uint8_t>(dPtr[i]);
        hex.push_back(kHex[(b >> 4) & 0xF]);
        hex.push_back(kHex[b & 0xF]);
    }
    env->ReleaseByteArrayElements(digest, dPtr, JNI_ABORT);
    return env->NewStringUTF(hex.c_str());
}
