// SBR's two reverse JNI paths use the pinned kernel's public Hub C ABI.
// Keep forward sends, closes and fd adoption on the existing kernel JNI.
#include <jni.h>
#include <pthread.h>
#include <cstdio>
#include <cstring>
#include <climits>
#include <mutex>
#include <new>
#include <unordered_map>
#include "singbox_ffi.h"

namespace {
JavaVM *vm;
pthread_key_t attached;

JNIEnv *environment() {
    void *raw = nullptr;
    const jint status = vm->GetEnv(&raw, JNI_VERSION_1_6);
    if (status == JNI_OK) return static_cast<JNIEnv *>(raw);
    if (status != JNI_EDETACHED) return nullptr;
    // Attach once per native worker. Never detach a thread owned by the JVM.
#ifdef __ANDROID__
    JNIEnv *jni = nullptr;
    if (vm->AttachCurrentThreadAsDaemon(&jni, nullptr) != JNI_OK) return nullptr;
    raw = jni;
#else
    if (vm->AttachCurrentThreadAsDaemon(&raw, nullptr) != JNI_OK) return nullptr;
#endif
    if (pthread_setspecific(attached, vm) != 0) {
        vm->DetachCurrentThread();
        return nullptr;
    }
    return static_cast<JNIEnv *>(raw);
}

// Each frame encloses conversion, invocation, result copies and exceptions.
// No local reference escapes the callback, including on an early return.
struct Frame {
    JNIEnv *env = environment();
    bool pushed = env && env->PushLocalFrame(32) == JNI_OK;

    bool failed() const { return !pushed || env->ExceptionCheck(); }
    ~Frame() {
        if (!env) return;
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            std::fputs("SBR JNI: reverse callback threw\n", stderr);
        }
        if (pushed) env->PopLocalFrame(nullptr);
    }
    jmethodID method(jobject target, const char *name, const char *signature) const {
        if (!target || failed()) return nullptr;
        jclass cls = env->GetObjectClass(target);
        return cls ? env->GetMethodID(cls, name, signature) : nullptr;
    }
    // The C API uses UTF-8, not JNI's modified UTF-8. IP literals are ASCII.
    jstring text(const char *data, size_t size) const {
        if (failed() || size > INT_MAX) return nullptr;
        auto bytes = env->NewByteArray(static_cast<jsize>(size));
        if (!bytes) return nullptr;
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(size),
                                reinterpret_cast<const jbyte *>(data));
        if (failed()) return nullptr;
        auto cls = env->FindClass("java/lang/String");
        if (!cls) return nullptr;
        auto ctor = env->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
        if (!ctor) return nullptr;
        auto charset = env->NewStringUTF("UTF-8");
        if (!charset) return nullptr;
        auto value = env->NewObject(cls, ctor, bytes, charset);
        return failed() ? nullptr : static_cast<jstring>(value);
    }
    jstring text(const char *data) const {
        if (failed()) return nullptr;
        if (!data) data = "";
        for (const unsigned char *p = reinterpret_cast<const unsigned char *>(data); *p; ++p) {
            if (*p >= 128) return text(data, std::strlen(data));
        }
        return env->NewStringUTF(data);
    }
    int copy(jobject value, char *out, int cap, int missing = -1) const {
        if (failed() || !value) return missing;
        auto get = method(value, "getBytes", "(Ljava/lang/String;)[B");
        if (!get) return missing;
        auto charset = env->NewStringUTF("UTF-8");
        if (!charset) return missing;
        auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(value, get, charset));
        if (failed() || !bytes) return missing;
        const jsize n = env->GetArrayLength(bytes);
        if (n == INT_MAX) return missing;
        if (out && cap > n) {
            env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(out));
            if (failed()) return missing;
            out[n] = 0;
        }
        return n + 1;
    }
};

bool deliver(void *receiver, const uint8_t *data, size_t size) {
    Frame f;
    auto target = static_cast<jobject>(receiver);
    auto id = f.method(target, "onMessage", "(Ljava/lang/String;)Z");
    if (!id) return false;
    auto message = f.text(reinterpret_cast<const char *>(data), size);
    if (!message) return false;
    auto keep = f.env->CallBooleanMethod(target, id, message);
    // A thrown handler is logged and cleared by Frame; keep the session.
    return f.failed() || keep == JNI_TRUE;
}

