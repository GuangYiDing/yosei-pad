#ifdef __ANDROID__
#include <android/log.h>
#include <jni.h>
#include <stdlib.h>

void yosei_android_log(int level, const char* msg) {
    if (msg != NULL) {
        __android_log_print(level, "YoseiTsnet", "%s", msg);
    }
}

extern void YoseiTsnetSetInterfaces(char* ifacesJson, char* defaultIf, char* defaultGw);
extern int YoseiTsnetStart(char* dir, char* hostname);
extern int YoseiTsnetSignIn(void);
extern int YoseiTsnetSignOut(void);
extern void YoseiTsnetStop(void);
extern char* YoseiTsnetGetStatusJson(void);
extern int YoseiTsnetOpenTcpBridge(char* targetAddr);
extern void YoseiTsnetCloseTcpBridge(int port);
extern int YoseiTsnetOpenUdpBridge(char* targetAddr);
extern void YoseiTsnetCloseUdpBridge(int port);
extern void YoseiTsnetFreeString(char* s);

JNIEXPORT void JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeSetInterfaces(
    JNIEnv* env, jclass clazz, jstring jIfacesJson, jstring jDefaultIf, jstring jDefaultGw) {
    (void)clazz;
    const char* ifaces = (*env)->GetStringUTFChars(env, jIfacesJson, NULL);
    const char* defIf = (*env)->GetStringUTFChars(env, jDefaultIf, NULL);
    const char* defGw = (*env)->GetStringUTFChars(env, jDefaultGw, NULL);
    YoseiTsnetSetInterfaces((char*)ifaces, (char*)defIf, (char*)defGw);
    (*env)->ReleaseStringUTFChars(env, jIfacesJson, ifaces);
    (*env)->ReleaseStringUTFChars(env, jDefaultIf, defIf);
    (*env)->ReleaseStringUTFChars(env, jDefaultGw, defGw);
}

JNIEXPORT jint JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeStart(
    JNIEnv* env, jclass clazz, jstring jDir, jstring jHostname) {
    (void)clazz;
    const char* dir = (*env)->GetStringUTFChars(env, jDir, NULL);
    const char* host = (*env)->GetStringUTFChars(env, jHostname, NULL);
    int res = YoseiTsnetStart((char*)dir, (char*)host);
    (*env)->ReleaseStringUTFChars(env, jDir, dir);
    (*env)->ReleaseStringUTFChars(env, jHostname, host);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeSignIn(JNIEnv* env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jint)YoseiTsnetSignIn();
}

JNIEXPORT jint JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeSignOut(JNIEnv* env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jint)YoseiTsnetSignOut();
}

JNIEXPORT void JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeStop(JNIEnv* env, jclass clazz) {
    (void)env;
    (void)clazz;
    YoseiTsnetStop();
}

JNIEXPORT jstring JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeGetStatusJson(JNIEnv* env, jclass clazz) {
    (void)clazz;
    char* json = YoseiTsnetGetStatusJson();
    if (json == NULL) {
        return (*env)->NewStringUTF(env, "{\"state\":\"off\",\"peers\":[]}");
    }
    jstring out = (*env)->NewStringUTF(env, json);
    YoseiTsnetFreeString(json);
    return out;
}

JNIEXPORT jint JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeOpenTcpBridge(
    JNIEnv* env, jclass clazz, jstring jTarget) {
    (void)clazz;
    const char* target = (*env)->GetStringUTFChars(env, jTarget, NULL);
    int port = YoseiTsnetOpenTcpBridge((char*)target);
    (*env)->ReleaseStringUTFChars(env, jTarget, target);
    return (jint)port;
}

JNIEXPORT void JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeCloseTcpBridge(
    JNIEnv* env, jclass clazz, jint port) {
    (void)env;
    (void)clazz;
    YoseiTsnetCloseTcpBridge((int)port);
}

JNIEXPORT jint JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeOpenUdpBridge(
    JNIEnv* env, jclass clazz, jstring jTarget) {
    (void)clazz;
    const char* target = (*env)->GetStringUTFChars(env, jTarget, NULL);
    int port = YoseiTsnetOpenUdpBridge((char*)target);
    (*env)->ReleaseStringUTFChars(env, jTarget, target);
    return (jint)port;
}

JNIEXPORT void JNICALL
Java_app_yosei_pad_tailnet_TsnetNative_nativeCloseUdpBridge(
    JNIEnv* env, jclass clazz, jint port) {
    (void)env;
    (void)clazz;
    YoseiTsnetCloseUdpBridge((int)port);
}
#else
void yosei_android_log(int level, const char* msg) {
    (void)level;
    (void)msg;
}
#endif
