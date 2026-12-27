#include <math.h>
#include <setjmp.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "quickjs.h"

static long live;
static void* t_malloc(size_t n) { void* p = malloc(n); if (p) live++; return p; }
static void* t_calloc(size_t a, size_t b) { void* p = calloc(a, b); if (p) live++; return p; }
static void* t_realloc(void* p, size_t n) { void* q = realloc(p, n); if (q && !p) live++; return q; }
static void t_free(void* p) { if (p) live--; free(p); }
#define malloc t_malloc
#define calloc t_calloc
#define realloc t_realloc
#define free t_free
#include "../shared/cpp/tool_wasm.c"
#undef malloc
#undef calloc
#undef realloc
#undef free

static int failures, checks;
#define CHECK(c, ...) do { checks++; if (!(c)) { failures++; printf("FAIL line %d: ", __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)

static const char* dir;
static int64_t fuel;
static int stop_flag, instances;
static char printed[4096];
static size_t nprinted;
static char err[256];
static WasmValue res[8];
static int nres;

static int t_stopped(void* o) { (void)o; return stop_flag; }
static void t_print(void* o, const char* t, size_t n) {
    (void)o;
    if (nprinted + n < sizeof printed) { memcpy(printed + nprinted, t, n); nprinted += n; printed[nprinted] = 0; }
}

static ToolWasmLimits lim(size_t max_memory) {
    ToolWasmLimits l;
    fuel = 1000000000;
    instances = 100;
    stop_flag = 0;
    nprinted = 0;
    printed[0] = 0;
    l.fuel = &fuel;
    l.max_memory = max_memory;
    l.instances_left = &instances;
    l.stopped = t_stopped;
    l.exchange = NULL;
    l.print = t_print;
    l.opaque = NULL;
    return l;
}

static uint8_t* read_file(const char* name, size_t* n) {
    char path[1024];
    FILE* f;
    uint8_t* b;
    long size;
    snprintf(path, sizeof path, "%s/%s", dir, name);
    f = fopen(path, "rb");
    if (!f) { printf("cannot open %s\n", path); exit(1); }
    fseek(f, 0, SEEK_END);
    size = ftell(f);
    fseek(f, 0, SEEK_SET);
    b = malloc((size_t)size + 1);
    *n = fread(b, 1, (size_t)size, f);
    fclose(f);
    return b;
}

static WasmValue vi32(int32_t v) { WasmValue w; w.type = WASM_I32; w.v.i32 = v; return w; }
static WasmValue vi64(int64_t v) { WasmValue w; w.type = WASM_I64; w.v.i64 = v; return w; }
static WasmValue vf32(float v) { WasmValue w; w.type = WASM_F32; w.v.f32 = v; return w; }
static WasmValue vf64(double v) { WasmValue w; w.type = WASM_F64; w.v.f64 = v; return w; }

static int run(WasmInstance* w, const char* name, int argc, ...) {
    WasmValue a[8];
    va_list ap;
    int i;
    va_start(ap, argc);
    for (i = 0; i < argc; i++) a[i] = va_arg(ap, WasmValue);
    va_end(ap);
    err[0] = 0;
    nres = 0;
    return wasm_call(w, name, a, argc, res, 8, &nres, err, sizeof err);
}

#define RUN_I32(w, name, want, ...) do { int rc_ = run(w, name, __VA_ARGS__); CHECK(rc_ == 0 && nres == 1 && res[0].v.i32 == (int32_t)(want), "%s: rc %d %s got %d want %d", name, rc_, err, res[0].v.i32, (int32_t)(want)); } while (0)
#define RUN_TRAP(w, name, msg, ...) do { int rc_ = run(w, name, __VA_ARGS__); CHECK(rc_ != 0 && strcmp(err, msg) == 0, "%s: expected '%s' got rc %d '%s'", name, msg, rc_, err); } while (0)

typedef struct { uint8_t b[8192]; size_t n; } Buf;
static void b1(Buf* b, uint8_t x) { if (b->n < sizeof b->b) b->b[b->n++] = x; }
static void bs(Buf* b, const void* p, size_t n) { size_t i; for (i = 0; i < n; i++) b1(b, ((const uint8_t*)p)[i]); }
static void bu(Buf* b, uint64_t v) { do { uint8_t x = v & 0x7F; v >>= 7; if (v) x |= 0x80; b1(b, x); } while (v); }
static void bsec(Buf* m, uint8_t id, const Buf* s) { b1(m, id); bu(m, s->n); bs(m, s->b, s->n); }
static uint8_t vt(char c) { return c == 'i' ? 0x7F : c == 'I' ? 0x7E : c == 'f' ? 0x7D : 0x7C; }
static void btype(Buf* s, const char* sig) {
    const char* colon = strchr(sig, ':');
    const char* p;
    b1(s, 0x60);
    bu(s, (uint64_t)(colon - sig));
    for (p = sig; p < colon; p++) b1(s, vt(*p));
    bu(s, strlen(colon + 1));
    for (p = colon + 1; *p; p++) b1(s, vt(*p));
}

typedef struct { const char* name; int type; const char* locals; const uint8_t* code; size_t n; } FnSpec;
typedef struct {
    const char* types[8];
    int ntypes;
    FnSpec fn[12];
    int nfn;
    int mem, pages, start, start_fn, dcount, dcount_n, table, table_n, nimport_funcs;
    const uint8_t *imports, *globals, *elem, *data;
    size_t nimports, nglobals, nelem, ndata;
} Spec;

static Buf build(const Spec* s) {
    static const uint8_t magic[8] = { 0, 'a', 's', 'm', 1, 0, 0, 0 };
    Buf m, sec;
    int i;
    m.n = 0;
    bs(&m, magic, 8);
    sec.n = 0;
    bu(&sec, (uint64_t)s->ntypes);
    for (i = 0; i < s->ntypes; i++) btype(&sec, s->types[i]);
    bsec(&m, 1, &sec);
    if (s->imports) { sec.n = 0; bs(&sec, s->imports, s->nimports); bsec(&m, 2, &sec); }
    sec.n = 0;
    bu(&sec, (uint64_t)s->nfn);
    for (i = 0; i < s->nfn; i++) bu(&sec, (uint64_t)s->fn[i].type);
    bsec(&m, 3, &sec);
    if (s->table) { sec.n = 0; bu(&sec, 1); b1(&sec, 0x70); b1(&sec, 0); bu(&sec, (uint64_t)s->table_n); bsec(&m, 4, &sec); }
    if (s->mem) { sec.n = 0; bu(&sec, 1); b1(&sec, 0); bu(&sec, (uint64_t)s->pages); bsec(&m, 5, &sec); }
    if (s->globals) { sec.n = 0; bs(&sec, s->globals, s->nglobals); bsec(&m, 6, &sec); }
    sec.n = 0;
    bu(&sec, (uint64_t)(s->nfn + (s->mem ? 1 : 0)));
    for (i = 0; i < s->nfn; i++) {
        bu(&sec, strlen(s->fn[i].name));
        bs(&sec, s->fn[i].name, strlen(s->fn[i].name));
        b1(&sec, 0);
        bu(&sec, (uint64_t)(s->nimport_funcs + i));
    }
    if (s->mem) { bu(&sec, 6); bs(&sec, "memory", 6); b1(&sec, 2); bu(&sec, 0); }
    bsec(&m, 7, &sec);
    if (s->start) { sec.n = 0; bu(&sec, (uint64_t)s->start_fn); bsec(&m, 8, &sec); }
    if (s->elem) { sec.n = 0; bs(&sec, s->elem, s->nelem); bsec(&m, 9, &sec); }
    if (s->dcount) { sec.n = 0; bu(&sec, (uint64_t)s->dcount_n); bsec(&m, 12, &sec); }
    sec.n = 0;
    bu(&sec, (uint64_t)s->nfn);
    for (i = 0; i < s->nfn; i++) {
        Buf body;
        const char* l;
        body.n = 0;
        bu(&body, strlen(s->fn[i].locals));
        for (l = s->fn[i].locals; *l; l++) { bu(&body, 1); b1(&body, vt(*l)); }
        bs(&body, s->fn[i].code, s->fn[i].n);
        b1(&body, 0x0B);
        bu(&sec, body.n);
        bs(&sec, body.b, body.n);
    }
    bsec(&m, 10, &sec);
    if (s->data) { sec.n = 0; bs(&sec, s->data, s->ndata); bsec(&m, 11, &sec); }
    return m;
}

static Buf one(const char* sig, const char* locals, const uint8_t* code, size_t n, int mem) {
    Spec s;
    memset(&s, 0, sizeof s);
    s.types[0] = sig;
    s.ntypes = 1;
    s.fn[0].name = "f";
    s.fn[0].locals = locals;
    s.fn[0].code = code;
    s.fn[0].n = n;
    s.nfn = 1;
    s.mem = mem;
    s.pages = 1;
    return build(&s);
}

static WasmInstance* inst(const Buf* b, size_t max_memory) {
    ToolWasmLimits l = lim(max_memory);
    WasmInstance* w = wasm_instantiate(b->b, b->n, &l, err, sizeof err);
    CHECK(w != NULL, "instantiate: %s", err);
    return w;
}

static const char* load_error(const Buf* b, size_t max_memory) {
    ToolWasmLimits l = lim(max_memory);
    WasmInstance* w = wasm_instantiate(b->b, b->n, &l, err, sizeof err);
    if (w) { wasm_free(w); return "(no error)"; }
    return err;
}

static uint64_t fb(float x) { uint32_t u; memcpy(&u, &x, 4); return u; }
static uint64_t db(double x) { uint64_t u; memcpy(&u, &x, 8); return u; }
#define I(x) ((uint64_t)(uint32_t)(int32_t)(x))
#define L(x) ((uint64_t)(int64_t)(x))

static WasmValue from_bits(char t, uint64_t bits) {
    WasmValue w;
    w.type = vt(t);
    switch (t) {
    case 'i': w.v.i32 = (int32_t)(uint32_t)bits; break;
    case 'I': w.v.i64 = (int64_t)bits; break;
    case 'f': { uint32_t u = (uint32_t)bits; memcpy(&w.v.f32, &u, 4); break; }
    default: memcpy(&w.v.f64, &bits, 8); break;
    }
    return w;
}

static uint64_t to_bits(const WasmValue* w) {
    switch (w->type) {
    case WASM_I32: return (uint32_t)w->v.i32;
    case WASM_I64: return (uint64_t)w->v.i64;
    case WASM_F32: return fb(w->v.f32);
    default: return db(w->v.f64);
    }
}

static int is_nan_bits(char t, uint64_t b) {
    if (t == 'f') return (b & 0x7F800000u) == 0x7F800000u && (b & 0x7FFFFFu);
    if (t == 'd') return (b & 0x7FF0000000000000ull) == 0x7FF0000000000000ull && (b & 0xFFFFFFFFFFFFFull);
    return 0;
}

static void optest(int line, const uint8_t* opc, size_t opn, const char* sig, uint64_t a, uint64_t b, uint64_t r, const char* trap) {
    uint8_t code[16];
    size_t n = 0, i, np = (size_t)(strchr(sig, ':') - sig);
    char rt = strchr(sig, ':')[1];
    WasmValue args[2];
    WasmInstance* w;
    Buf m;
    int rc;
    for (i = 0; i < np; i++) { code[n++] = 0x20; code[n++] = (uint8_t)i; }
    memcpy(code + n, opc, opn);
    n += opn;
    m = one(sig, "", code, n, 0);
    w = inst(&m, 1 << 20);
    if (!w) return;
    if (np > 0) args[0] = from_bits(sig[0], a);
    if (np > 1) args[1] = from_bits(sig[1], b);
    rc = wasm_call(w, "f", args, (int)np, res, 8, &nres, err, sizeof err);
    checks++;
    if (trap) {
        if (rc == 0 || strcmp(err, trap) != 0) { failures++; printf("FAIL line %d: op 0x%02x expected trap '%s' got rc %d '%s'\n", line, opc[opn - 1], trap, rc, err); }
    } else if (rc != 0) {
        failures++;
        printf("FAIL line %d: op 0x%02x trapped '%s'\n", line, opc[opn - 1], err);
    } else {
        uint64_t got = to_bits(&res[0]);
        int ok = is_nan_bits(rt, r) && (r == 0x7FC00000u || r == 0x7FF8000000000000ull) ? is_nan_bits(rt, got) : got == r;
        if (!ok) { failures++; printf("FAIL line %d: op 0x%02x got 0x%llx want 0x%llx\n", line, opc[opn - 1], (unsigned long long)got, (unsigned long long)r); }
    }
    wasm_free(w);
}