void releaseReceiver(void *receiver) {
    // Hub calls release exactly once after the last delivery returns.
    if (auto env = environment()) env->DeleteGlobalRef(static_cast<jobject>(receiver));
}

// user_data is an opaque, never recycled integer, not a pointer to storage.
// Services copy it at create. Removal prevents new acquisitions; each
// in-flight call already has its own strong local ref. No lock across Java.
std::mutex registryLock;
std::unordered_map<uintptr_t, jobject> registry;
uintptr_t lastToken = 0;
// Token currently published as the process-global host, or
// 0 when none is. Separate from lastToken (the issuance
// high-water mark): retiring the published registration
// re-publishes an older survivor, whose token is below
// lastToken but must still be recognised as published
// when it is retired in turn.
uintptr_t publishedToken = 0;

struct Call : Frame {
    jobject target = nullptr;
    explicit Call(void *key) {
        if (failed()) return;
        std::lock_guard<std::mutex> lock(registryLock);
        auto it = registry.find(reinterpret_cast<uintptr_t>(key));
        if (it != registry.end()) target = env->NewLocalRef(it->second);
    }
    jmethodID lookup(const char *name, const char *signature) const {
        return method(target, name, signature);
    }
};

int protectSocket(void *key, int fd, const char *destination) {
    Call c(key);
    auto id = c.lookup("protectSocket", "(ILjava/lang/String;)Z");
    if (!id) return 1;
    auto address = destination ? c.text(destination) : nullptr;
    if (destination && !address) return 1;
    const auto ok = c.env->CallBooleanMethod(c.target, id, fd, address);
    return !c.failed() && ok == JNI_TRUE ? 0 : 1;
}

int openTun(void *key, const char *tag, const char *options, int *out) {
    Call c(key);
    auto id = c.lookup("openTun", "(Ljava/lang/String;Ljava/lang/String;)I");
    if (!id || !out) return 1;
    auto a = c.text(tag), b = c.text(options);
    if (!a || !b) return 1;
    const int fd = c.env->CallIntMethod(c.target, id, a, b);
    if (c.failed() || fd < 0) return 1;
    *out = fd;
    return 0;
}

int interfaces(void *key, char *out, int cap) {
    Call c(key);
    auto id = c.lookup("getInterfacesJson", "()Ljava/lang/String;");
    return id ? c.copy(c.env->CallObjectMethod(c.target, id), out, cap) : -1;
}

int wifi(void *key, char *ssid, int n, char *bssid, int m) {
    Call c(key);
    auto id = c.lookup("readWifiState", "()[Ljava/lang/String;");
    if (!id) return 1;
    auto pair = static_cast<jobjectArray>(c.env->CallObjectMethod(c.target, id));
    if (c.failed() || !pair || c.env->GetArrayLength(pair) < 2) return 1;
    for (int i = 0; i < 2; ++i) {
        jobject value = c.env->GetObjectArrayElement(pair, i);
        if (c.failed()) return 1;
        if (!value) value = c.text("");
        if (c.copy(value, i ? bssid : ssid, i ? m : n) < 0) return 1;
    }
    return 0;
}

int owner(void *key, int protocol, const char *source, int sport,
          const char *destination, int dport, char *out, int cap) {
    Call c(key);
    auto id = c.lookup("findConnectionOwnerJson",
        "(ILjava/lang/String;ILjava/lang/String;I)Ljava/lang/String;");
    if (!id) return 0;
    auto a = c.text(source), b = c.text(destination);
    if (!a || !b) return 0;
    return c.copy(c.env->CallObjectMethod(c.target, id, protocol, a, sport, b, dport), out, cap, 0);
}

int notify(void *key, const char *identifier, const char *type, int typeId,
           const char *title, const char *body, const char *url) {
    Call c(key);
    auto id = c.lookup("sendNotification",
        "(Ljava/lang/String;Ljava/lang/String;ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z");
    if (!id) return 1;
    auto a = c.text(identifier), b = c.text(type), d = c.text(title), e = c.text(body), f = c.text(url);
    if (!a || !b || !d || !e || !f) return 1;
    auto ok = c.env->CallBooleanMethod(c.target, id, a, b, typeId, d, e, f);
    return !c.failed() && ok == JNI_TRUE ? 0 : 1;
}

