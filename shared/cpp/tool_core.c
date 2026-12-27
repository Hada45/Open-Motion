#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "quickjs.h"
#include "tool_core.h"
#include "tool_wasm.h"

#define MAX_CALLS 64
#define MAX_MESSAGE (4 << 20)
#define MAX_NAME 64

typedef struct {
    const ToolHost* host;
    const char* const* names;
    int count;
    int64_t ticks_left;
    int64_t ticks_total;
    int64_t ticks_between;
    int64_t ms_between;
    int64_t deadline;
    int64_t wasm_fuel;
    int wasm_modules;
    ToolWasmLimits wasm;
    int why;
} Run;

enum { WHY_NONE, WHY_STOPPED, WHY_TICKS, WHY_TIME, WHY_TOTAL };

typedef struct Block {
    struct Block* prev;
    struct Block* next;
    size_t size;
    size_t pad;
} Block;

typedef struct {
    Block head;
    size_t used;
    size_t limit;
    size_t churn;
    Run* run;
} Heap;

static int overdue(Run* run);

static void* heap_malloc(void* opaque, size_t size) {
    Heap* heap = opaque;
    if (size > heap->limit || heap->used + size > heap->limit) return NULL;
    if ((heap->churn += size + 64) > (1 << 20)) {
        heap->churn = 0;
        if (heap->run && overdue(heap->run)) return NULL;
    }
    Block* b = malloc(sizeof(Block) + size);
    if (!b) return NULL;
    b->size = size;
    b->prev = &heap->head;
    b->next = heap->head.next;
    heap->head.next->prev = b;
    heap->head.next = b;
    heap->used += size;
    return b + 1;
}

static void* heap_calloc(void* opaque, size_t count, size_t size) {
    if (size && count > SIZE_MAX / size) return NULL;
    void* p = heap_malloc(opaque, count * size);
    if (p) memset(p, 0, count * size);
    return p;
}

static void heap_free(void* opaque, void* ptr) {
    if (!ptr) return;
    Heap* heap = opaque;
    Block* b = (Block*)ptr - 1;
    b->prev->next = b->next;
    b->next->prev = b->prev;
    heap->used -= b->size;
    free(b);
}

static void* heap_realloc(void* opaque, void* ptr, size_t size) {
    if (!ptr) return heap_malloc(opaque, size);
    if (!size) { heap_free(opaque, ptr); return NULL; }
    Block* b = (Block*)ptr - 1;
    size_t old = b->size;
    void* fresh = heap_malloc(opaque, size);
    if (!fresh) return NULL;
    memcpy(fresh, ptr, old < size ? old : size);
    heap_free(opaque, ptr);
    return fresh;
}

static size_t heap_usable(const void* ptr) {
    return ptr ? ((const Block*)ptr - 1)->size : 0;
}

static const JSMallocFunctions heap_functions = { heap_calloc, heap_malloc, heap_free, heap_realloc, heap_usable };

static void heap_release(Heap* heap) {
    Block* b = heap->head.next;
    while (b != &heap->head) {
        Block* next = b->next;
        free(b);
        b = next;
    }
    heap->head.next = heap->head.prev = &heap->head;
    heap->used = 0;
}