#define OP(op, sig, a, b, r) do { uint8_t o_[] = { op }; optest(__LINE__, o_, 1, sig, a, b, r, NULL); } while (0)
#define OPT(op, sig, a, b, msg) do { uint8_t o_[] = { op }; optest(__LINE__, o_, 1, sig, a, b, 0, msg); } while (0)
#define SAT(sub, sig, a, r) do { uint8_t o_[] = { 0xFC, sub }; optest(__LINE__, o_, 2, sig, a, 0, r, NULL); } while (0)
#define NAN32 0x7FC00000u
#define NAN64 0x7FF8000000000000ull
#define DIV0 "integer divide by zero"
#define OVF "integer overflow"
#define CONV "invalid conversion to integer"

static void test_ops(void) {
    OP(0x6A, "ii:i", I(0x7FFFFFFF), I(1), I(0x80000000));
    OP(0x6B, "ii:i", I(0), I(1), I(-1));
    OP(0x6C, "ii:i", I(0x10000), I(0x10000), I(0));
    OP(0x6C, "ii:i", I(-3), I(7), I(-21));
    OP(0x6D, "ii:i", I(7), I(-2), I(-3));
    OP(0x6D, "ii:i", I(INT32_MIN), I(2), I(-0x40000000));
    OPT(0x6D, "ii:i", I(INT32_MIN), I(-1), OVF);
    OPT(0x6D, "ii:i", I(1), I(0), DIV0);
    OP(0x6E, "ii:i", I(-1), I(2), I(0x7FFFFFFF));
    OPT(0x6E, "ii:i", I(1), I(0), DIV0);
    OP(0x6F, "ii:i", I(-7), I(2), I(-1));
    OP(0x6F, "ii:i", I(INT32_MIN), I(-1), I(0));
    OPT(0x6F, "ii:i", I(1), I(0), DIV0);
    OP(0x70, "ii:i", I(-1), I(3), I(0));
    OP(0x70, "ii:i", I(-2), I(3), I(2));
    OPT(0x70, "ii:i", I(5), I(0), DIV0);
    OP(0x71, "ii:i", I(0xF0F0), I(0xFF00), I(0xF000));
    OP(0x72, "ii:i", I(0xF0F0), I(0x0F00), I(0xFFF0));
    OP(0x73, "ii:i", I(-1), I(0x0F), I(0xFFFFFFF0));
    OP(0x74, "ii:i", I(1), I(33), I(2));
    OP(0x74, "ii:i", I(1), I(31), I(0x80000000));
    OP(0x75, "ii:i", I(-8), I(1), I(-4));
    OP(0x75, "ii:i", I(0x80000000), I(31), I(-1));
    OP(0x75, "ii:i", I(-1), I(32), I(-1));
    OP(0x75, "ii:i", I(0x40000000), I(30), I(1));
    OP(0x76, "ii:i", I(-8), I(1), I(0x7FFFFFFC));
    OP(0x76, "ii:i", I(0x12345678), I(32), I(0x12345678));
    OP(0x77, "ii:i", I(0x80000001), I(1), I(3));
    OP(0x77, "ii:i", I(0x12345678), I(36), I(0x23456781));
    OP(0x77, "ii:i", I(0x12345678), I(0), I(0x12345678));
    OP(0x78, "ii:i", I(1), I(1), I(0x80000000));
    OP(0x78, "ii:i", I(0x12345678), I(4), I(0x81234567));
    OP(0x67, "i:i", I(0), 0, I(32));
    OP(0x67, "i:i", I(1), 0, I(31));
    OP(0x67, "i:i", I(0x80000000), 0, I(0));
    OP(0x68, "i:i", I(0), 0, I(32));
    OP(0x68, "i:i", I(0x80000000), 0, I(31));
    OP(0x68, "i:i", I(8), 0, I(3));
    OP(0x69, "i:i", I(-1), 0, I(32));
    OP(0x69, "i:i", I(0), 0, I(0));
    OP(0x69, "i:i", I(0x55), 0, I(4));
    OP(0x45, "i:i", I(0), 0, I(1));
    OP(0x45, "i:i", I(5), 0, I(0));
    OP(0x46, "ii:i", I(3), I(3), I(1));
    OP(0x47, "ii:i", I(3), I(4), I(1));
    OP(0x48, "ii:i", I(-1), I(1), I(1));
    OP(0x49, "ii:i", I(-1), I(1), I(0));
    OP(0x4A, "ii:i", I(1), I(-1), I(1));
    OP(0x4B, "ii:i", I(1), I(-1), I(0));
    OP(0x4C, "ii:i", I(2), I(2), I(1));
    OP(0x4D, "ii:i", I(-1), I(0), I(0));
    OP(0x4E, "ii:i", I(-2), I(-1), I(0));
    OP(0x4F, "ii:i", I(-1), I(0), I(1));
    OP(0xC0, "i:i", I(0x80), 0, I(-128));
    OP(0xC0, "i:i", I(0x7F), 0, I(127));
    OP(0xC0, "i:i", I(0x1FF), 0, I(-1));
    OP(0xC1, "i:i", I(0x8000), 0, I(-32768));
    OP(0xC1, "i:i", I(0x17FFF), 0, I(32767));

    OP(0x7C, "II:I", L(INT64_MAX), L(1), L(INT64_MIN));
    OP(0x7D, "II:I", L(0), L(1), L(-1));
    OP(0x7E, "II:I", L(0x100000000), L(0x100000000), L(0));
    OP(0x7E, "II:I", L(-3), L(7), L(-21));
    OP(0x7F, "II:I", L(-7), L(2), L(-3));
    OPT(0x7F, "II:I", L(INT64_MIN), L(-1), OVF);
    OPT(0x7F, "II:I", L(1), L(0), DIV0);
    OP(0x80, "II:I", L(-1), L(2), L(INT64_MAX));
    OPT(0x80, "II:I", L(1), L(0), DIV0);
    OP(0x81, "II:I", L(INT64_MIN), L(-1), L(0));
    OP(0x81, "II:I", L(-7), L(2), L(-1));
    OPT(0x81, "II:I", L(1), L(0), DIV0);
    OP(0x82, "II:I", L(-1), L(10), L(5));
    OPT(0x82, "II:I", L(1), L(0), DIV0);
    OP(0x83, "II:I", L(0xFF00FF00FF), L(0xFFFF), L(0xFF));
    OP(0x84, "II:I", L(0xF000000000), L(0xF), L(0xF00000000F));
    OP(0x85, "II:I", L(-1), L(1), L(-2));
    OP(0x86, "II:I", L(1), L(65), L(2));
    OP(0x86, "II:I", L(1), L(63), L(INT64_MIN));
    OP(0x87, "II:I", L(INT64_MIN), L(63), L(-1));
    OP(0x87, "II:I", L(-16), L(2), L(-4));
    OP(0x88, "II:I", L(INT64_MIN), L(63), L(1));
    OP(0x88, "II:I", L(-1), L(64), L(-1));
    OP(0x89, "II:I", (uint64_t)0x8000000000000001ull, L(1), L(3));
    OP(0x89, "II:I", L(0x0123456789ABCDEF), L(68), (uint64_t)0x123456789ABCDEF0ull);
    OP(0x8A, "II:I", L(1), L(1), (uint64_t)0x8000000000000000ull);
    OP(0x8A, "II:I", L(0x0123456789ABCDEF), L(4), (uint64_t)0xF0123456789ABCDEull);
    OP(0x79, "I:I", L(0), 0, L(64));
    OP(0x79, "I:I", L(1), 0, L(63));
    OP(0x7A, "I:I", L(0), 0, L(64));
    OP(0x7A, "I:I", L(INT64_MIN), 0, L(63));
    OP(0x7B, "I:I", L(-1), 0, L(64));
    OP(0x7B, "I:I", L(0x0101010101), 0, L(5));
    OP(0x50, "I:i", L(0), 0, I(1));
    OP(0x50, "I:i", L(0x100000000), 0, I(0));
    OP(0x51, "II:i", L(0x100000001), L(1), I(0));
    OP(0x52, "II:i", L(5), L(6), I(1));
    OP(0x53, "II:i", L(-1), L(1), I(1));
    OP(0x54, "II:i", L(-1), L(1), I(0));
    OP(0x55, "II:i", L(1), L(-1), I(1));
    OP(0x56, "II:i", L(1), L(-1), I(0));
    OP(0x57, "II:i", L(-5), L(-5), I(1));
    OP(0x58, "II:i", L(-1), L(0), I(0));
    OP(0x59, "II:i", L(-2), L(-1), I(0));
    OP(0x5A, "II:i", L(-1), L(0), I(1));
    OP(0xC2, "I:I", L(0x80), 0, L(-128));
    OP(0xC3, "I:I", L(0x8000), 0, L(-32768));
    OP(0xC4, "I:I", L(0x80000000), 0, L(-2147483647 - 1));
    OP(0xC4, "I:I", L(0x17FFFFFFF), 0, L(0x7FFFFFFF));
    OP(0xA7, "I:i", L(0x100000005), 0, I(5));
    OP(0xAC, "i:I", I(-1), 0, L(-1));
    OP(0xAD, "i:I", I(-1), 0, L(0xFFFFFFFF));

    OP(0x92, "ff:f", fb(1.5f), fb(2.25f), fb(3.75f));
    OP(0x93, "ff:f", fb(1.0f), fb(0.25f), fb(0.75f));
    OP(0x94, "ff:f", fb(1.5f), fb(-2.0f), fb(-3.0f));
    OP(0x95, "ff:f", fb(1.0f), fb(0.0f), fb(INFINITY));
    OP(0x95, "ff:f", fb(0.0f), fb(0.0f), NAN32);
    OP(0x96, "ff:f", fb(-0.0f), fb(0.0f), fb(-0.0f));
    OP(0x96, "ff:f", fb(0.0f), fb(-0.0f), fb(-0.0f));
    OP(0x96, "ff:f", NAN32, fb(1.0f), NAN32);
    OP(0x96, "ff:f", fb(1.0f), NAN32, NAN32);
    OP(0x96, "ff:f", fb(1.0f), fb(2.0f), fb(1.0f));
    OP(0x97, "ff:f", fb(-0.0f), fb(0.0f), fb(0.0f));
    OP(0x97, "ff:f", fb(0.0f), fb(-0.0f), fb(0.0f));
    OP(0x97, "ff:f", fb(1.0f), NAN32, NAN32);
    OP(0x97, "ff:f", fb(-1.0f), fb(-2.0f), fb(-1.0f));
    OP(0x98, "ff:f", fb(1.0f), fb(-0.0f), fb(-1.0f));
    OP(0x98, "ff:f", fb(-2.0f), fb(3.0f), fb(2.0f));
    OP(0x8B, "f:f", fb(-0.0f), 0, fb(0.0f));
    OP(0x8B, "f:f", 0xFFC00001u, 0, 0x7FC00001u);
    OP(0x8C, "f:f", fb(1.0f), 0, fb(-1.0f));
    OP(0x8C, "f:f", 0x7FC00001u, 0, 0xFFC00001u);
    OP(0x8D, "f:f", fb(1.5f), 0, fb(2.0f));
    OP(0x8D, "f:f", fb(-0.5f), 0, fb(-0.0f));
    OP(0x8E, "f:f", fb(-1.5f), 0, fb(-2.0f));
    OP(0x8F, "f:f", fb(-1.7f), 0, fb(-1.0f));
    OP(0x90, "f:f", fb(2.5f), 0, fb(2.0f));
    OP(0x90, "f:f", fb(3.5f), 0, fb(4.0f));
    OP(0x90, "f:f", fb(-0.5f), 0, fb(-0.0f));
    OP(0x90, "f:f", fb(0.5f), 0, fb(0.0f));
    OP(0x91, "f:f", fb(4.0f), 0, fb(2.0f));
    OP(0x91, "f:f", fb(-1.0f), 0, NAN32);
    OP(0x5B, "ff:i", NAN32, NAN32, I(0));
    OP(0x5C, "ff:i", NAN32, NAN32, I(1));
    OP(0x5D, "ff:i", fb(1.0f), fb(2.0f), I(1));
    OP(0x5E, "ff:i", fb(1.0f), fb(2.0f), I(0));
    OP(0x5F, "ff:i", fb(-0.0f), fb(0.0f), I(1));
    OP(0x60, "ff:i", NAN32, fb(1.0f), I(0));

    OP(0xA0, "dd:d", db(0.1), db(0.2), db(0.1 + 0.2));
    OP(0xA1, "dd:d", db(1.0), db(0.25), db(0.75));
    OP(0xA2, "dd:d", db(3.0), db(-0.5), db(-1.5));
    OP(0xA3, "dd:d", db(-1.0), db(0.0), db(-INFINITY));
    OP(0xA4, "dd:d", db(-0.0), db(0.0), db(-0.0));
    OP(0xA4, "dd:d", db(0.0), db(-0.0), db(-0.0));
    OP(0xA4, "dd:d", NAN64, db(1.0), NAN64);
    OP(0xA5, "dd:d", db(-0.0), db(0.0), db(0.0));
    OP(0xA5, "dd:d", db(2.0), NAN64, NAN64);
    OP(0xA6, "dd:d", db(1.0), db(-0.0), db(-1.0));
    OP(0x99, "d:d", 0xFFF8000000000001ull, 0, 0x7FF8000000000001ull);
    OP(0x9A, "d:d", 0x7FF8000000000001ull, 0, 0xFFF8000000000001ull);
    OP(0x9B, "d:d", db(-0.5), 0, db(-0.0));
    OP(0x9C, "d:d", db(-0.5), 0, db(-1.0));
    OP(0x9D, "d:d", db(2.9), 0, db(2.0));
    OP(0x9E, "d:d", db(2.5), 0, db(2.0));
    OP(0x9E, "d:d", db(-3.5), 0, db(-4.0));
    OP(0x9E, "d:d", db(4503599627370497.0), 0, db(4503599627370497.0));
    OP(0x9F, "d:d", db(2.0), 0, db(sqrt(2.0)));
    OP(0x61, "dd:i", NAN64, NAN64, I(0));
    OP(0x62, "dd:i", NAN64, db(1.0), I(1));
    OP(0x63, "dd:i", db(-1.0), db(1.0), I(1));
    OP(0x64, "dd:i", db(1.0), NAN64, I(0));
    OP(0x65, "dd:i", db(1.0), db(1.0), I(1));
    OP(0x66, "dd:i", db(0.0), db(-0.0), I(1));

    OPT(0xA8, "f:i", NAN32, 0, CONV);
    OPT(0xA8, "f:i", fb(3e9f), 0, OVF);
    OPT(0xA8, "f:i", fb(2147483648.0f), 0, OVF);
    OP(0xA8, "f:i", fb(-2147483648.0f), 0, I(INT32_MIN));
    OP(0xA8, "f:i", fb(-1.9f), 0, I(-1));
    OP(0xA9, "f:i", fb(-0.9f), 0, I(0));
    OPT(0xA9, "f:i", fb(-1.0f), 0, OVF);
    OP(0xA9, "f:i", fb(4294967040.0f), 0, I(0xFFFFFF00));
    OPT(0xA9, "f:i", fb(4294967296.0f), 0, OVF);
    OP(0xAA, "d:i", db(-2147483648.9), 0, I(INT32_MIN));
    OPT(0xAA, "d:i", db(-2147483649.0), 0, OVF);
    OP(0xAA, "d:i", db(2147483647.9), 0, I(INT32_MAX));
    OPT(0xAA, "d:i", NAN64, 0, CONV);
    OP(0xAB, "d:i", db(4294967295.9), 0, I(-1));
    OPT(0xAB, "d:i", db(4294967296.0), 0, OVF);
    OP(0xAE, "f:I", fb(-9223372036854775808.0f), 0, L(INT64_MIN));
    OPT(0xAE, "f:I", fb(9223372036854775808.0f), 0, OVF);
    OP(0xAF, "f:I", fb(18446742974197923840.0f), 0, (uint64_t)18446742974197923840ull);
    OPT(0xAF, "f:I", fb(18446744073709551616.0f), 0, OVF);
    OP(0xB0, "d:I", db(-9223372036854775808.0), 0, L(INT64_MIN));
    OPT(0xB0, "d:I", db(9223372036854775808.0), 0, OVF);
    OPT(0xB0, "d:I", NAN64, 0, CONV);
    OP(0xB1, "d:I", db(18446744073709549568.0), 0, (uint64_t)18446744073709549568ull);
    OPT(0xB1, "d:I", db(-1.0), 0, OVF);
    OP(0xB2, "i:f", I(-1), 0, fb(-1.0f));
    OP(0xB2, "i:f", I(16777217), 0, fb(16777216.0f));
    OP(0xB3, "i:f", I(-1), 0, fb(4294967296.0f));
    OP(0xB4, "I:f", L(INT64_MIN), 0, fb(-9223372036854775808.0f));
    OP(0xB5, "I:f", (uint64_t)UINT64_MAX, 0, fb(18446744073709551616.0f));
    OP(0xB6, "d:f", db(1e300), 0, fb(INFINITY));
    OP(0xB6, "d:f", db(0.1), 0, fb(0.1f));
    OP(0xB7, "i:d", I(-1), 0, db(-1.0));
    OP(0xB8, "i:d", I(-1), 0, db(4294967295.0));
    OP(0xB9, "I:d", L(INT64_MIN), 0, db(-9223372036854775808.0));
    OP(0xBA, "I:d", (uint64_t)UINT64_MAX, 0, db(18446744073709551616.0));
    OP(0xBB, "f:d", fb(0.1f), 0, db((double)0.1f));
    OP(0xBC, "f:i", fb(1.0f), 0, I(0x3F800000));
    OP(0xBD, "d:I", db(1.0), 0, L(0x3FF0000000000000));
    OP(0xBE, "i:f", I(0x3F800000), 0, fb(1.0f));
    OP(0xBF, "I:d", L(0x4000000000000000), 0, db(2.0));
    SAT(0, "f:i", NAN32, I(0));
    SAT(0, "f:i", fb(3e9f), I(INT32_MAX));
    SAT(0, "f:i", fb(-3e9f), I(INT32_MIN));
    SAT(0, "f:i", fb(-1.5f), I(-1));
    SAT(1, "f:i", fb(-5.0f), I(0));
    SAT(1, "f:i", fb(5e9f), I(-1));
    SAT(2, "d:i", db(1e100), I(INT32_MAX));
    SAT(3, "d:i", db(-1e100), I(0));
    SAT(3, "d:i", db(3000000000.5), I(0xB2D05E00));
    SAT(4, "f:I", fb(1e30f), L(INT64_MAX));
    SAT(4, "f:I", NAN32, L(0));
    SAT(5, "f:I", fb(-1.0f), L(0));
    SAT(5, "f:I", fb(1e30f), (uint64_t)UINT64_MAX);
    SAT(6, "d:I", db(-1e300), L(INT64_MIN));
    SAT(7, "d:I", db(1e300), (uint64_t)UINT64_MAX);
    SAT(7, "d:I", NAN64, L(0));
}

