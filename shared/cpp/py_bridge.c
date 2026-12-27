#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef __ANDROID__
#include <android/log.h>
#include <jni.h>
#else
#include "py_bridge.h"
#endif

typedef struct PyInitConfig PyInitConfig;

static int started;

static int (*run_string)(const char*);
static int (*gil_ensure)(void);
static void (*gil_release)(int);

static int bad(char* problem, size_t size, const char* what, const char* detail) {
    snprintf(problem, size, "%s: %s", what, detail ? detail : "unknown");
    return -1;
}

static int begin(void* python, const char* home, const char* program, const char* bytecode, char* problem, size_t size) {
    PyInitConfig* (*create)(void) = dlsym(python, "PyInitConfig_Create");
    int (*set_str)(PyInitConfig*, const char*, const char*) = dlsym(python, "PyInitConfig_SetStr");
    int (*set_int)(PyInitConfig*, const char*, long long) = dlsym(python, "PyInitConfig_SetInt");
    int (*get_error)(PyInitConfig*, const char**) = dlsym(python, "PyInitConfig_GetError");
    void (*destroy)(PyInitConfig*) = dlsym(python, "PyInitConfig_Free");
    int (*initialize)(PyInitConfig*) = dlsym(python, "Py_InitializeFromInitConfig");
    void* (*save_thread)(void) = dlsym(python, "PyEval_SaveThread");
    run_string = dlsym(python, "PyRun_SimpleString");
    gil_ensure = dlsym(python, "PyGILState_Ensure");
    gil_release = dlsym(python, "PyGILState_Release");
    if (!create || !set_str || !set_int || !get_error || !destroy || !initialize || !save_thread || !run_string || !gil_ensure || !gil_release)
        return bad(problem, size, "symbols", dlerror());
    PyInitConfig* config = create();
    if (!config) return bad(problem, size, "config", "no memory");
    int failed = set_str(config, "home", home) < 0
        || (program && set_str(config, "executable", program) < 0)
        || (bytecode && set_str(config, "pycache_prefix", bytecode) < 0)
        || set_int(config, "install_signal_handlers", 0) < 0
        || set_int(config, "user_site_directory", 0) < 0
        || set_int(config, "use_environment", 0) < 0
        || set_int(config, "parse_argv", 0) < 0
        || initialize(config) < 0;
    if (failed) {
        const char* error = NULL;
        get_error(config, &error);
        bad(problem, size, "start", error);
    }
    destroy(config);
    if (failed) return -1;
    save_thread();
    started = 1;
    return 0;
}

static int run(const char* code) {
    int state = gil_ensure();
    int result = run_string(code);
    gil_release(state);
    return result;
}

void am_free(char* text) { free(text); }

#ifdef __ANDROID__

static JavaVM* vm;
static jclass engine;
static jmethodID callback;
static pthread_key_t attached;

static void detach(void* unused) {
    (void)unused;
    (*vm)->DetachCurrentThread(vm);
}

static JNIEnv* env_here(void) {
    JNIEnv* env = NULL;
    if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) == JNI_OK) return env;
    if ((*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return NULL;
    pthread_setspecific(attached, env);
    return env;
}

char* am_call(const char* request) {
    JNIEnv* env = env_here();
    if (!env || !request) return NULL;
    jsize n = (jsize)strlen(request);
    jbyteArray in = (*env)->NewByteArray(env, n);
    if (!in) {
        (*env)->ExceptionClear(env);
        return NULL;
    }
    (*env)->SetByteArrayRegion(env, in, 0, n, (const jbyte*)request);
    jbyteArray out = (jbyteArray)(*env)->CallStaticObjectMethod(env, engine, callback, in);
    (*env)->DeleteLocalRef(env, in);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return NULL;
    }
    if (!out) return NULL;
    jsize m = (*env)->GetArrayLength(env, out);
    char* text = malloc((size_t)m + 1);
    if (text) {
        (*env)->GetByteArrayRegion(env, out, 0, m, (jbyte*)text);
        text[m] = 0;
    }
    (*env)->DeleteLocalRef(env, out);
    return text;
}

