// One interpreter per isolated service process. LP64 Android targets only.
// Only public C API symbols; no access to CPython structure layouts.
#include <jni.h>
#include <stdint.h>
#include <stddef.h>

typedef struct PyInitConfig Config;
typedef struct _object Object;
extern Config *PyInitConfig_Create(void);
extern void PyInitConfig_Free(Config *);
extern int PyInitConfig_SetInt(Config *, const char *, int64_t);
extern int PyInitConfig_SetStr(Config *, const char *, const char *);
extern int PyInitConfig_SetStrList(Config *, const char *, size_t, char *const *);
extern int Py_InitializeFromInitConfig(Config *);
extern Object *PyImport_AddModule(const char *);
extern void Py_IncRef(Object *);
extern Object *PyModule_GetDict(Object *);
extern Object *PyUnicode_DecodeUTF8(const char *, long, const char *);
extern Object *PyUnicode_FromString(const char *);
extern const char *PyUnicode_AsUTF8AndSize(Object *, long *);
extern int PyDict_SetItemString(Object *, const char *, Object *);
extern Object *PyDict_GetItemString(Object *, const char *);
extern int PyRun_SimpleStringFlags(const char *, void *);

struct limits { unsigned long soft, hard; };
extern int setrlimit(int, const struct limits *);
extern int open(const char *, int, ...);
extern long read(int, void *, size_t);
extern int close(int);
extern int getpagesize(void);

static void limit_resources(void) {
    // Linux RLIMIT_CPU, RLIMIT_NPROC, RLIMIT_AS. Keep the existing Android
    // runtime mappings, including the reserved Java heap, outside the budget.
    // NPROC counts threads too. Leave room for ART GC and Binder threads
    // so the service can still receive STOP while a script is running.
    struct limits cpu = {12, 12}, children = {64, 64};
    setrlimit(0, &cpu);
    setrlimit(6, &children);
    int fd = open("/proc/self/statm", 0);
    if (fd < 0) return;
    char buf[64];
    long n = read(fd, buf, sizeof(buf));
    close(fd);
    unsigned long pages = 0;
    for (long i = 0; i < n && buf[i] >= '0' && buf[i] <= '9'; ++i)
        pages = pages * 10 + buf[i] - '0';
    if (pages) {
        unsigned long cap = pages * getpagesize() + (128UL << 20);
        struct limits memory = {cap, cap};
        setrlimit(9, &memory);
    }
}

static int init(const char *path) {
    Config *c = PyInitConfig_Create(); // isolated configuration
    if (!c) return 0;
    char *paths[] = {(char *)path};
    int ok = PyInitConfig_SetStrList(c, "module_search_paths", 1, paths) == 0 &&
             PyInitConfig_SetStr(c, "home", path) == 0 &&
             PyInitConfig_SetStr(c, "executable", "/lightchat/python") == 0 &&
             PyInitConfig_SetInt(c, "site_import", 0) == 0 &&
             PyInitConfig_SetInt(c, "write_bytecode", 0) == 0 &&
             PyInitConfig_SetInt(c, "install_signal_handlers", 0) == 0 &&
             Py_InitializeFromInitConfig(c) == 0;
    PyInitConfig_Free(c);
    return ok;
}

static int put(JNIEnv *env, Object *dict, const char *name, jbyteArray arr) {
    jsize n = (*env)->GetArrayLength(env, arr);
    jbyte *data = (*env)->GetByteArrayElements(env, arr, NULL);
    if (!data) return 0;
    Object *value = PyUnicode_DecodeUTF8((char *)data, n, "strict");
    (*env)->ReleaseByteArrayElements(env, arr, data, JNI_ABORT);
    return value && PyDict_SetItemString(dict, name, value) == 0;
}

JNIEXPORT jbyteArray JNICALL
Java_com_yhn_lightchat_PythonService_execute(JNIEnv *env, jclass type,
    jstring path, jstring libs, jbyteArray bootstrap, jbyteArray source, jbyteArray input) {
    const char *search = (*env)->GetStringUTFChars(env, path, NULL);
    if (!search) return NULL;
    int ready = init(search);
    (*env)->ReleaseStringUTFChars(env, path, search);
    if (!ready) return NULL;

    Object *module = PyImport_AddModule("__main__");
    // The runner replaces sys.modules["__main__"] for dataclasses and imports.
    if (module) Py_IncRef(module);
    Object *dict = module ? PyModule_GetDict(module) : NULL;
    if (!dict || !put(env, dict, "_source", source) || !put(env, dict, "_stdin", input))
        return NULL;
    const char *directory = (*env)->GetStringUTFChars(env, libs, NULL);
    if (!directory) return NULL;
    Object *libdir = PyUnicode_FromString(directory);
    (*env)->ReleaseStringUTFChars(env, libs, directory);
    if (!libdir || PyDict_SetItemString(dict, "_libs", libdir)) return NULL;
    jbyte *script = (*env)->GetByteArrayElements(env, bootstrap, NULL);
    if (!script) return NULL;
    limit_resources();
    int rc = PyRun_SimpleStringFlags((char *)script, NULL);
    (*env)->ReleaseByteArrayElements(env, bootstrap, script, JNI_ABORT);
    if (rc) return NULL;
    Object *result = PyDict_GetItemString(dict, "_result");
    long size = 0;
    const char *bytes = result ? PyUnicode_AsUTF8AndSize(result, &size) : NULL;
    if (!bytes || size < 1 || size > 49153) return NULL;
    jbyteArray out = (*env)->NewByteArray(env, (jsize)size);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, (jsize)size, (const jbyte *)bytes);
    // No interpreter reuse or untrusted atexit handlers. The service kills
    // this process after delivery, releasing all interpreter-owned objects.
    return out;
}