static int32_t ref_deep(int n) { uint32_t r = 0; int i; for (i = 1; i <= n; i++) r = r * 3 + (uint32_t)i; return (int32_t)r; }
static uint32_t ref_hash(int n) { uint32_t h = 2166136261u; int i; for (i = 0; i < n; i++) { h ^= (uint32_t)i; h *= 16777619u; } return h; }

static void test_basic(void) {
    size_t n;
    uint8_t* b = read_file("basic.wasm", &n);
    ToolWasmLimits l = lim(4 << 20);
    WasmInstance* w = wasm_instantiate(b, n, &l, err, sizeof err);
    uint32_t msize, buf, bad, idx;
    uint8_t* mem;
    double d;
    CHECK(w != NULL, "basic: %s", err);
    free(b);
    if (!w) return;
    RUN_I32(w, "fib", 6765, 1, vi32(20));
    RUN_I32(w, "fib", 75025, 1, vi32(25));
    RUN_I32(w, "hash_loop", ref_hash(1000), 1, vi32(1000));
    RUN_I32(w, "deep", ref_deep(10), 1, vi32(10));
    RUN_I32(w, "deep", ref_deep(900), 1, vi32(900));
    RUN_TRAP(w, "deep", "call stack exhausted", 1, vi32(100000));
    RUN_I32(w, "fib", 55, 1, vi32(10));
    RUN_I32(w, "bump", 8, 0);
    RUN_I32(w, "bump", 9, 0);
    RUN_I32(w, "stack_use", 9, 1, vi32(3));
    CHECK(run(w, "hello", 0) == 0 && nres == 0 && strcmp(printed, "hello from wasm") == 0, "hello: %s '%s'", err, printed);
    CHECK(run(w, "buffer", 0) == 0 && nres == 1, "buffer %s", err);
    buf = (uint32_t)res[0].v.i32;
    mem = wasm_memory(w, &msize);
    CHECK(mem != NULL && msize == 2 * 65536, "memory size %u", msize);
    if (!mem) { wasm_free(w); return; }
    memset(mem + buf, 'x', 1024);
    nprinted = 0;
    CHECK(run(w, "print_at", 2, vi32((int32_t)buf), vi32(1024)) == 0 && nprinted == 1000, "print limit %zu", nprinted);
    RUN_TRAP(w, "print_at", "out of bounds memory access", 2, vi32(-16), vi32(100));
    RUN_TRAP(w, "print_at", "out of bounds memory access", 2, vi32((int32_t)msize - 1), vi32(2));
    CHECK(run(w, "st_i32", 2, vi32((int32_t)buf), vi32((int32_t)0x80FF7F01)) == 0, "st_i32 %s", err);
    RUN_I32(w, "ld_i32", 0x80FF7F01, 1, vi32((int32_t)buf));
    RUN_I32(w, "ld_i32_8s", 1, 1, vi32((int32_t)buf));
    RUN_I32(w, "ld_i32_8s", -1, 1, vi32((int32_t)buf + 2));
    RUN_I32(w, "ld_i32_8u", 255, 1, vi32((int32_t)buf + 2));
    RUN_I32(w, "ld_i32_16s", 0x7F01, 1, vi32((int32_t)buf));
    RUN_I32(w, "ld_i32_16s", (int16_t)0x80FF, 1, vi32((int32_t)buf + 2));
    RUN_I32(w, "ld_i32_16u", 0x80FF, 1, vi32((int32_t)buf + 2));
    CHECK(run(w, "ld_i64_8s", 1, vi32((int32_t)buf + 3)) == 0 && res[0].v.i64 == -128, "ld_i64_8s");
    CHECK(run(w, "ld_i64_8u", 1, vi32((int32_t)buf + 3)) == 0 && res[0].v.i64 == 128, "ld_i64_8u");
    CHECK(run(w, "ld_i64_16s", 1, vi32((int32_t)buf + 2)) == 0 && res[0].v.i64 == (int16_t)0x80FF, "ld_i64_16s");
    CHECK(run(w, "ld_i64_16u", 1, vi32((int32_t)buf + 2)) == 0 && res[0].v.i64 == 0x80FF, "ld_i64_16u");
    CHECK(run(w, "ld_i64_32s", 1, vi32((int32_t)buf)) == 0 && res[0].v.i64 == (int32_t)0x80FF7F01, "ld_i64_32s");
    CHECK(run(w, "ld_i64_32u", 1, vi32((int32_t)buf)) == 0 && res[0].v.i64 == 0x80FF7F01LL, "ld_i64_32u");
    CHECK(run(w, "st_i64", 2, vi32((int32_t)buf + 8), vi64((int64_t)0x8877665544332211ull)) == 0, "st_i64");
    CHECK(run(w, "ld_i64", 1, vi32((int32_t)buf + 8)) == 0 && (uint64_t)res[0].v.i64 == 0x8877665544332211ull, "ld_i64");
    CHECK(run(w, "st_i64_8", 2, vi32((int32_t)buf + 8), vi64(0x1FF)) == 0 && mem[buf + 8] == 0xFF && mem[buf + 9] == 0x22, "st_i64_8");
    CHECK(run(w, "st_i64_16", 2, vi32((int32_t)buf + 8), vi64(0x12345)) == 0 && mem[buf + 8] == 0x45 && mem[buf + 9] == 0x23 && mem[buf + 10] == 0x33, "st_i64_16");
    CHECK(run(w, "st_i64_32", 2, vi32((int32_t)buf + 8), vi64(0x1AABBCCDD)) == 0 && mem[buf + 11] == 0xAA && mem[buf + 12] == 0x55, "st_i64_32");
    CHECK(run(w, "st_i32_8", 2, vi32((int32_t)buf), vi32(0x1AB)) == 0 && mem[buf] == 0xAB && mem[buf + 1] == 0x7F, "st_i32_8");
    CHECK(run(w, "st_i32_16", 2, vi32((int32_t)buf), vi32(0x1ABCD)) == 0 && mem[buf] == 0xCD && mem[buf + 1] == 0xAB && mem[buf + 2] == 0xFF, "st_i32_16");
    CHECK(run(w, "st_f32", 2, vi32((int32_t)buf + 16), vf32(-1.25f)) == 0 && run(w, "ld_f32", 1, vi32((int32_t)buf + 16)) == 0 && res[0].v.f32 == -1.25f, "f32 memory");
    CHECK(run(w, "st_f64", 2, vi32((int32_t)buf + 24), vf64(3.5e100)) == 0 && run(w, "ld_f64", 1, vi32((int32_t)buf + 24)) == 0 && res[0].v.f64 == 3.5e100, "f64 memory");
    RUN_I32(w, "ld_i32", 0, 1, vi32((int32_t)msize - 4));
    RUN_TRAP(w, "ld_i32", "out of bounds memory access", 1, vi32((int32_t)msize - 3));
    RUN_TRAP(w, "ld_i32", "out of bounds memory access", 1, vi32(-1));
    RUN_TRAP(w, "ld_i64", "out of bounds memory access", 1, vi32((int32_t)msize - 7));
    RUN_TRAP(w, "ld_i32_8u", "out of bounds memory access", 1, vi32((int32_t)msize));
    RUN_TRAP(w, "st_f64", "out of bounds memory access", 2, vi32((int32_t)msize - 7), vf64(1));
    RUN_TRAP(w, "st_i32_16", "out of bounds memory access", 2, vi32((int32_t)msize - 1), vi32(1));
    RUN_TRAP(w, "st_i64_32", "out of bounds memory access", 2, vi32(-2), vi64(1));
    memcpy(mem + buf + 100, "abcdef", 6);
    CHECK(run(w, "copy", 3, vi32((int32_t)buf + 200), vi32((int32_t)buf + 100), vi32(6)) == 0 && memcmp(mem + buf + 200, "abcdef", 6) == 0, "memory.copy");
    CHECK(run(w, "copy", 3, vi32((int32_t)buf + 101), vi32((int32_t)buf + 100), vi32(5)) == 0 && memcmp(mem + buf + 100, "aabcde", 6) == 0, "memory.copy overlap");
    CHECK(run(w, "fill", 3, vi32((int32_t)buf + 300), vi32(0x1AB), vi32(10)) == 0 && mem[buf + 300] == 0xAB && mem[buf + 309] == 0xAB && mem[buf + 310] == 'x', "memory.fill");
    RUN_TRAP(w, "copy", "out of bounds memory access", 3, vi32((int32_t)msize - 2), vi32(0), vi32(3));
    RUN_TRAP(w, "copy", "out of bounds memory access", 3, vi32(0), vi32(-1), vi32(2));
    RUN_TRAP(w, "fill", "out of bounds memory access", 3, vi32((int32_t)msize - 9), vi32(1), vi32(10));
    CHECK(run(w, "fill", 3, vi32((int32_t)msize), vi32(1), vi32(0)) == 0, "zero fill at end");
    RUN_I32(w, "apply", 6, 2, vi32(0), vi32(5));
    RUN_I32(w, "apply", 10, 2, vi32(1), vi32(5));
    RUN_I32(w, "apply", 25, 2, vi32(2), vi32(5));
    CHECK(run(w, "fn_index", 1, vi32(2)) == 0, "fn_index %s", err);
    idx = (uint32_t)res[0].v.i32;
    CHECK(idx > 0, "function index %u", idx);
    RUN_I32(w, "call_ptr", 49, 2, vi32((int32_t)idx), vi32(7));
    RUN_TRAP(w, "call_ptr", "uninitialized element", 2, vi32(0), vi32(1));
    RUN_TRAP(w, "call_ptr", "undefined element", 2, vi32(9999), vi32(1));
    RUN_TRAP(w, "call_ptr", "undefined element", 2, vi32(-1), vi32(1));
    RUN_TRAP(w, "call_bad_sig", "indirect call type mismatch", 1, vi32((int32_t)idx));
    RUN_I32(w, "sx8", -128, 1, vi32(0x80));
    RUN_I32(w, "sx16", -32768, 1, vi32(0x8000));
    RUN_I32(w, "f2i", 0, 1, vf32(NAN));
    RUN_I32(w, "f2i", INT32_MAX, 1, vf32(1e10f));
    RUN_I32(w, "f2i", -3, 1, vf32(-3.99f));
    RUN_I32(w, "d2u", 0, 1, vf64(-5.0));
    RUN_I32(w, "d2u", -1, 1, vf64(1e20));
    RUN_TRAP(w, "div_s", "integer divide by zero", 2, vi32(1), vi32(0));
    RUN_TRAP(w, "div_s", "integer overflow", 2, vi32(INT32_MIN), vi32(-1));
    CHECK(run(w, "div_u64", 2, vi64(10), vi64(3)) == 0 && res[0].v.i64 == 3, "div_u64");
    RUN_TRAP(w, "trap", "unreachable", 0);
    d = 0.5;
    CHECK(run(w, "m_sin", 1, vf64(d)) == 0 && res[0].v.f64 == sin(d), "sin");
    CHECK(run(w, "m_cos", 1, vf64(d)) == 0 && res[0].v.f64 == cos(d), "cos");
    CHECK(run(w, "m_tan", 1, vf64(d)) == 0 && res[0].v.f64 == tan(d), "tan");
    CHECK(run(w, "m_asin", 1, vf64(d)) == 0 && res[0].v.f64 == asin(d), "asin");
    CHECK(run(w, "m_acos", 1, vf64(d)) == 0 && res[0].v.f64 == acos(d), "acos");
    CHECK(run(w, "m_atan", 1, vf64(d)) == 0 && res[0].v.f64 == atan(d), "atan");
    CHECK(run(w, "m_atan2", 2, vf64(1), vf64(-2)) == 0 && res[0].v.f64 == atan2(1, -2), "atan2");
    CHECK(run(w, "m_exp", 1, vf64(d)) == 0 && res[0].v.f64 == exp(d), "exp");
    CHECK(run(w, "m_log", 1, vf64(3)) == 0 && res[0].v.f64 == log(3.0), "log");
    CHECK(run(w, "m_pow", 2, vf64(2), vf64(0.5)) == 0 && res[0].v.f64 == pow(2, 0.5), "pow");
    CHECK(run(w, "m_fmod", 2, vf64(7.5), vf64(2)) == 0 && res[0].v.f64 == 1.5, "fmod");
    CHECK(run(w, "m_sinf", 1, vf32(0.5f)) == 0 && res[0].v.f32 == sinf(0.5f), "sinf");
    CHECK(run(w, "m_cosf", 1, vf32(0.5f)) == 0 && res[0].v.f32 == cosf(0.5f), "cosf");
    CHECK(run(w, "m_tanf", 1, vf32(0.5f)) == 0 && res[0].v.f32 == tanf(0.5f), "tanf");
    CHECK(run(w, "m_atan2f", 2, vf32(1), vf32(2)) == 0 && res[0].v.f32 == atan2f(1, 2), "atan2f");
    CHECK(run(w, "m_expf", 1, vf32(0.5f)) == 0 && res[0].v.f32 == expf(0.5f), "expf");
    CHECK(run(w, "m_logf", 1, vf32(3)) == 0 && res[0].v.f32 == logf(3), "logf");
    CHECK(run(w, "m_powf", 2, vf32(2), vf32(10)) == 0 && res[0].v.f32 == 1024.0f, "powf");
    CHECK(run(w, "m_fmodf", 2, vf32(7.5f), vf32(2)) == 0 && res[0].v.f32 == 1.5f, "fmodf");
    RUN_TRAP(w, "fib", "wrong number of arguments", 0);
    RUN_TRAP(w, "fib", "wrong argument type", 1, vf64(1));
    RUN_TRAP(w, "nope", "unknown export: nope", 0);
    RUN_TRAP(w, "memory", "unknown export: memory", 0);
    fuel = 1000000;
    RUN_TRAP(w, "spin", "the tool ran too long", 0);
    CHECK(fuel <= 0, "fuel left %lld", (long long)fuel);
    RUN_TRAP(w, "fib", "the tool ran too long", 1, vi32(5));
    fuel = 1000000000;
    stop_flag = 1;
    RUN_TRAP(w, "spin", "stopped", 0);
    RUN_TRAP(w, "fib", "stopped", 1, vi32(3));
    stop_flag = 0;
    RUN_I32(w, "fib", 2, 1, vi32(3));
    fuel = 1000000000;
    RUN_I32(w, "pages", 2, 0);
    RUN_I32(w, "grow", 2, 1, vi32(10));
    RUN_I32(w, "pages", 12, 0);
    mem = wasm_memory(w, &msize);
    CHECK(msize == 12 * 65536, "grown size %u", msize);
    RUN_I32(w, "ld_i32", 0, 1, vi32((int32_t)msize - 4));
    RUN_I32(w, "grow", -1, 1, vi32(100));
    RUN_I32(w, "grow", 12, 1, vi32(52));
    RUN_I32(w, "grow", -1, 1, vi32(1));
    RUN_I32(w, "grow", 64, 1, vi32(0));
    RUN_I32(w, "grow", -1, 1, vi32(-1));
    mem = wasm_memory(w, &msize);
    CHECK(msize == 64 * 65536, "final size %u", msize);
    bad = msize - 4;
    CHECK(run(w, "st_i32", 2, vi32((int32_t)bad), vi32(77)) == 0, "store at end");
    RUN_I32(w, "ld_i32", 77, 1, vi32((int32_t)bad));
    RUN_I32(w, "fib", 6765, 1, vi32(20));
    wasm_free(w);
}