void clearDns(void *key) {
    Call c(key);
    if (auto id = c.lookup("clearDnsCache", "()V")) c.env->CallVoidMethod(c.target, id);
}

int dnsRaw(void *key) {
    Call c(key);
    auto id = c.lookup("localDnsRaw", "()Ljava/lang/Boolean;");
    if (!id) return -1;
    auto value = c.env->CallObjectMethod(c.target, id);
    if (c.failed() || !value) return -1;
    auto unbox = c.method(value, "booleanValue", "()Z");
    if (!unbox) return -1;
    auto raw = c.env->CallBooleanMethod(value, unbox);
    return c.failed() ? -1 : (raw ? 1 : 0);
}

int dnsExchange(void *key, const uint8_t *data, size_t n, uint8_t *out, size_t cap, size_t *len) {
    Call c(key);
    auto id = c.lookup("localDnsExchange", "([B)[B");
    if (!id || !data || !len || n > INT_MAX) return 1;
    auto input = c.env->NewByteArray(static_cast<jsize>(n));
    if (!input) return 1;
    c.env->SetByteArrayRegion(input, 0, static_cast<jsize>(n), reinterpret_cast<const jbyte *>(data));
    if (c.failed()) return 1;
    auto bytes = static_cast<jbyteArray>(c.env->CallObjectMethod(c.target, id, input));
    if (c.failed() || !bytes) return 1;
    const jsize count = c.env->GetArrayLength(bytes);
    *len = static_cast<size_t>(count);
    if (*len > cap) return 2;
    if (!out) return 1;
    c.env->GetByteArrayRegion(bytes, 0, count, reinterpret_cast<jbyte *>(out));
    return c.failed() ? 1 : 0;
}

// Tailscale identity seal/open (host Keystore AEAD). Same
// byte[] in/out shape as dnsExchange, with a second input
// array for the AAD: 0 ok, 2 out too small (*out_len =
// required capacity, nothing copied), anything else failure
// (including the Java side returning null). The kernel must
// never fall back to plaintext on failure.
int tailscaleCrypto(void *key, const char *name,
                    const uint8_t *aad, size_t aad_len,
                    const uint8_t *input, size_t input_len,
                    uint8_t *out, size_t out_cap, size_t *out_len) {
    Call c(key);
    auto id = c.lookup(name, "([B[B)[B");
    if (!id || !out_len) return 1;
    if ((!aad && aad_len > 0) || (!input && input_len > 0)) return 1;
    if (aad_len > INT_MAX || input_len > INT_MAX) return 1;
    auto aadBytes = c.env->NewByteArray(static_cast<jsize>(aad_len));
    if (!aadBytes) return 1;
    if (aad_len > 0) {
        c.env->SetByteArrayRegion(aadBytes, 0, static_cast<jsize>(aad_len),
                                  reinterpret_cast<const jbyte *>(aad));
    }
    auto inputBytes = c.env->NewByteArray(static_cast<jsize>(input_len));
    if (!inputBytes) return 1;
    if (input_len > 0) {
        c.env->SetByteArrayRegion(inputBytes, 0, static_cast<jsize>(input_len),
                                  reinterpret_cast<const jbyte *>(input));
    }
    if (c.failed()) return 1;
    auto bytes = static_cast<jbyteArray>(
        c.env->CallObjectMethod(c.target, id, aadBytes, inputBytes));
    if (c.failed() || !bytes) return 1;
    const jsize count = c.env->GetArrayLength(bytes);
    *out_len = static_cast<size_t>(count);
    if (*out_len > out_cap) return 2;
    if (count > 0 && !out) return 1;
    if (count > 0) {
        c.env->GetByteArrayRegion(bytes, 0, count, reinterpret_cast<jbyte *>(out));
    }
    return c.failed() ? 1 : 0;
}