static int64_t now_ms(void) {
    struct timespec t;
#ifdef _WIN32
    timespec_get(&t, TIME_UTC);
#else
    clock_gettime(CLOCK_MONOTONIC, &t);
#endif
    return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static void restart_clock(Run* run) {
    run->ticks_left = run->ticks_between;
    run->deadline = now_ms() + run->ms_between;
}

static int host_stopped(void* opaque) {
    Run* run = opaque;
    return run->host->stopped && run->host->stopped(run->host->opaque);
}

static char* host_exchange(void* opaque, int kind, const char* data, size_t length, size_t* answer_length) {
    Run* run = opaque;
    if (!run->host->call || run->why != WHY_NONE) return NULL;
    char* answer = run->host->call(run->host->opaque, kind, data, length, answer_length);
    restart_clock(run);
    if (host_stopped(run)) {
        free(answer);
        run->why = WHY_STOPPED;
        return NULL;
    }
    return answer;
}

static void host_print(void* opaque, const char* text, size_t length) {
    Run* run = opaque;
    if (run->host->print) run->host->print(run->host->opaque, text, length);
}

static int overdue(Run* run) {
    if (run->why != WHY_NONE) return 1;
    if (host_stopped(run)) run->why = WHY_STOPPED;
    else if (now_ms() > run->deadline) run->why = WHY_TIME;
    return run->why != WHY_NONE;
}

static int interrupt(JSContext* ctx, void* opaque) {
    (void)ctx;
    Run* run = opaque;
    if (run->why != WHY_NONE) return 1;
    if (--run->ticks_total <= 0 || run->wasm_fuel <= 0) run->why = WHY_TOTAL;
    else if (--run->ticks_left <= 0) run->why = WHY_TICKS;
    return overdue(run);
}

static JSValue call_host(JSContext* ctx, JSValueConst self, int argc, JSValueConst* argv, int magic) {
    (void)self;
    Run* run = JS_GetContextOpaque(ctx);
    if (magic < 0 || magic >= run->count || !run->host->call) return JS_ThrowInternalError(ctx, "unknown call");
    if (run->why == WHY_NONE && (run->ticks_total -= 10) <= 0) run->why = WHY_TOTAL;
    if (run->why != WHY_NONE) return JS_ThrowInternalError(ctx, "interrupted");
    JSValue list = JS_NewArray(ctx);
    if (JS_IsException(list)) return list;
    for (int i = 0; i < argc; i++) {
        if (JS_SetPropertyUint32(ctx, list, (uint32_t)i, JS_DupValue(ctx, argv[i])) < 0) {
            JS_FreeValue(ctx, list);
            return JS_EXCEPTION;
        }
    }
    JSValue json = JS_JSONStringify(ctx, list, JS_UNDEFINED, JS_UNDEFINED);
    JS_FreeValue(ctx, list);
    if (JS_IsException(json)) return json;
    if (!JS_IsString(json)) {
        JS_FreeValue(ctx, json);
        return JS_ThrowTypeError(ctx, "bad arguments");
    }
    size_t length = 0;
    const char* text = JS_ToCStringLen(ctx, &length, json);
    JS_FreeValue(ctx, json);
    if (!text) return JS_EXCEPTION;
    if (length > MAX_MESSAGE) {
        JS_FreeCString(ctx, text);
        return JS_ThrowRangeError(ctx, "arguments too large");
    }
    size_t size = 0;
    char* answer = run->host->call(run->host->opaque, magic, text, length, &size);
    JS_FreeCString(ctx, text);
    if (!answer) return JS_ThrowInternalError(ctx, "the app could not answer");
    if (size < 1 || size > MAX_MESSAGE) {
        free(answer);
        return JS_ThrowInternalError(ctx, "bad answer");
    }
    restart_clock(run);
    if (host_stopped(run)) {
        free(answer);
        run->why = WHY_STOPPED;
        return JS_ThrowInternalError(ctx, "stopped");
    }
    JSValue result;
    if (answer[0] == 'R') result = JS_ParseJSON(ctx, answer + 1, size - 1, "app");
    else {
        char* message = malloc(size);
        if (!message) {
            free(answer);
            return JS_ThrowOutOfMemory(ctx);
        }
        memcpy(message, answer + 1, size - 1);
        message[size - 1] = 0;
        result = JS_ThrowPlainError(ctx, "%s", message);
        free(message);
    }
    free(answer);
    return result;
}

static int wasm_name_ok(const char* name, size_t length) {
    if (length < 6 || length > MAX_NAME || strcmp(name + length - 5, ".wasm") != 0 || name[0] == '.') return 0;
    for (size_t i = 0; i < length; i++) {
        char c = name[i];
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-')) return 0;
    }
    return 1;
}

static JSValue load_wasm(JSContext* ctx, JSValueConst self, int argc, JSValueConst* argv) {
    (void)self;
    Run* run = JS_GetContextOpaque(ctx);
    if (argc < 1 || !JS_IsString(argv[0])) return JS_ThrowTypeError(ctx, "am.wasm.load needs a file name");
    size_t length = 0;
    const char* name = JS_ToCStringLen(ctx, &length, argv[0]);
    if (!name) return JS_EXCEPTION;
    if (!wasm_name_ok(name, length) || strlen(name) != length) {
        JS_FreeCString(ctx, name);
        return JS_ThrowTypeError(ctx, "not a .wasm file of this tool");
    }
    const uint8_t* data = NULL;
    size_t size = 0;
    int found = run->host->file && run->host->file(run->host->opaque, name, &data, &size) == 0 && data;
    JS_FreeCString(ctx, name);
    if (!found) return JS_ThrowTypeError(ctx, "not a .wasm file of this tool");
    return tool_wasm_bind(ctx, data, size, &run->wasm);
}

static int install_calls(JSContext* ctx, JSValue am, Run* run) {
    for (int i = 0; i < run->count; i++) {
        const char* name = run->names[i];
        const char* dot = strchr(name, '.');
        JSValue target = JS_DupValue(ctx, am);
        if (dot) {
            char space[MAX_NAME];
            size_t n = (size_t)(dot - name);
            if (n == 0 || n >= sizeof space) { JS_FreeValue(ctx, target); return -1; }
            memcpy(space, name, n);
            space[n] = 0;
            JSValue inner = JS_GetPropertyStr(ctx, am, space);
            if (JS_IsUndefined(inner)) {
                inner = JS_NewObjectProto(ctx, JS_NULL);
                if (JS_SetPropertyStr(ctx, am, space, JS_DupValue(ctx, inner)) < 0) { JS_FreeValue(ctx, inner); JS_FreeValue(ctx, target); return -1; }
            }
            JS_FreeValue(ctx, target);
            target = inner;
            name = dot + 1;
        }
        JSValue fn = JS_NewCFunctionMagic(ctx, call_host, name, 2, JS_CFUNC_generic_magic, i);
        int ok = JS_SetPropertyStr(ctx, target, name, fn);
        JS_FreeValue(ctx, target);
        if (ok < 0) return -1;
    }
    JSValue wasm = JS_NewObjectProto(ctx, JS_NULL);
    if (JS_IsException(wasm)) return -1;
    if (JS_SetPropertyStr(ctx, wasm, "load", JS_NewCFunction(ctx, load_wasm, "load", 1)) < 0) {
        JS_FreeValue(ctx, wasm);
        return -1;
    }
    if (JS_SetPropertyStr(ctx, am, "wasm", wasm) < 0) return -1;
    return 0;
}

static int freeze_all(JSContext* ctx, JSValue am) {
    JSPropertyEnum* props = NULL;
    uint32_t n = 0;
    if (JS_GetOwnPropertyNames(ctx, &props, &n, am, JS_GPN_STRING_MASK) < 0) return -1;
    int failed = 0;
    for (uint32_t i = 0; i < n && !failed; i++) {
        JSValue v = JS_GetProperty(ctx, am, props[i].atom);
        if (JS_IsObject(v) && !JS_IsFunction(ctx, v) && JS_FreezeObject(ctx, v) < 0) failed = 1;
        JS_FreeValue(ctx, v);
    }
    JS_FreePropertyEnum(ctx, props, n);
    if (failed) return -1;
    return JS_FreezeObject(ctx, am);
}

static char* answer_of(char kind, const char* text, size_t length, size_t* out) {
    if (length > MAX_MESSAGE) length = MAX_MESSAGE;
    char* buffer = malloc(length + 2);
    if (!buffer) return NULL;
    buffer[0] = kind;
    if (length) memcpy(buffer + 1, text, length);
    buffer[length + 1] = 0;
    *out = length + 1;
    return buffer;
}

static char* failure(JSContext* ctx, Run* run, size_t* out) {
    static const char* const reasons[] = { "", "stopped", "the tool ran too long without doing anything", "the tool ran too long without doing anything", "the tool ran too long" };
    if (run->why == WHY_NONE && run->wasm_fuel <= 0) run->why = WHY_TOTAL;
    if (run->why == WHY_NONE && host_stopped(run)) run->why = WHY_STOPPED;
    if (run->why != WHY_NONE) {
        if (ctx) JS_FreeValue(ctx, JS_GetException(ctx));
        return answer_of(run->why == WHY_STOPPED ? 'S' : 'L', reasons[run->why], strlen(reasons[run->why]), out);
    }
    if (!ctx) return answer_of('E', "the tool could not start", 24, out);
    JSValue error = JS_GetException(ctx);
    JSValue stack = JS_IsError(error) ? JS_GetPropertyStr(ctx, error, "stack") : JS_UNDEFINED;
    size_t a = 0, b = 0;
    const char* message = JS_ToCStringLen(ctx, &a, error);
    const char* where = JS_IsString(stack) ? JS_ToCStringLen(ctx, &b, stack) : NULL;
    char* text = malloc(a + b + 32);
    char* result = NULL;
    if (text) {
        size_t n = 0;
        if (JS_IsNull(error) || JS_IsUndefined(error)) { memcpy(text, "out of memory", 13); n = 13; }
        else if (message) { memcpy(text, message, a); n = a; }
        if (where) { text[n++] = '\n'; memcpy(text + n, where, b); n += b; }
        result = answer_of('E', text, n, out);
        free(text);
    }
    if (message) JS_FreeCString(ctx, message);
    if (where) JS_FreeCString(ctx, where);
    JS_FreeValue(ctx, stack);
    JS_FreeValue(ctx, error);
    return result;
}

static JSContext* run_context(JSRuntime* rt) {
    JSContext* ctx = JS_NewContextRaw(rt);
    if (!ctx) return NULL;
    if (JS_AddIntrinsicBaseObjects(ctx) < 0 || JS_AddIntrinsicRegExp(ctx) < 0 || JS_AddIntrinsicJSON(ctx) < 0 || JS_AddIntrinsicMapSet(ctx) < 0) {
        JS_FreeContext(ctx);
        return NULL;
    }
    JSValue global = JS_GetGlobalObject(ctx);
    static const char* const gone[] = { "eval", "queueMicrotask", "escape", "unescape", "SharedArrayBuffer", "Atomics", "WeakRef", "FinalizationRegistry" };
    for (size_t i = 0; i < sizeof gone / sizeof *gone; i++) {
        JSAtom atom = JS_NewAtom(ctx, gone[i]);
        JS_DeleteProperty(ctx, global, atom, 0);
        JS_FreeAtom(ctx, atom);
    }
    JS_FreeValue(ctx, global);
    return ctx;
}

static uint8_t* compile(JSRuntime* rt, const char* source, size_t length, size_t* size, JSContext** error_ctx) {
    JSContext* ctx = JS_NewContextRaw(rt);
    if (!ctx) return NULL;
    if (JS_AddIntrinsicBaseObjects(ctx) < 0 || JS_AddIntrinsicEval(ctx) < 0) {
        JS_FreeContext(ctx);
        return NULL;
    }
    JS_AddIntrinsicRegExpCompiler(ctx);
    JSValue fn = JS_Eval(ctx, source, length, "main.js", JS_EVAL_TYPE_GLOBAL | JS_EVAL_FLAG_STRICT | JS_EVAL_FLAG_COMPILE_ONLY);
    if (JS_IsException(fn)) {
        *error_ctx = ctx;
        return NULL;
    }
    uint8_t* code = JS_WriteObject(ctx, size, fn, JS_WRITE_OBJ_BYTECODE);
    JS_FreeValue(ctx, fn);
    if (!code) {
        *error_ctx = ctx;
        return NULL;
    }
    uint8_t* copy = malloc(*size);
    if (copy) memcpy(copy, code, *size);
    js_free(ctx, code);
    JS_FreeContext(ctx);
    return copy;
}

static int function_name_ok(const char* name) {
    size_t n = name ? strlen(name) : 0;
    if (n == 0 || n >= MAX_NAME) return 0;
    for (size_t i = 0; i < n; i++) {
        char c = name[i];
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (i > 0 && c >= '0' && c <= '9'))) return 0;
    }
    return 1;
}