static void ref_init(float* parts, int n, float spacing) {
    int i;
    for (i = 0; i < n; i++) {
        float* p = parts + i * 4;
        p[0] = (float)(i % 32) * spacing;
        p[1] = (float)(i / 32) * spacing;
        p[2] = (float)((i * 7) % 13) - 6.0f;
        p[3] = 0.0f;
    }
}

static void ref_step(float* parts, int n, float dt, float gravity, float floor_y) {
    int i;
    for (i = 0; i < n; i++) {
        float* p = parts + i * 4;
        p[3] += gravity * dt;
        p[0] += p[2] * dt;
        p[1] += p[3] * dt;
        if (p[1] > floor_y) {
            p[1] = floor_y;
            p[3] = -p[3] * 0.6f;
            p[2] = p[2] * 0.9f;
        }
    }
}

static void test_particles(void) {
    static float want[1024 * 4];
    size_t n;
    uint8_t* b = read_file("particles.wasm", &n);
    ToolWasmLimits l = lim(16 << 20);
    WasmInstance* w = wasm_instantiate(b, n, &l, err, sizeof err);
    uint32_t msize, ptr;
    uint8_t* mem;
    int i, count = 1024;
    free(b);
    CHECK(w != NULL, "particles: %s", err);
    if (!w) return;
    CHECK(run(w, "particles", 0) == 0, "particles %s", err);
    ptr = (uint32_t)res[0].v.i32;
    CHECK(run(w, "init", 2, vi32(count), vf32(2.0f)) == 0, "init %s", err);
    ref_init(want, count, 2.0f);
    for (i = 0; i < 300; i++) {
        CHECK(run(w, "step", 4, vi32(count), vf32(1.0f / 60.0f), vf32(9.8f), vf32(100.0f)) == 0, "step %s", err);
        ref_step(want, count, 1.0f / 60.0f, 9.8f, 100.0f);
    }
    mem = wasm_memory(w, &msize);
    CHECK(mem && (uint64_t)ptr + sizeof want <= msize && memcmp(mem + ptr, want, sizeof want) == 0, "particle simulation differs from native");
    wasm_free(w);
}