static jstring fail(JNIEnv* env, const char* message) {
    (*env)->ExceptionClear(env);
    __android_log_print(ANDROID_LOG_WARN, "AMPython", "%s", message);
    return (*env)->NewStringUTF(env, message);
}

JNIEXPORT jstring JNICALL Java_app_absentmotion_tools_PyEngine_nativeStart(JNIEnv* env, jclass cls, jobjectArray libs, jstring home) {
    if (started) return NULL;
    if (!vm) {
        jmethodID found = (*env)->GetStaticMethodID(env, cls, "call", "([B)[B");
        if (!found) return fail(env, "callback: missing");
        if (pthread_key_create(&attached, detach) != 0) return fail(env, "thread key: unavailable");
        callback = found;
        engine = (jclass)(*env)->NewGlobalRef(env, cls);
        (*env)->GetJavaVM(env, &vm);
    }
    void* python = NULL;
    char problem[512];
    jsize count = (*env)->GetArrayLength(env, libs);
    for (jsize i = 0; i < count; i++) {
        jstring path = (jstring)(*env)->GetObjectArrayElement(env, libs, i);
        const char* text = (*env)->GetStringUTFChars(env, path, NULL);
        python = dlopen(text, RTLD_NOW | RTLD_GLOBAL);
        (*env)->ReleaseStringUTFChars(env, path, text);
        (*env)->DeleteLocalRef(env, path);
        if (!python) {
            bad(problem, sizeof problem, "load", dlerror());
            return fail(env, problem);
        }
    }
    const char* home_text = (*env)->GetStringUTFChars(env, home, NULL);
    int failed = begin(python, home_text, NULL, NULL, problem, sizeof problem);
    (*env)->ReleaseStringUTFChars(env, home, home_text);
    return failed ? fail(env, problem) : NULL;
}

JNIEXPORT jint JNICALL Java_app_absentmotion_tools_PyEngine_nativeRun(JNIEnv* env, jclass cls, jstring code) {
    (void)cls;
    if (!started) return -2;
    const char* text = (*env)->GetStringUTFChars(env, code, NULL);
    if (!text) return -3;
    int result = run(text);
    (*env)->ReleaseStringUTFChars(env, code, text);
    return result;
}

#else

static am_python_answer answer;

char* am_call(const char* request) { return answer && request ? answer(request) : NULL; }

typedef struct {
    const char* library;
    const char* home;
    const char* program;
    const char* bytecode;
    const char* code;
    char* problem;
    int size;
    int result;
} Job;

static void* work(void* pointer) {
    Job* job = pointer;
    if (job->code) {
        job->result = started ? run(job->code) : -2;
        return NULL;
    }
    void* python = dlopen(job->library, RTLD_NOW | RTLD_GLOBAL);
    job->result = python ? begin(python, job->home, job->program, job->bytecode, job->problem, (size_t)job->size) : bad(job->problem, (size_t)job->size, "load", dlerror());
    return NULL;
}

static int on_big_stack(Job* job) {
    pthread_attr_t attributes;
    pthread_t thread;
    pthread_attr_init(&attributes);
    pthread_attr_setstacksize(&attributes, 16 << 20);
    job->result = -3;
    if (pthread_create(&thread, &attributes, work, job) == 0) pthread_join(thread, NULL);
    pthread_attr_destroy(&attributes);
    return job->result;
}

int am_python_start(const char* library, const char* home, const char* program, const char* bytecode, am_python_answer respond, char* problem, int size) {
    if (started) return 0;
    answer = respond;
    Job job = {library, home, program, bytecode, NULL, problem, size, 0};
    snprintf(problem, (size_t)size, "no thread");
    return on_big_stack(&job);
}

int am_python_run(const char* code) {
    Job job = {NULL, NULL, NULL, NULL, code, NULL, 0, 0};
    return on_big_stack(&job);
}

#endif