int tailscaleSeal(void *key, const uint8_t *aad, size_t aad_len,
                  const uint8_t *input, size_t input_len,
                  uint8_t *out, size_t out_cap, size_t *out_len) {
    return tailscaleCrypto(key, "tailscaleSeal", aad, aad_len,
                           input, input_len, out, out_cap, out_len);
}

int tailscaleOpen(void *key, const uint8_t *aad, size_t aad_len,
                  const uint8_t *input, size_t input_len,
                  uint8_t *out, size_t out_cap, size_t *out_len) {
    return tailscaleCrypto(key, "tailscaleOpen", aad, aad_len,
                           input, input_len, out, out_cap, out_len);
}

int dnsLookup(void *key, const char *network, const char *domain, char *out, int cap) {
    Call c(key);
    auto id = c.lookup("localDnsLookup", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    if (!id) return -1;
    auto a = c.text(network), b = c.text(domain);
    if (!a || !b) return -1;
    return c.copy(c.env->CallObjectMethod(c.target, id, a, b), out, cap);
}
} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *machine, void *) {
    vm = machine;
    if (pthread_key_create(&attached, [](void *) { vm->DetachCurrentThread(); }) != 0) return JNI_ERR;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_sbr_box_core_SingBoxNative_nativeOpenScoped(JNIEnv *env, jobject, jobject receiver) {
    auto ref = env->NewGlobalRef(receiver);
    if (!ref) return 0;
    return static_cast<jlong>(sbffi_hub_open_callback(deliver, ref, releaseReceiver));
}

namespace {
// Publish `token` as the process-global platform host the
// kernel copies at service create/reload. Caller holds
// registryLock and `token` is a live registry entry.
void publishHost(uintptr_t token) {
    SbPlatformCallbacks cb{};
    cb.user_data = reinterpret_cast<void *>(token);
    cb.protect_socket = protectSocket;
    cb.open_tun = openTun;
    cb.get_interfaces = interfaces;
    cb.read_wifi_state = wifi;
    cb.find_connection_owner = owner;
    cb.send_notification = notify;
    cb.clear_dns_cache = clearDns;
    cb.local_dns_raw = dnsRaw;
    cb.local_dns_exchange = dnsExchange;
    cb.local_dns_lookup = dnsLookup;
    // Appended at the end of SbPlatformCallbacks by the kernel
    // pin carrying the Rust Tailscale host-storage contract;
    // the previous pin's header has no such fields, so this
    // only compiles once the pin is bumped (expected).
    cb.tailscale_seal = tailscaleSeal;
    cb.tailscale_open = tailscaleOpen;
    sbffi_hub_set_platform_host(&cb);
    publishedToken = token;
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_sbr_box_core_SingBoxNative_nativeRegisterScoped(JNIEnv *env, jobject, jobject target) {
    std::lock_guard<std::mutex> lock(registryLock);
    if (lastToken == UINTPTR_MAX) return 0;
    auto ref = env->NewGlobalRef(target);
    if (!ref) return 0;
    auto token = ++lastToken;
    try {
        registry.emplace(token, ref);
    } catch (const std::bad_alloc &) {
        env->DeleteGlobalRef(ref);
        --lastToken;
        return 0;
    }
    publishHost(token);
    return static_cast<jlong>(token);
}

extern "C" JNIEXPORT void JNICALL
Java_com_sbr_box_core_SingBoxNative_nativeRetireScoped(JNIEnv *env, jobject, jlong token) {
    std::lock_guard<std::mutex> lock(registryLock);
    auto it = registry.find(static_cast<uintptr_t>(token));
    if (it == registry.end()) return;
    const bool wasPublished = it->first == publishedToken;
    env->DeleteGlobalRef(it->second);
    registry.erase(it);
    if (!wasPublished) return;
    // The retired registration was the published host, but
    // an older service may still be alive (a failed create
    // or a second service's destroy retires the newest
    // token): clearing the host to nullptr here left that
    // service's next reload with no platform callbacks at
    // all. Restore the newest surviving registration;
    // only clear when none remains.
    uintptr_t survivor = 0;
    for (const auto &entry : registry) {
        if (entry.first > survivor) survivor = entry.first;
    }
    if (survivor != 0) {
        publishHost(survivor);
    } else {
        sbffi_hub_set_platform_host(nullptr);
        publishedToken = 0;
    }
}