static void test_multivalue(void) {
    size_t n;
    uint8_t* b = read_file("multivalue.wasm", &n);
    ToolWasmLimits l = lim(1 << 20);
    WasmInstance* w = wasm_instantiate(b, n, &l, err, sizeof err);
    free(b);
    CHECK(w != NULL, "multivalue: %s", err);
    if (!w) return;
    CHECK(run(w, "divmod", 2, vi32(17), vi32(5)) == 0 && nres == 2 && res[0].v.i32 == 3 && res[1].v.i32 == 2, "divmod %s %d", err, nres);
    CHECK(run(w, "mixed", 1, vf64(2.5)) == 0 && nres == 3 && res[0].type == WASM_F64 && res[0].v.f64 == 5.0 && res[1].type == WASM_F32 && res[1].v.f32 == 2.5f && res[2].type == WASM_I64 && res[2].v.i64 == 2, "mixed %s", err);
    RUN_I32(w, "packed", 3002, 2, vi32(17), vi32(5));
    CHECK(wasm_call(w, "divmod", (WasmValue[]){ vi32(1), vi32(1) }, 2, res, 1, &nres, err, sizeof err) != 0 && strcmp(err, "too many results") == 0, "too many results");
    wasm_free(w);
}

static void test_refused(void) {
    size_t n;
    uint8_t* b = read_file("badimport.wasm", &n);
    ToolWasmLimits l = lim(1 << 20);
    WasmInstance* w = wasm_instantiate(b, n, &l, err, sizeof err);
    CHECK(!w && strcmp(err, "unknown import: env.secret_syscall") == 0, "bad import: %s", err);
    free(b);
    b = read_file("simd.wasm", &n);
    w = wasm_instantiate(b, n, &l, err, sizeof err);
    CHECK(!w && strcmp(err, "SIMD is not supported") == 0, "simd: %s", err);
    free(b);
    instances = 0;
    b = read_file("particles.wasm", &n);
    w = wasm_instantiate(b, n, &l, err, sizeof err);
    CHECK(!w && strcmp(err, "too many WebAssembly modules") == 0, "instances: %s", err);
    free(b);
}

#define END 0x0B
#define LGET(i) 0x20, (i)
#define LSET(i) 0x21, (i)
#define LTEE(i) 0x22, (i)
#define GGET(i) 0x23, (i)
#define GSET(i) 0x24, (i)
#define I32C(v) 0x41, (v)
#define DROP 0x1A

static void test_handmade(void) {
    static const uint8_t c_start[] = { I32C(42), GSET(0) };
    static const uint8_t c_get[] = { GGET(0) };
    static const uint8_t c_get64[] = { GGET(1) };
    static const uint8_t c_getf[] = { GGET(2) };
    static const uint8_t c_getd[] = { GGET(3) };
    static const uint8_t c_inc[] = { GGET(0), I32C(1), 0x6A, GSET(0), GGET(0) };
    static const uint8_t globals[] = { 4, 0x7F, 1, 0x41, 5, END, 0x7E, 0, 0x42, 0x80, 0x80, 0x80, 0x80, 0x80, 0x20, END,
        0x7D, 0, 0x43, 0, 0, 0xC0, 0x3F, END, 0x7C, 0, 0x44, 0, 0, 0, 0, 0, 0, 0x04, 0x40, END };
    static const uint8_t c_init[] = { LGET(0), LGET(1), LGET(2), 0xFC, 8, 0, 0 };
    static const uint8_t c_drop[] = { 0xFC, 9, 0 };
    static const uint8_t c_load[] = { LGET(0), 0x2D, 0, 0 };
    static const uint8_t data[] = { 2, 1, 6, 'a', 'b', 'c', 'd', 'e', 'f', 0, 0x41, 20, END, 2, 'z', 'y' };
    static const uint8_t c_swap[] = { LGET(1), LGET(0) };
    static const uint8_t c_sub[] = { LGET(0), LGET(1), 0x02, 1, 0x6B, END };
    static const uint8_t c_sum[] = { I32C(0), LGET(0), 0x03, 1, LSET(1), LGET(1), 0x6A, LGET(1), I32C(1), 0x6B,
        LGET(1), I32C(1), 0x4A, 0x0D, 0, DROP, END };
    static const uint8_t c_brval[] = { 0x02, 0x7F, LGET(0), LGET(1), I32C(63), 0x0C, 0, END };
    static const uint8_t c_table[] = { 0x02, 0x7F, 0x02, 0x7F, 0x41, 0xE4, 0, I32C(7), LGET(0), 0x0E, 2, 0, 1, 0, END,
        I32C(1), 0x6A, END };
    static const uint8_t c_ifelse[] = { LGET(0), 0x04, 0x7F, I32C(10), 0x05, I32C(20), END };
    static const uint8_t c_ifparam[] = { I32C(5), LGET(0), 0x04, 2, I32C(1), 0x6A, 0x05, I32C(2), 0x6C, END };
    static const uint8_t c_ret[] = { I32C(1), I32C(2), I32C(3), 0x0F };
    static const uint8_t c_select[] = { LGET(0), LGET(1), LGET(2), 0x1B };
    static const uint8_t c_tselect[] = { LGET(0), LGET(1), LGET(2), 0x1C, 1, 0x7F };
    static const uint8_t c_unr[] = { 0x00 };
    static const uint8_t c_loop[] = { 0x03, 0x40, 0x0C, 0, END };
    static const uint8_t c_recurse[] = { 0x10, 0 };
    static const uint8_t c_ifnoelse[] = { LGET(0), 0x04, 0x40, I32C(3), LSET(1), END, LGET(1) };
    static const uint8_t c_brtail[] = { 0x02, 0x40, 0x02, 0x40, LGET(0), 0x0D, 1, I32C(9), LSET(1), END, I32C(4), LSET(1), END, LGET(1) };
    static const uint8_t c_tee[] = { LGET(0), LTEE(1), LGET(1), 0x6C };
    static const uint8_t c_deadcode[] = { 0x02, 0x7F, I32C(1), 0x0C, 0, 0x6A, 0x6A, DROP, 0x00, 0x45, END };
    Spec s;
    Buf m;
    WasmInstance* w;

    memset(&s, 0, sizeof s);
    s.types[0] = ":";
    s.types[1] = ":i";
    s.types[2] = ":I";
    s.types[3] = ":f";
    s.types[4] = ":d";
    s.ntypes = 5;
    s.fn[0] = (FnSpec){ "start", 0, "", c_start, sizeof c_start };
    s.fn[1] = (FnSpec){ "get", 1, "", c_get, sizeof c_get };
    s.fn[2] = (FnSpec){ "get64", 2, "", c_get64, sizeof c_get64 };
    s.fn[3] = (FnSpec){ "getf", 3, "", c_getf, sizeof c_getf };
    s.fn[4] = (FnSpec){ "getd", 4, "", c_getd, sizeof c_getd };
    s.fn[5] = (FnSpec){ "inc", 1, "", c_inc, sizeof c_inc };
    s.nfn = 6;
    s.globals = globals;
    s.nglobals = sizeof globals;
    s.start = 1;
    s.start_fn = 0;
    m = build(&s);
    w = inst(&m, 1 << 20);
    if (w) {
        RUN_I32(w, "get", 42, 0);
        RUN_I32(w, "inc", 43, 0);
        RUN_I32(w, "inc", 44, 0);
        CHECK(run(w, "get64", 0) == 0 && res[0].v.i64 == 0x10000000000LL, "i64 global %lld", (long long)res[0].v.i64);
        CHECK(run(w, "getf", 0) == 0 && res[0].v.f32 == 1.5f, "f32 global");
        CHECK(run(w, "getd", 0) == 0 && res[0].v.f64 == 2.5, "f64 global");
        wasm_free(w);
    }
    {
        ToolWasmLimits l = lim(1 << 20);
        fuel = 2;
        w = wasm_instantiate(m.b, m.n, &l, err, sizeof err);
        CHECK(!w && strcmp(err, "the tool ran too long") == 0, "start fuel: %s", err);
        wasm_free(w);
    }

    memset(&s, 0, sizeof s);
    s.types[0] = "iii:";
    s.types[1] = ":";
    s.types[2] = "i:i";
    s.ntypes = 3;
    s.fn[0] = (FnSpec){ "init", 0, "", c_init, sizeof c_init };
    s.fn[1] = (FnSpec){ "drop", 1, "", c_drop, sizeof c_drop };
    s.fn[2] = (FnSpec){ "load", 2, "", c_load, sizeof c_load };
    s.nfn = 3;
    s.mem = 1;
    s.pages = 1;
    s.dcount = 1;
    s.dcount_n = 2;
    s.data = data;
    s.ndata = sizeof data;
    m = build(&s);
    w = inst(&m, 1 << 20);
    if (w) {
        RUN_I32(w, "load", 'z', 1, vi32(20));
        RUN_I32(w, "load", 'y', 1, vi32(21));
        CHECK(run(w, "init", 3, vi32(10), vi32(1), vi32(3)) == 0, "memory.init %s", err);
        RUN_I32(w, "load", 'b', 1, vi32(10));
        RUN_I32(w, "load", 'd', 1, vi32(12));
        RUN_I32(w, "load", 0, 1, vi32(13));
        RUN_TRAP(w, "init", "out of bounds memory access", 3, vi32(0), vi32(4), vi32(3));
        RUN_TRAP(w, "init", "out of bounds memory access", 3, vi32(65535), vi32(0), vi32(2));
        CHECK(run(w, "init", 3, vi32(65536), vi32(6), vi32(0)) == 0, "zero init at end %s", err);
        CHECK(run(w, "drop", 0) == 0, "data.drop");
        RUN_TRAP(w, "init", "out of bounds memory access", 3, vi32(0), vi32(0), vi32(1));
        CHECK(run(w, "init", 3, vi32(0), vi32(0), vi32(0)) == 0, "zero init after drop");
        wasm_free(w);
    }
    s.dcount = 0;
    m = build(&s);
    CHECK(strcmp(load_error(&m, 1 << 20), "data count section required") == 0, "datacount: %s", err);

    memset(&s, 0, sizeof s);
    s.types[0] = "ii:ii";
    s.types[1] = "ii:i";
    s.types[2] = "i:i";
    s.types[3] = ":i";
    s.types[4] = "iii:i";
    s.types[5] = ":";
    s.ntypes = 6;
    s.fn[0] = (FnSpec){ "swap", 0, "", c_swap, sizeof c_swap };
    s.fn[1] = (FnSpec){ "sub", 1, "", c_sub, sizeof c_sub };
    s.fn[2] = (FnSpec){ "sum", 2, "i", c_sum, sizeof c_sum };
    s.fn[3] = (FnSpec){ "brval", 1, "", c_brval, sizeof c_brval };
    s.fn[4] = (FnSpec){ "table", 2, "", c_table, sizeof c_table };
    s.fn[5] = (FnSpec){ "ifelse", 2, "", c_ifelse, sizeof c_ifelse };
    s.fn[6] = (FnSpec){ "ifparam", 2, "", c_ifparam, sizeof c_ifparam };
    s.fn[7] = (FnSpec){ "ret", 3, "", c_ret, sizeof c_ret };
    s.fn[8] = (FnSpec){ "select", 4, "", c_select, sizeof c_select };
    s.fn[9] = (FnSpec){ "tselect", 4, "", c_tselect, sizeof c_tselect };
    s.fn[10] = (FnSpec){ "unr", 5, "", c_unr, sizeof c_unr };
    s.fn[11] = (FnSpec){ "loop", 5, "", c_loop, sizeof c_loop };
    s.nfn = 12;
    m = build(&s);
    w = inst(&m, 1 << 20);
    if (w) {
        CHECK(run(w, "swap", 2, vi32(1), vi32(2)) == 0 && nres == 2 && res[0].v.i32 == 2 && res[1].v.i32 == 1, "swap");
        RUN_I32(w, "sub", 7, 2, vi32(10), vi32(3));
        RUN_I32(w, "sum", 55, 1, vi32(10));
        RUN_I32(w, "sum", 0, 1, vi32(0));
        RUN_I32(w, "brval", 63, 2, vi32(1), vi32(2));
        RUN_I32(w, "table", 8, 1, vi32(0));
        RUN_I32(w, "table", 7, 1, vi32(1));
        RUN_I32(w, "table", 8, 1, vi32(5));
        RUN_I32(w, "table", 8, 1, vi32(-1));
        RUN_I32(w, "ifelse", 10, 1, vi32(1));
        RUN_I32(w, "ifelse", 20, 1, vi32(0));
        RUN_I32(w, "ifparam", 6, 1, vi32(1));
        RUN_I32(w, "ifparam", 10, 1, vi32(0));
        RUN_I32(w, "ret", 3, 0);
        RUN_I32(w, "select", 1, 3, vi32(1), vi32(2), vi32(5));
        RUN_I32(w, "select", 2, 3, vi32(1), vi32(2), vi32(0));
        RUN_I32(w, "tselect", 2, 3, vi32(1), vi32(2), vi32(0));
        RUN_TRAP(w, "unr", "unreachable", 0);
        fuel = 100000;
        RUN_TRAP(w, "loop", "the tool ran too long", 0);
        CHECK(fuel <= 0 && fuel > -10, "loop fuel %lld", (long long)fuel);
        wasm_free(w);
    }

    memset(&s, 0, sizeof s);
    s.types[0] = "i:i";
    s.types[1] = "ii:i";
    s.ntypes = 2;
    s.fn[0] = (FnSpec){ "ifnoelse", 0, "i", c_ifnoelse, sizeof c_ifnoelse };
    s.fn[1] = (FnSpec){ "brtail", 0, "i", c_brtail, sizeof c_brtail };
    s.fn[2] = (FnSpec){ "tee", 0, "i", c_tee, sizeof c_tee };
    s.fn[3] = (FnSpec){ "dead", 0, "", c_deadcode, sizeof c_deadcode };
    s.nfn = 4;
    m = build(&s);
    w = inst(&m, 1 << 20);
    if (w) {
        RUN_I32(w, "ifnoelse", 3, 1, vi32(1));
        RUN_I32(w, "ifnoelse", 0, 1, vi32(0));
        RUN_I32(w, "brtail", 0, 1, vi32(1));
        RUN_I32(w, "brtail", 4, 1, vi32(0));
        RUN_I32(w, "tee", 49, 1, vi32(7));
        RUN_I32(w, "dead", 1, 1, vi32(0));
        wasm_free(w);
    }

    m = one(":", "", c_recurse, sizeof c_recurse, 0);
    w = inst(&m, 1 << 20);
    if (w) {
        RUN_TRAP(w, "f", "call stack exhausted", 0);
        RUN_TRAP(w, "f", "call stack exhausted", 0);
        wasm_free(w);
    }
    {
        Buf mm, sec, body2;
        static const uint8_t magic[8] = { 0, 'a', 's', 'm', 1, 0, 0, 0 };
        mm.n = 0;
        bs(&mm, magic, 8);
        sec.n = 0; bu(&sec, 1); btype(&sec, ":"); bsec(&mm, 1, &sec);
        sec.n = 0; bu(&sec, 1); bu(&sec, 0); bsec(&mm, 3, &sec);
        sec.n = 0; bu(&sec, 1); bu(&sec, 1); bs(&sec, "f", 1); b1(&sec, 0); bu(&sec, 0); bsec(&mm, 7, &sec);
        body2.n = 0; bu(&body2, 1); bu(&body2, 49000); b1(&body2, 0x7C); b1(&body2, 0x10); b1(&body2, 0); b1(&body2, END);
        sec.n = 0; bu(&sec, 1); bu(&sec, body2.n); bs(&sec, body2.b, body2.n); bsec(&mm, 10, &sec);
        w = inst(&mm, 1 << 20);
        if (w) {
            RUN_TRAP(w, "f", "call stack exhausted", 0);
            wasm_free(w);
        }
        body2.n = 0; bu(&body2, 2); bu(&body2, 30000); b1(&body2, 0x7C); bu(&body2, 30000); b1(&body2, 0x7F); b1(&body2, END);
        mm.n = 0;
        bs(&mm, magic, 8);
        sec.n = 0; bu(&sec, 1); btype(&sec, ":"); bsec(&mm, 1, &sec);
        sec.n = 0; bu(&sec, 1); bu(&sec, 0); bsec(&mm, 3, &sec);
        sec.n = 0; bu(&sec, 1); bu(&sec, body2.n); bs(&sec, body2.b, body2.n); bsec(&mm, 10, &sec);
        CHECK(strcmp(load_error(&mm, 1 << 20), "too many locals") == 0, "locals: %s", err);
    }
}