char* tool_run(const ToolRequest* request, size_t* out) {
    *out = 0;
    if (!request || !request->host || !request->limits || request->call_count < 0 || request->call_count > MAX_CALLS || !function_name_ok(request->function))
        return answer_of('E', "bad request", 11, out);
    const int64_t* limit = request->limits;
    Run run;
    memset(&run, 0, sizeof run);
    run.host = request->host;
    run.names = request->calls;
    run.count = request->call_count;
    run.ticks_between = limit[TOOL_LIMIT_TICKS_BETWEEN_CALLS] * 10;
    run.ticks_total = limit[TOOL_LIMIT_TICKS_TOTAL] * 10;
    run.ms_between = limit[TOOL_LIMIT_MS_BETWEEN_CALLS];
    run.wasm_fuel = limit[TOOL_LIMIT_WASM_FUEL];
    run.wasm_modules = (int)limit[TOOL_LIMIT_WASM_MODULES];
    run.wasm.fuel = &run.wasm_fuel;
    run.wasm.max_memory = (size_t)limit[TOOL_LIMIT_WASM_MEMORY];
    run.wasm.instances_left = &run.wasm_modules;
    run.wasm.stopped = host_stopped;
    run.wasm.print = host_print;
    run.wasm.exchange = host_exchange;
    run.wasm.opaque = &run;
    for (int i = 0; i < run.count; i++) {
        const char* name = run.names[i];
        if (!name || strlen(name) >= MAX_NAME) return answer_of('E', "bad request", 11, out);
    }
    char* code = malloc(request->source_length + 1);
    char* data = malloc(request->args_length + 1);
    char* result = NULL;
    JSRuntime* rt = NULL;
    JSContext* ctx = NULL;
    Heap heap;
    memset(&heap, 0, sizeof heap);
    heap.head.next = heap.head.prev = &heap.head;
    uint8_t* bytecode = NULL;
    if (!code || !data) { result = answer_of('E', "out of memory", 13, out); goto done; }
    memcpy(code, request->source, request->source_length);
    memcpy(data, request->args, request->args_length);
    code[request->source_length] = 0;
    data[request->args_length] = 0;
    heap.limit = (size_t)limit[TOOL_LIMIT_MEMORY] + (1 << 20);
    rt = JS_NewRuntime2(&heap_functions, &heap);
    if (!rt) { result = answer_of('E', "out of memory", 13, out); goto done; }
    JS_SetMemoryLimit(rt, (size_t)limit[TOOL_LIMIT_MEMORY]);
    JS_SetMaxStackSize(rt, (size_t)limit[TOOL_LIMIT_STACK]);
    JS_SetInterruptHandler(rt, interrupt, &run);
    restart_clock(&run);
    heap.run = &run;
    size_t size = 0;
    JSContext* broken = NULL;
    bytecode = compile(rt, code, request->source_length, &size, &broken);
    if (!bytecode) {
        result = failure(broken, &run, out);
        if (broken) JS_FreeContext(broken);
        goto done;
    }
    ctx = run_context(rt);
    if (!ctx) { result = answer_of('E', "out of memory", 13, out); goto done; }
    JS_SetContextOpaque(ctx, &run);
    JSValue fn = JS_ReadObject(ctx, bytecode, size, JS_READ_OBJ_BYTECODE);
    free(bytecode);
    bytecode = NULL;
    if (JS_IsException(fn)) { result = failure(ctx, &run, out); goto done; }
    JSValue top = JS_EvalFunction(ctx, fn);
    if (JS_IsException(top)) { result = failure(ctx, &run, out); goto done; }
    JS_FreeValue(ctx, top);
    JSValue global = JS_GetGlobalObject(ctx);
    JSAtom name = JS_NewAtom(ctx, request->function);
    JSPropertyDescriptor own;
    int has = name == JS_ATOM_NULL ? -1 : JS_GetOwnProperty(ctx, &own, global, name);
    JSValue main = JS_UNDEFINED;
    if (has == 1) {
        main = JS_DupValue(ctx, own.value);
        JS_FreeValue(ctx, own.value);
        JS_FreeValue(ctx, own.getter);
        JS_FreeValue(ctx, own.setter);
    }
    if (name != JS_ATOM_NULL) JS_FreeAtom(ctx, name);
    JS_FreeValue(ctx, global);
    if (has < 0 && JS_HasException(ctx)) { JS_FreeValue(ctx, main); result = failure(ctx, &run, out); goto done; }
    if (!JS_IsFunction(ctx, main)) {
        JS_FreeValue(ctx, main);
        char note[128];
        int n = snprintf(note, sizeof note, "main.js has no function %s", request->function);
        result = answer_of('E', note, n > 0 ? (size_t)n : 0, out);
        goto done;
    }
    JSValue am = JS_NewObjectProto(ctx, JS_NULL);
    JSValue list = JS_ParseJSON(ctx, data, request->args_length, "input");
    uint32_t argc = 0;
    int bad = JS_IsException(am) || JS_IsException(list) || !JS_IsArray(list) || install_calls(ctx, am, &run) < 0 || freeze_all(ctx, am) < 0;
    if (!bad) {
        JSValue count = JS_GetPropertyStr(ctx, list, "length");
        bad = JS_ToUint32(ctx, &argc, count) < 0 || argc > 8;
        JS_FreeValue(ctx, count);
    }
    if (bad) {
        JS_FreeValue(ctx, list);
        JS_FreeValue(ctx, am);
        JS_FreeValue(ctx, main);
        if (JS_HasException(ctx)) result = failure(ctx, &run, out);
        else result = answer_of('E', "bad arguments", 13, out);
        goto done;
    }
    JSValue args[9];
    int unread = 0;
    for (uint32_t i = 0; i < argc; i++) {
        args[i] = JS_GetPropertyUint32(ctx, list, i);
        if (JS_IsException(args[i])) unread = 1;
    }
    args[argc] = am;
    JS_FreeValue(ctx, list);
    if (unread) {
        for (uint32_t i = 0; i <= argc; i++) JS_FreeValue(ctx, args[i]);
        JS_FreeValue(ctx, main);
        result = failure(ctx, &run, out);
        goto done;
    }
    restart_clock(&run);
    JSValue value = JS_Call(ctx, main, JS_UNDEFINED, (int)argc + 1, args);
    for (uint32_t i = 0; i <= argc; i++) JS_FreeValue(ctx, args[i]);
    JS_FreeValue(ctx, main);
    if (JS_IsException(value) || run.why != WHY_NONE) {
        JS_FreeValue(ctx, value);
        result = failure(ctx, &run, out);
        goto done;
    }
    JSValue json = JS_JSONStringify(ctx, value, JS_UNDEFINED, JS_UNDEFINED);
    JS_FreeValue(ctx, value);
    if (JS_IsException(json)) { result = failure(ctx, &run, out); goto done; }
    size_t length = 0;
    const char* text = JS_IsUndefined(json) ? NULL : JS_ToCStringLen(ctx, &length, json);
    if (text && length > MAX_MESSAGE) result = answer_of('E', "the result is too large", 23, out);
    else result = text ? answer_of('R', text, length, out) : answer_of('R', "null", 4, out);
    if (text) JS_FreeCString(ctx, text);
    JS_FreeValue(ctx, json);
done:
    if (ctx) JS_FreeContext(ctx);
    if (rt) JS_FreeRuntime(rt);
#ifdef AM_TOOL_LEAKS
    if (heap.head.next != &heap.head) {
        char note[64];
        int n = snprintf(note, sizeof note, "leaked %zu bytes", heap.used);
        free(result);
        result = answer_of('E', note, n > 0 ? (size_t)n : 0, out);
    }
#endif
    heap_release(&heap);
    free(bytecode);
    free(code);
    free(data);
    return result;
}