typedef struct { const char* sig; const char* locals; uint8_t code[24]; size_t n; int mem; const char* msg; } Bad;

static void test_invalid(void) {
    static const Bad bad[] = {
        { ":i", "", { 0x42, 0 }, 2, 0, "type mismatch" },
        { ":", "", { LGET(5) }, 2, 0, "unknown local" },
        { ":", "", { 0x05 }, 1, 0, "else without if" },
        { ":", "", { 0x0C, 1 }, 2, 0, "unknown label" },
        { ":", "", { 0x10, 9 }, 2, 0, "unknown function" },
        { ":", "", { GGET(0), DROP }, 3, 0, "unknown global" },
        { ":", "", { I32C(0), 0x28, 3, 0, DROP }, 5, 1, "alignment must not be larger than natural" },
        { ":", "", { I32C(0), 0x28, 2, 0, DROP }, 5, 0, "unknown memory" },
        { ":", "", { 0xFD, 0x0C }, 2, 0, "SIMD is not supported" },
        { ":", "", { 0xFE, 0x00 }, 2, 0, "threads are not supported" },
        { ":", "", { 0x06, 0x40 }, 2, 0, "exceptions are not supported" },
        { ":", "", { 0x12, 0 }, 2, 0, "tail calls are not supported" },
        { ":", "", { 0xD0, 0x70, DROP }, 3, 0, "reference types are not supported" },
        { ":", "", { 0xFC, 12, 0, 0 }, 4, 0, "table instructions are not supported" },
        { ":", "", { 0xFC, 30 }, 2, 0, "unknown instruction 0xfc 30" },
        { ":", "", { 0xC5 }, 1, 0, "unknown instruction 0xc5" },
        { "i:i", "", { LGET(0), 0x04, 0x7F, I32C(1), END }, 6, 0, "type mismatch" },
        { "i:i", "", { 0x02, 0x7F, 0x02, 0x40, LGET(0), LGET(0), 0x0E, 1, 0, 1, END, I32C(0), END }, 14, 0, "type mismatch" },
        { "i:", "", { LGET(0), 0x1B }, 3, 0, "type mismatch" },
        { ":", "", { I32C(0), I32C(0), 0x40, 0 }, 6, 1, "type mismatch" },
        { ":", "", { 0x41, 0x80, 0x80, 0x80, 0x80, 0x80, 0x00, DROP }, 8, 0, "integer representation too long" },
        { ":", "", { 0x41, 0x80, 0x80, 0x80, 0x80, 0x10, DROP }, 7, 0, "integer too large" },
        { ":", "", { 0x02, 0x7B, END }, 3, 0, "SIMD is not supported" },
        { ":", "", { 0x02, 0x09, END }, 3, 0, "unknown type" },
        { ":", "", { 0x11, 0, 0 }, 3, 0, "unknown table" },
        { ":", "", { 0x1C, 2, 0x7F, 0x7F }, 4, 0, "invalid result arity" },
        { ":", "", { I32C(0), I32C(0), I32C(0), 0xFC, 10, 0, 1 }, 9, 1, "multiple memories are not supported" },
        { ":", "", { 0x02, 0x40 }, 2, 0, "unexpected end" },
    };
    size_t i;
    for (i = 0; i < sizeof bad / sizeof bad[0]; i++) {
        Buf m = one(bad[i].sig, bad[i].locals, bad[i].code, bad[i].n, bad[i].mem);
        const char* e = load_error(&m, 1 << 20);
        CHECK(strcmp(e, bad[i].msg) == 0, "invalid %zu: expected '%s' got '%s'", i, bad[i].msg, e);
    }
}

static void test_malformed(void) {
    static const uint8_t magic[8] = { 0, 'a', 's', 'm', 1, 0, 0, 0 };
    static const uint8_t v2[8] = { 0, 'a', 's', 'm', 2, 0, 0, 0 };
    static const uint8_t mem64[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 3, 1, 4, 1 };
    static const uint8_t shared[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 4, 1, 3, 1, 1 };
    static const uint8_t twomem[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 5, 2, 0, 1, 0, 1 };
    static const uint8_t bigmem[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 4, 1, 0, 0xAC, 2 };
    static const uint8_t toobig[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 5, 1, 0, 0x81, 0x80, 4 };
    static const uint8_t minmax[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 4, 1, 1, 2, 1 };
    static const uint8_t memimp[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 2, 0x0F, 1, 3, 'e', 'n', 'v', 6, 'm', 'e', 'm', 'o', 'r', 'y', 2, 0, 1 };
    static const uint8_t badimp[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 4, 1, 0x60, 0, 0, 2, 0x0F, 1, 3, 'e', 'n', 'v', 7, 'n', 'o', 't', 'h', 'i', 'n', 'g', 0, 0 };
    static const uint8_t wrongsig[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 6, 1, 0x60, 1, 0x7D, 1, 0x7D, 2, 11, 1, 3, 'e', 'n', 'v', 3, 's', 'i', 'n', 0, 0 };
    static const uint8_t okimp[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 6, 1, 0x60, 1, 0x7D, 1, 0x7D, 2, 11, 1, 2, 'a', 'm', 4, 's', 'i', 'n', 'f', 0, 0 };
    static const uint8_t dupexp[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 4, 1, 0x60, 0, 0, 3, 2, 1, 0, 7, 9, 2, 1, 'a', 0, 0, 1, 'a', 0, 0, 10, 4, 1, 2, 0, END };
    static const uint8_t startsig[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 5, 1, 0x60, 0, 1, 0x7F, 3, 2, 1, 0, 8, 1, 0, 10, 6, 1, 4, 0, 0x41, 0, END };
    static const uint8_t order[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 3, 1, 0, 1, 1, 0 };
    static const uint8_t tag[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 13, 1, 0 };
    static const uint8_t nocode[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 4, 1, 0x60, 0, 0, 3, 2, 1, 0 };
    static const uint8_t badutf[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 0, 3, 2, 0xC0, 0x80 };
    static const uint8_t sizemis[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 5, 1, 0x60, 0, 0, 0 };
    static const uint8_t twotab[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 4, 7, 2, 0x70, 0, 1, 0x70, 0, 1 };
    static const uint8_t bigtab[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 4, 6, 1, 0x70, 0, 0xA1, 0x8D, 6 };
    static const uint8_t extref[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 4, 4, 1, 0x6F, 0, 1 };
    static const uint8_t gc[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 3, 1, 0x5F, 0 };
    static const uint8_t elemoob[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 1, 4, 1, 0x60, 0, 0, 3, 2, 1, 0, 4, 4, 1, 0x70, 0, 1,
        9, 7, 1, 0, 0x41, 1, END, 1, 0, 10, 4, 1, 2, 0, END };
    static const uint8_t dataoob[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 5, 3, 1, 0, 1, 11, 10, 1, 0, 0x41, 0xFF, 0xFF, 3, END, 2, 'a', 'b' };
    static const struct { const uint8_t* b; size_t n; const char* msg; } cases[] = {
        { magic, 4, "not a WebAssembly module" },
        { (const uint8_t*)"\x7f" "ELF\x01\x00\x00\x00", 8, "not a WebAssembly module" },
        { v2, 8, "unsupported WebAssembly version" },
        { mem64, sizeof mem64, "memory64 is not supported" },
        { shared, sizeof shared, "shared memory is not supported" },
        { twomem, sizeof twomem, "multiple memories are not supported" },
        { bigmem, sizeof bigmem, "memory too large" },
        { toobig, sizeof toobig, "memory size must be at most 65536 pages" },
        { minmax, sizeof minmax, "size minimum must not be greater than maximum" },
        { memimp, sizeof memimp, "unknown import: env.memory" },
        { badimp, sizeof badimp, "unknown import: env.nothing" },
        { wrongsig, sizeof wrongsig, "wrong import type: env.sin" },
        { okimp, sizeof okimp, "(no error)" },
        { dupexp, sizeof dupexp, "duplicate export name" },
        { startsig, sizeof startsig, "start function must have no parameters or results" },
        { order, sizeof order, "unexpected section" },
        { tag, sizeof tag, "exceptions are not supported" },
        { nocode, sizeof nocode, "function and code section have inconsistent lengths" },
        { badutf, sizeof badutf, "malformed UTF-8 encoding" },
        { sizemis, sizeof sizemis, "section size mismatch" },
        { twotab, sizeof twotab, "multiple tables are not supported" },
        { bigtab, sizeof bigtab, "table too large" },
        { extref, sizeof extref, "reference types are not supported" },
        { gc, sizeof gc, "GC is not supported" },
        { elemoob, sizeof elemoob, "out of bounds table access" },
        { dataoob, sizeof dataoob, "out of bounds memory access" },
    };
    size_t i;
    uint8_t* huge;
    for (i = 0; i < sizeof cases / sizeof cases[0]; i++) {
        Buf m;
        m.n = 0;
        bs(&m, cases[i].b, cases[i].n);
        CHECK(strcmp(load_error(&m, 16 << 20), cases[i].msg) == 0, "malformed %zu: expected '%s' got '%s'", i, cases[i].msg, load_error(&m, 16 << 20));
    }
    huge = calloc(5 << 20, 1);
    memcpy(huge, magic, 8);
    {
        ToolWasmLimits l = lim(1 << 20);
        WasmInstance* w = wasm_instantiate(huge, 5 << 20, &l, err, sizeof err);
        CHECK(!w && strcmp(err, "module too large") == 0, "huge: %s", err);
    }
    free(huge);
    {
        ToolWasmLimits l = lim(1 << 20);
        CHECK(!wasm_instantiate(NULL, 0, &l, err, sizeof err) && strcmp(err, "not a WebAssembly module") == 0, "empty: %s", err);
        CHECK(!wasm_instantiate(magic, 8, NULL, err, sizeof err) && strcmp(err, "missing limits") == 0, "no limits");
        l.fuel = NULL;
        {
            WasmInstance* w = wasm_instantiate(magic, 8, &l, err, sizeof err);
            CHECK(w != NULL, "empty module: %s", err);
            CHECK(wasm_call(w, "x", NULL, 0, NULL, 0, NULL, err, sizeof err) != 0 && strcmp(err, "unknown export: x") == 0, "empty call");
            CHECK(wasm_memory(w, NULL) == NULL, "no memory");
            wasm_free(w);
        }
    }
}

static void test_stop_while_loading(void) {
    static char sig[1002] = ":";
    static uint8_t code[2005] = { 0x00, 0x0E, 0xD0, 0x0F };
    ToolWasmLimits l = lim(1 << 20);
    WasmInstance* w;
    Buf b;
    memset(sig + 1, 'i', 1000);
    b = one(sig, "", code, sizeof code, 0);
    w = wasm_instantiate(b.b, b.n, &l, err, sizeof err);
    CHECK(w != NULL, "large branch table: %s", err);
    if (w) wasm_free(w);
    stop_flag = 1;
    w = wasm_instantiate(b.b, b.n, &l, err, sizeof err);
    CHECK(!w && strcmp(err, "stopped") == 0, "loading goes on after a stop: %s", err);
    if (w) wasm_free(w);
    stop_flag = 0;
}

static void test_inventory(void) {
    static char out[16384];
    size_t n;
    uint8_t* b = read_file("basic.wasm", &n);
    CHECK(wasm_inventory(b, n, out, sizeof out) == 0, "inventory rc");
    CHECK(strncmp(out, "{\"imports\":[\"am.am_print\",\"env.sin\",", 36) == 0, "inventory imports: %.80s", out);
    CHECK(strstr(out, "\"exports\":[\"fib\",\"hash_loop\",") != NULL, "inventory exports");
    CHECK(strstr(out, "\"memory\":{\"min\":2,\"max\":null},\"functions\":69,") != NULL, "inventory memory: %s", out);
    CHECK(strstr(out, "\"ops\":{\"loop\":") != NULL && strstr(out, "\"call_indirect\":3,") != NULL && strstr(out, "\"memory.grow\":1,\"bulk\":2}") != NULL, "inventory ops: %s", out);
    CHECK(strstr(out, "\"error\":null}") != NULL, "inventory error null");
    CHECK(wasm_inventory(b, n, out, 64) == -1 && out[0] == 0, "inventory small buffer");
    free(b);
    b = read_file("badimport.wasm", &n);
    CHECK(wasm_inventory(b, n, out, sizeof out) == 0 && strstr(out, "\"imports\":[\"env.secret_syscall\"]") && strstr(out, "\"error\":\"unknown import: env.secret_syscall\"}"), "inventory bad import: %s", out);
    free(b);
    b = read_file("simd.wasm", &n);
    CHECK(wasm_inventory(b, n, out, sizeof out) == 0 && strstr(out, "\"error\":\"SIMD is not supported\"}"), "inventory simd: %s", out);
    free(b);
    {
        static const uint8_t q[] = { 0, 'a', 's', 'm', 1, 0, 0, 0, 2, 0x0C, 1, 3, 'e', '"', 'v', 4, 'n', '\\', 0x01, 'm', 0, 0 };
        CHECK(wasm_inventory(q, sizeof q, out, sizeof out) == 0 && strstr(out, "[\"e\\\"v.n\\\\\\u0001m\"]") != NULL, "inventory escaping: %s", out);
    }
    CHECK(wasm_inventory((const uint8_t*)"junk", 4, out, sizeof out) == 0 && strstr(out, "\"memory\":null") && strstr(out, "\"error\":\"not a WebAssembly module\"}"), "inventory junk: %s", out);
}

static ToolWasmLimits js_limits;

static JSValue js_load_file(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv) {
    const char* name;
    size_t n;
    uint8_t* b;
    JSValue r;
    (void)this_val;
    (void)argc;
    name = JS_ToCString(ctx, argv[0]);
    if (!name) return JS_EXCEPTION;
    b = read_file(name, &n);
    JS_FreeCString(ctx, name);
    r = tool_wasm_bind(ctx, b, n, &js_limits);
    free(b);
    return r;
}

static JSValue js_set(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic) {
    double d = 0;
    (void)this_val;
    (void)argc;
    if (JS_ToFloat64(ctx, &d, argv[0])) return JS_EXCEPTION;
    if (magic == 0) fuel = (int64_t)d;
    else if (magic == 1) stop_flag = (int)d;
    else instances = (int)d;
    return JS_UNDEFINED;
}

static JSValue js_printed(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv) {
    JSValue s = JS_NewStringLen(ctx, printed, nprinted);
    (void)this_val;
    (void)argc;
    (void)argv;
    nprinted = 0;
    printed[0] = 0;
    return s;
}

static const char* JS_TEST =
    "'use strict';\n"
    "function eq(a, b, what) { if (a !== b) throw new Error(what + ': got ' + a + ' expected ' + b); }\n"
    "function throws(f, msg, what) {\n"
    "  try { f(); } catch (e) {\n"
    "    if (msg !== null && (!(e instanceof Error) || e.message !== msg)) throw new Error(what + ': wrong error ' + e);\n"
    "    return e;\n"
    "  }\n"
    "  throw new Error(what + ': no error');\n"
    "}\n"
    "const m = am.wasm.load('basic.wasm');\n"
    "eq(Object.isFrozen(m), true, 'frozen');\n"
    "eq(Object.isFrozen(m.exports), true, 'exports frozen');\n"
    "eq(m.exports.length, 66, 'export count');\n"
    "eq(m.exports[0], 'fib', 'first export');\n"
    "eq(m.exports.includes('memory'), false, 'memory not a function');\n"
    "eq(throws(() => { m.call = null; }, null, 'readonly') instanceof TypeError, true, 'readonly type');\n"
    "eq(m.call('fib', 20), 6765, 'fib');\n"
    "eq(m.call('fib', '10'), 55, 'string arg');\n"
    "eq(m.call('div_u64', 10n, 3), 3, 'i64 args');\n"
    "eq(m.call('div_u64', 2n ** 64n - 1n, 2n ** 32n), 4294967295, 'i64 bigint');\n"
    "eq(m.call('div_u64', -1, 1), -1, 'i64 negative');\n"
    "throws(() => m.call('div_u64', 1.5, 1), 'WebAssembly: i64 arguments must be safe integers or BigInts', 'i64 fraction');\n"
    "throws(() => m.call('div_u64', 2 ** 60, 1), 'WebAssembly: i64 arguments must be safe integers or BigInts', 'i64 unsafe');\n"
    "throws(() => m.call('fib'), 'WebAssembly: wrong number of arguments', 'argc');\n"
    "throws(() => m.call('fib', 1, 2), 'WebAssembly: wrong number of arguments', 'argc2');\n"
    "throws(() => m.call('nope'), 'WebAssembly: unknown export: nope', 'unknown');\n"
    "throws(() => m.call(), 'WebAssembly: unknown export: undefined', 'no name');\n"
    "throws(() => m.call('div_s', 1, 0), 'WebAssembly: integer divide by zero', 'div0');\n"
    "throws(() => m.call('trap'), 'WebAssembly: unreachable', 'trap');\n"
    "throws(() => m.call('deep', 100000), 'WebAssembly: call stack exhausted', 'deep');\n"
    "eq(m.call('hello'), undefined, 'void');\n"
    "eq(printed(), 'hello from wasm', 'print');\n"
    "eq(m.call('m_sinf', 0.5), Math.fround(Math.sin(0.5)), 'f32 result');\n"
    "eq(m.call('ld_f32', 0) === 0, true, 'f32 zero');\n"
    "const buf = m.call('buffer');\n"
    "m.write('u8', buf, [1, 2, 255, 256]);\n"
    "eq(JSON.stringify(m.read('u8', buf, 4)), '[1,2,255,0]', 'u8');\n"
    "eq(JSON.stringify(m.read('i8', buf, 4)), '[1,2,-1,0]', 'i8');\n"
    "m.write('i16', buf, new Int16Array([-2, 300]));\n"
    "eq(JSON.stringify(m.read('i16', buf, 2)), '[-2,300]', 'i16');\n"
    "eq(JSON.stringify(m.read('u16', buf, 2)), '[65534,300]', 'u16');\n"
    "m.write('f32', buf, [1.5, -0.25]);\n"
    "eq(JSON.stringify(m.read('f32', buf, 2)), '[1.5,-0.25]', 'f32');\n"
    "m.write('f64', buf, new Float64Array([Math.PI]));\n"
    "eq(m.read('f64', buf, 1)[0], Math.PI, 'f64');\n"
    "m.write('u32', buf, [4294967295, 7]);\n"
    "eq(m.read('u32', buf, 1)[0], 4294967295, 'u32');\n"
    "eq(m.read('i32', buf, 2)[1], 7, 'i32');\n"
    "eq(m.call('ld_i32', buf), -1, 'shared memory');\n"
    "m.write('u8', buf, [104, 105, 0xC3, 0xA9, 0xFF]);\n"
    "eq(m.text(buf, 4), 'hi\\u00e9', 'utf8');\n"
    "eq(m.text(buf, 5), 'hi\\u00e9\\ufffd', 'bad utf8');\n"
    "eq(m.text(buf, 0), '', 'empty text');\n"
    "eq(m.read('u8', buf, 0).length, 0, 'empty read');\n"
    "throws(() => m.read('u8', 0xFFFFFFF0, 100), 'WebAssembly: out of bounds memory access', 'read oob');\n"
    "throws(() => m.write('f64', 131070, [1]), 'WebAssembly: out of bounds memory access', 'write oob');\n"
    "throws(() => m.text(131000, 1000), 'WebAssembly: out of bounds memory access', 'text oob');\n"
    "throws(() => m.read('u64', 0, 1), 'WebAssembly: unknown memory type', 'type');\n"
    "throws(() => m.read('u8', 0, 1000001), 'WebAssembly: bad count', 'count');\n"
    "throws(() => m.read('u8', -1, 1), 'WebAssembly: bad pointer', 'pointer');\n"
    "throws(() => m.read('u8', 1.5, 1), 'WebAssembly: bad pointer', 'pointer fraction');\n"
    "throws(() => m.write('u8', 0, 'abc'), 'WebAssembly: values must be an array or a typed array', 'values');\n"
    "throws(() => m.text(-1, 2), 'WebAssembly: bad pointer', 'text pointer');\n"
    "const pages0 = m.call('pages');\n"
    "m.write('u8', buf, [1, { valueOf() { m.call('grow', 64); return 2; } }, 3]);\n"
    "eq(m.call('pages'), pages0 + 64, 'grow during write');\n"
    "eq(JSON.stringify(m.read('u8', buf, 3)), '[1,2,3]', 'write after grow');\n"
    "const big = m.call('pages') * 65536;\n"
    "m.write('u8', big - 2, [1, 2]);\n"
    "eq(m.read('u8', big - 1, 1)[0], 2, 'last byte');\n"
    "const mv = am.wasm.load('multivalue.wasm');\n"
    "eq(JSON.stringify(mv.call('divmod', 17, 5)), '[3,2]', 'divmod');\n"
    "eq(JSON.stringify(mv.call('mixed', 2.5)), '[5,2.5,2]', 'mixed');\n"
    "const p = am.wasm.load('particles.wasm');\n"
    "const ptr = p.call('particles');\n"
    "p.call('init', 64, 2);\n"
    "for (let i = 0; i < 120; i++) p.call('step', 64, 1 / 60, 9.8, 50);\n"
    "const s = p.read('f32', ptr, 64 * 4);\n"
    "for (let i = 0; i < 64; i++) { if (!(s[i * 4 + 1] <= 50) || !Number.isFinite(s[i * 4])) throw new Error('particle ' + i); }\n"
    "eq(s[1] > 10, true, 'particle fell');\n"
    "setFuel(100000);\n"
    "throws(() => m.call('spin'), 'WebAssembly: the tool ran too long', 'fuel');\n"
    "setFuel(1e9);\n"
    "setStop(1);\n"
    "throws(() => m.call('fib', 10), 'WebAssembly: stopped', 'stop');\n"
    "setStop(0);\n"
    "eq(m.call('fib', 10), 55, 'after stop');\n"
    "throws(() => am.wasm.load('badimport.wasm'), 'WebAssembly: unknown import: env.secret_syscall', 'bad import');\n"
    "throws(() => am.wasm.load('simd.wasm'), 'WebAssembly: SIMD is not supported', 'simd');\n"
    "for (let i = 0; i < 20; i++) am.wasm.load('particles.wasm').call('init', 10, 1);\n"
    "setInstances(0);\n"
    "throws(() => am.wasm.load('particles.wasm'), 'WebAssembly: too many WebAssembly modules', 'instances');\n"
    "'ok';\n";

static void js_round(int round) {
    JSRuntime* rt = JS_NewRuntime();
    JSContext* ctx = JS_NewContext(rt);
    JSValue global = JS_GetGlobalObject(ctx), am = JS_NewObject(ctx), wasm = JS_NewObject(ctx), r;
    long before = live;
    js_limits = lim(16 << 20);
    js_limits.max_memory = 16 << 20;
    JS_SetPropertyStr(ctx, wasm, "load", JS_NewCFunction(ctx, js_load_file, "load", 1));
    JS_SetPropertyStr(ctx, am, "wasm", wasm);
    JS_SetPropertyStr(ctx, global, "am", am);
    JS_SetPropertyStr(ctx, global, "setFuel", JS_NewCFunctionMagic(ctx, js_set, "setFuel", 1, JS_CFUNC_generic_magic, 0));
    JS_SetPropertyStr(ctx, global, "setStop", JS_NewCFunctionMagic(ctx, js_set, "setStop", 1, JS_CFUNC_generic_magic, 1));
    JS_SetPropertyStr(ctx, global, "setInstances", JS_NewCFunctionMagic(ctx, js_set, "setInstances", 1, JS_CFUNC_generic_magic, 2));
    JS_SetPropertyStr(ctx, global, "printed", JS_NewCFunction(ctx, js_printed, "printed", 0));
    JS_FreeValue(ctx, global);
    r = JS_Eval(ctx, JS_TEST, strlen(JS_TEST), "tool_wasm_test.js", JS_EVAL_TYPE_GLOBAL);
    if (JS_IsException(r)) {
        JSValue e = JS_GetException(ctx);
        const char* s = JS_ToCString(ctx, e);
        CHECK(0, "js round %d: %s", round, s ? s : "?");
        JS_FreeCString(ctx, s);
        JS_FreeValue(ctx, e);
    } else {
        const char* s = JS_ToCString(ctx, r);
        CHECK(s && strcmp(s, "ok") == 0, "js round %d result %s", round, s ? s : "?");
        JS_FreeCString(ctx, s);
    }
    JS_FreeValue(ctx, r);
    JS_FreeContext(ctx);
    JS_FreeRuntime(rt);
    CHECK(live == before, "js round %d leaked %ld blocks", round, live - before);
}

static uint64_t rng = 0x9E3779B97F4A7C15ull;
static uint64_t rnd(void) { rng ^= rng << 13; rng ^= rng >> 7; rng ^= rng << 17; return rng; }

static void fuzz_one(const uint8_t* b, size_t n) {
    static char out[65536];
    ToolWasmLimits l = lim(1 << 20);
    WasmInstance* w;
    long before = live;
    fuel = 3000;
    wasm_inventory(b, n, out, sizeof out);
    w = wasm_instantiate(b, n, &l, err, sizeof err);
    if (w) {
        uint32_t i, k;
        for (i = 0; i < w->nexports; i++) {
            WasmValue args[MAX_PARAMS];
            const Export* e = &w->exports[i];
            const Func* f;
            const uint8_t* pt;
            char name[128];
            if (e->kind != 0 || e->len >= sizeof name) continue;
            memcpy(name, w->bytes + e->off, e->len);
            name[e->len] = 0;
            f = &w->funcs[e->index];
            pt = params(w, e->index);
            for (k = 0; k < f->np; k++) { memset(&args[k], 0, sizeof args[k]); args[k].type = pt[k]; args[k].v.i64 = (int64_t)(rnd() % 64); }
            wasm_call(w, name, args, (int)f->np, res, 8, &nres, err, sizeof err);
            {
                uint32_t sz;
                uint8_t* mm = wasm_memory(w, &sz);
                if (mm && sz) mm[rnd() % sz] ^= 1;
            }
        }
        wasm_free(w);
    }
    if (live != before) { failures++; printf("FAIL: mutation leaked %ld blocks\n", live - before); }
}

static void mutation_test(const Buf* mods, int nmods, int rounds) {
    int i, r, k;
    uint8_t* copy = malloc(1 << 16);
    for (i = 0; i < nmods; i++) {
        for (r = 0; r < rounds; r++) {
            size_t n = mods[i].n;
            int flips = 1 + (int)(rnd() % 4);
            memcpy(copy, mods[i].b, n);
            for (k = 0; k < flips; k++) {
                size_t pos = (size_t)(rnd() % n);
                if (rnd() & 1) copy[pos] ^= (uint8_t)(1u << (rnd() % 8));
                else copy[pos] = (uint8_t)rnd();
            }
            if ((rnd() & 15) == 0 && n > 9) n -= (size_t)(rnd() % (n - 8));
            fuzz_one(copy, n);
        }
        checks++;
    }
    free(copy);
}

int main(int argc, char** argv) {
    static Buf mods[8];
    static const char* const files[] = { "basic.wasm", "particles.wasm", "multivalue.wasm", "badimport.wasm", "simd.wasm" };
    int nmods = 0, rounds = 20000;
    size_t i;
    dir = argc > 1 ? argv[1] : "testdata/wasm";
    if (argc > 2) rounds = atoi(argv[2]);
    test_ops();
    test_basic();
    test_particles();
    test_multivalue();
    test_refused();
    test_handmade();
    test_invalid();
    test_malformed();
    test_stop_while_loading();
    test_inventory();
    CHECK(live == 0, "C API leaked %ld blocks", live);
    js_round(1);
    js_round(2);
    for (i = 0; i < sizeof files / sizeof files[0]; i++) {
        size_t n;
        uint8_t* b = read_file(files[i], &n);
        if (n <= sizeof mods[nmods].b) {
            memcpy(mods[nmods].b, b, n);
            mods[nmods].n = n;
            nmods++;
        }
        free(b);
    }
    {
        static const uint8_t c_sum[] = { I32C(0), LGET(0), 0x03, 1, LSET(1), LGET(1), 0x6A, LGET(1), I32C(1), 0x6B,
            LGET(1), I32C(1), 0x4A, 0x0D, 0, DROP, END };
        static const uint8_t c_init[] = { LGET(0), LGET(1), LGET(2), 0xFC, 8, 0, 0, 0xFC, 9, 0 };
        static const uint8_t data[] = { 1, 1, 6, 'a', 'b', 'c', 'd', 'e', 'f' };
        Spec s;
        memset(&s, 0, sizeof s);
        s.types[0] = "i:i";
        s.types[1] = "ii:i";
        s.types[2] = "iii:";
        s.ntypes = 3;
        s.fn[0] = (FnSpec){ "sum", 0, "i", c_sum, sizeof c_sum };
        s.fn[1] = (FnSpec){ "init", 2, "", c_init, sizeof c_init };
        s.nfn = 2;
        s.mem = 1;
        s.pages = 1;
        s.dcount = 1;
        s.dcount_n = 1;
        s.data = data;
        s.ndata = sizeof data;
        mods[nmods++] = build(&s);
    }
    mutation_test(mods, nmods, rounds);
    CHECK(live == 0, "leaked %ld blocks", live);
    printf("tool_wasm: %d checks, %d failures, %d mutation rounds per module\n", checks, failures, rounds);
    return failures ? 1 : 0;
}
