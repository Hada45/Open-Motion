#include "tool_wasm.h"
#include <math.h>
#include <setjmp.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_MODULE (4u << 20)
#define MAX_TYPES 10000u
#define MAX_PARAMS 1000u
#define MAX_FUNCS 100000u
#define MAX_IMPORTS 1000u
#define MAX_EXPORTS 1000u
#define MAX_GLOBALS 100000u
#define MAX_SEGMENTS 100000u
#define MAX_LOCALS 50000u
#define MAX_TABLE 100000u
#define MAX_NESTING 65536u
#define MAX_DEPTH 1000u
#define MAX_STACK (1u << 20)
#define MAX_CODE (8u << 20)
#define MAX_PAGES 65535u
#define MAX_PRINT 1000u
#define MAX_JS_COUNT 1000000u
#define POLL 65536
#define NONE 0xFFFFFFFFu
#define CLASS_NAME "AbsentWasmInstance"

#if defined(__GNUC__) || defined(__clang__)
#define FMT(a, b) __attribute__((format(printf, a, b)))
#else
#define FMT(a, b)
#endif

enum { X_JMP = 0x200, X_BR, X_BRIF_JMP, X_BRIF, X_BR_TABLE, X_IF, X_RETURN, X_CALL, X_CALL_INDIRECT, X_DROP, X_SELECT };
enum { T_OK, T_UNREACHABLE, T_MEM, T_DIV0, T_OVERFLOW, T_CONV, T_STACK, T_UNDEF, T_UNINIT, T_SIG, T_FUEL, T_STOP, T_BUSY, T_OOM };
static const char* const TRAPS[] = { "", "unreachable", "out of bounds memory access", "integer divide by zero", "integer overflow",
    "invalid conversion to integer", "call stack exhausted", "undefined element", "uninitialized element",
    "indirect call type mismatch", "the tool ran too long", "stopped", "the module is busy", "out of memory" };

typedef union { int32_t i32; uint32_t u32; int64_t i64; uint64_t u64; float f32; double f64; } Val;
typedef struct { uint32_t np, nr, off, canon, hash; } Type;
typedef struct { uint32_t type, np, nr, code, nlocals, frame; int host; } Func;
typedef struct { uint8_t type, mut; Val v; } Global;
typedef struct { uint32_t off, len, kind, index, hash; } Export;
typedef struct { uint32_t moff, mlen, noff, nlen; } Import;
typedef struct { uint32_t off, len, offset; uint8_t active, dropped; } Data;
typedef struct { uint32_t offset, count, first; } Elem;
typedef struct { uint32_t func, pc, fp; } Frame;
typedef struct { const uint8_t *pt, *rt; uint32_t np, nr, height, start, patch, els; uint8_t kind, unreachable; } Ctrl;
typedef struct { const uint8_t *p, *end; } Rd;

struct WasmInstance {
    jmp_buf jb;
    char err[200];
    char import_err[200];
    uint8_t* bytes;
    uint32_t length;
    Type* types;
    uint32_t ntypes;
    uint8_t* tbytes;
    Import* imports;
    uint32_t nimports_all;
    Func* funcs;
    uint32_t nfuncs, nimports, defined;
    Global* globals;
    uint32_t nglobals;
    Export* exports;
    uint32_t nexports;
    Data* data;
    uint32_t ndata, datacount;
    int has_datacount, seen_code, seen_data;
    Elem* elems;
    uint32_t nelems;
    uint32_t* eitems;
    uint32_t neitems, capeitems;
    int has_mem, mem_has_max, mem_exported;
    uint32_t mem_min, mem_max;
    int has_table;
    uint32_t table_size;
    uint32_t* table;
    uint32_t start;
    uint32_t* code;
    uint32_t ncode, capcode;
    uint8_t* vals;
    uint32_t nvals, capvals, maxh;
    Ctrl* ctrls;
    uint32_t nctrls, capctrls;
    uint8_t* ltypes;
    uint32_t nlocals;
    uint64_t code_bytes, total_locals;
    uint32_t n_loop, n_call, n_call_indirect, n_grow, n_bulk, toil;
    ToolWasmLimits limits;
    int64_t* fuel;
    int64_t own_fuel;
    uint8_t* mem;
    uint64_t mem_size;
    uint32_t pages, max_pages;
    Val* stack;
    uint32_t cap;
    Frame* frames;
    int busy;
};

typedef struct WasmInstance M;

static const uint8_t VT[4] = { WASM_I32, WASM_I64, WASM_F32, WASM_F64 };

static _Noreturn void fail(M* m, const char* fmt, ...) FMT(2, 3);
static _Noreturn void fail(M* m, const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(m->err, sizeof m->err, fmt, ap);
    va_end(ap);
    longjmp(m->jb, 1);
}

static int set_error(char* error, size_t size, const char* text) {
    if (error && size) snprintf(error, size, "%s", text);
    return -1;
}

static void* alloc(M* m, uint64_t count, size_t size) {
    if (count == 0) count = 1;
    if (count > (uint64_t)SIZE_MAX / size) fail(m, "out of memory");
    void* p = calloc((size_t)count, size);
    if (!p) fail(m, "out of memory");
    return p;
}

#define RESERVE(m, arr, cap, need, max, what) do { \
    if ((need) > (cap)) { \
        uint64_t c_ = (cap) ? (uint64_t)(cap) * 2 : 64; \
        void* p_; \
        if ((uint64_t)(need) > (max)) fail((m), "%s", (what)); \
        while (c_ < (uint64_t)(need)) c_ *= 2; \
        if (c_ > (max)) c_ = (max); \
        p_ = realloc((arr), (size_t)c_ * sizeof *(arr)); \
        if (!p_) fail((m), "out of memory"); \
        (arr) = p_; \
        (cap) = (uint32_t)c_; \
    } \
} while (0)

static uint32_t clip(const uint8_t* s, uint32_t n) {
    if (n <= 64) return n;
    n = 64;
    while (n > 0 && (s[n] & 0xC0) == 0x80) n--;
    return n;
}

static int utf8_ok(const uint8_t* s, uint32_t n) {
    uint32_t i = 0;
    while (i < n) {
        uint32_t c = s[i], k, cp, min, j;
        if (c < 0x80) { i++; continue; }
        if (c >= 0xC2 && c <= 0xDF) { k = 1; cp = c & 0x1F; min = 0x80; }
        else if (c >= 0xE0 && c <= 0xEF) { k = 2; cp = c & 0x0F; min = 0x800; }
        else if (c >= 0xF0 && c <= 0xF4) { k = 3; cp = c & 0x07; min = 0x10000; }
        else return 0;
        if (n - i <= k) return 0;
        for (j = 1; j <= k; j++) {
            if ((s[i + j] & 0xC0) != 0x80) return 0;
            cp = (cp << 6) | (s[i + j] & 0x3Fu);
        }
        if (cp < min || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) return 0;
        i += k + 1;
    }
    return 1;
}

static uint8_t rd_u8(M* m, Rd* r) {
    if (r->p >= r->end) fail(m, "unexpected end");
    return *r->p++;
}

static uint64_t leb(M* m, Rd* r, int bits, int sgn) {
    uint64_t v = 0;
    int shift = 0;
    for (;;) {
        uint8_t b = rd_u8(m, r);
        if (shift + 7 >= bits) {
            int used = bits - shift;
            if (b & 0x80) fail(m, "integer representation too long");
            if (!sgn) {
                if (b >> used) fail(m, "integer too large");
            } else {
                uint8_t top = (uint8_t)(b >> (used - 1));
                if (top != 0 && top != (0x7F >> (used - 1))) fail(m, "integer too large");
            }
            v |= (uint64_t)(b & 0x7F) << shift;
            break;
        }
        v |= (uint64_t)(b & 0x7F) << shift;
        shift += 7;
        if (!(b & 0x80)) {
            if (sgn && (b & 0x40)) v |= ~(uint64_t)0 << shift;
            break;
        }
    }
    if (bits < 64) {
        if (sgn && ((v >> (bits - 1)) & 1)) v |= ~(uint64_t)0 << bits;
        else v &= ((uint64_t)1 << bits) - 1;
    }
    return v;
}

static uint32_t rd_u32(M* m, Rd* r) { return (uint32_t)leb(m, r, 32, 0); }

static uint64_t remaining(const Rd* r) { return (uint64_t)(r->end - r->p); }

static const uint8_t* take(M* m, Rd* r, uint32_t n) {
    const uint8_t* p = r->p;
    if (n > remaining(r)) fail(m, "unexpected end");
    r->p += n;
    return p;
}

static uint32_t rd_count(M* m, Rd* r, uint32_t max, const char* what) {
    uint32_t n = rd_u32(m, r);
    if (n > max) fail(m, "too many %s", what);
    if (n > remaining(r)) fail(m, "unexpected end");
    return n;
}

static void rd_name(M* m, Rd* r, uint32_t* off, uint32_t* len) {
    const uint8_t* p;
    *len = rd_u32(m, r);
    p = take(m, r, *len);
    if (!utf8_ok(p, *len)) fail(m, "malformed UTF-8 encoding");
    *off = (uint32_t)(p - m->bytes);
}

static uint8_t valtype(M* m, Rd* r) {
    uint8_t t = rd_u8(m, r);
    if (t >= WASM_F64 && t <= WASM_I32) return t;
    if (t == 0x7B) fail(m, "SIMD is not supported");
    if (t == 0x70 || t == 0x6F || t == 0x63 || t == 0x64) fail(m, "reference types are not supported");
    fail(m, "invalid value type");
}

static int same(const uint8_t* a, const uint8_t* b, uint32_t n) {
    return n == 0 || memcmp(a, b, n) == 0;
}

static uint32_t hash(const uint8_t* p, uint32_t n, uint32_t h) {
    uint32_t i;
    for (i = 0; i < n; i++) h = (h ^ p[i]) * 16777619u;
    return h;
}

static void sec_type(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_TYPES, "types"), used = 0, i, j, k;
    m->types = alloc(m, n, sizeof(Type));
    m->tbytes = alloc(m, remaining(r), 1);
    for (i = 0; i < n; i++) {
        Type* t = &m->types[i];
        uint8_t form = rd_u8(m, r);
        if (form == 0x4E || form == 0x4F || form == 0x50 || form == 0x5E || form == 0x5F) fail(m, "GC is not supported");
        if (form != 0x60) fail(m, "invalid function type");
        t->off = used;
        t->np = rd_count(m, r, MAX_PARAMS, "parameters");
        for (j = 0; j < t->np; j++) m->tbytes[used++] = valtype(m, r);
        t->nr = rd_count(m, r, MAX_PARAMS, "results");
        for (j = 0; j < t->nr; j++) m->tbytes[used++] = valtype(m, r);
        t->canon = i;
        t->hash = hash(m->tbytes + t->off, t->np + t->nr, 2166136261u ^ t->np);
        for (k = 0; k < i; k++) {
            const Type* o = &m->types[k];
            if (o->hash == t->hash && o->np == t->np && o->nr == t->nr && same(m->tbytes + o->off, m->tbytes + t->off, t->np + t->nr)) {
                t->canon = k;
                break;
            }
        }
        m->ntypes = i + 1;
    }
}

static void limits(M* m, Rd* r, uint32_t* min, uint32_t* max, int* has_max, uint32_t cap, int is_mem) {
    uint8_t flags = rd_u8(m, r);
    if (flags > 1) {
        if (is_mem && (flags & 4)) fail(m, "memory64 is not supported");
        if (is_mem && (flags & 2)) fail(m, "shared memory is not supported");
        fail(m, "invalid limits");
    }
    *min = rd_u32(m, r);
    *has_max = flags & 1;
    *max = *has_max ? rd_u32(m, r) : 0;
    if (*min > cap) fail(m, is_mem ? "memory size must be at most 65536 pages" : "table too large");
    if (is_mem && *has_max && *max > cap) fail(m, "memory size must be at most 65536 pages");
    if (*has_max && *max < *min) fail(m, "size minimum must not be greater than maximum");
}

static const struct { const char* name; const char* sig; } HOST[] = {
    { "sin", "d:d" }, { "cos", "d:d" }, { "tan", "d:d" }, { "asin", "d:d" }, { "acos", "d:d" }, { "atan", "d:d" },
    { "atan2", "dd:d" }, { "exp", "d:d" }, { "log", "d:d" }, { "pow", "dd:d" }, { "fmod", "dd:d" },
    { "sinf", "f:f" }, { "cosf", "f:f" }, { "tanf", "f:f" }, { "atan2f", "ff:f" }, { "expf", "f:f" }, { "logf", "f:f" },
    { "powf", "ff:f" }, { "fmodf", "ff:f" }, { "am_print", "ii:" },
};
enum { H_PRINT = 19 };

static char tchar(uint8_t t) {
    return t == WASM_I32 ? 'i' : t == WASM_I64 ? 'I' : t == WASM_F32 ? 'f' : 'd';
}

static int host_lookup(M* m, const Import* im, uint32_t type) {
    const uint8_t* mod = m->bytes + im->moff;
    const uint8_t* name = m->bytes + im->noff;
    const Type* t = &m->types[type];
    char sig[8];
    uint32_t i, k = 0;
    if (!((im->mlen == 3 && memcmp(mod, "env", 3) == 0) || (im->mlen == 2 && memcmp(mod, "am", 2) == 0))) return -1;
    if (t->np > 2 || t->nr > 1) return -2;
    for (i = 0; i < t->np; i++) sig[k++] = tchar(m->tbytes[t->off + i]);
    sig[k++] = ':';
    for (i = 0; i < t->nr; i++) sig[k++] = tchar(m->tbytes[t->off + t->np + i]);
    sig[k] = 0;
    for (i = 0; i < sizeof HOST / sizeof HOST[0]; i++) {
        if (strlen(HOST[i].name) == im->nlen && memcmp(HOST[i].name, name, im->nlen) == 0)
            return strcmp(HOST[i].sig, sig) == 0 ? (int)i : -2;
    }
    return -1;
}

static void import_error(M* m, const Import* im, const char* what) {
    if (m->import_err[0]) return;
    snprintf(m->import_err, sizeof m->import_err, "%s: %.*s.%.*s", what,
        (int)clip(m->bytes + im->moff, im->mlen), (const char*)m->bytes + im->moff,
        (int)clip(m->bytes + im->noff, im->nlen), (const char*)m->bytes + im->noff);
}

static void sec_import(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_IMPORTS, "imports"), i, a, b;
    int bad = 0;
    m->imports = alloc(m, n, sizeof(Import));
    m->funcs = alloc(m, n, sizeof(Func));
    for (i = 0; i < n; i++) {
        Import* im = &m->imports[i];
        uint8_t kind;
        rd_name(m, r, &im->moff, &im->mlen);
        rd_name(m, r, &im->noff, &im->nlen);
        m->nimports_all = i + 1;
        kind = rd_u8(m, r);
        if (kind == 0) {
            uint32_t ti = rd_u32(m, r);
            Func* f = &m->funcs[m->nfuncs];
            int h;
            if (ti >= m->ntypes) fail(m, "unknown type");
            h = host_lookup(m, im, ti);
            if (h < 0) import_error(m, im, h == -1 ? "unknown import" : "wrong import type");
            f->type = ti;
            f->np = m->types[ti].np;
            f->nr = m->types[ti].nr;
            f->host = h < 0 ? 0 : h;
            m->nfuncs++;
            m->nimports++;
        } else if (kind == 1) {
            uint8_t rt = rd_u8(m, r);
            int hm;
            if (rt != 0x70 && rt != 0x6F) fail(m, "invalid reference type");
            limits(m, r, &a, &b, &hm, NONE, 0);
            bad = 1;
            import_error(m, im, "unknown import");
        } else if (kind == 2) {
            int hm;
            limits(m, r, &a, &b, &hm, 65536, 1);
            bad = 1;
            import_error(m, im, "unknown import");
        } else if (kind == 3) {
            uint8_t mut;
            valtype(m, r);
            mut = rd_u8(m, r);
            if (mut > 1) fail(m, "invalid mutability");
            bad = 1;
            import_error(m, im, "unknown import");
        } else if (kind == 4) {
            fail(m, "exceptions are not supported");
        } else {
            fail(m, "invalid import kind");
        }
    }
    if (bad) fail(m, "%s", m->import_err);
}

static void sec_func(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_FUNCS, "functions"), i;
    Func* nf;
    if ((uint64_t)n + m->nimports > MAX_FUNCS) fail(m, "too many functions");
    nf = realloc(m->funcs, (size_t)(m->nimports + n + 1) * sizeof(Func));
    if (!nf) fail(m, "out of memory");
    m->funcs = nf;
    for (i = 0; i < n; i++) {
        Func* f = &m->funcs[m->nfuncs];
        memset(f, 0, sizeof *f);
        f->type = rd_u32(m, r);
        if (f->type >= m->ntypes) fail(m, "unknown type");
        f->np = m->types[f->type].np;
        f->nr = m->types[f->type].nr;
        f->host = -1;
        m->nfuncs++;
    }
}

static void sec_table(M* m, Rd* r) {
    uint32_t n = rd_u32(m, r), max;
    int hm;
    uint8_t rt;
    if (n > 1) fail(m, "multiple tables are not supported");
    if (n == 0) return;
    rt = rd_u8(m, r);
    if (rt == 0x6F) fail(m, "reference types are not supported");
    if (rt != 0x70) fail(m, "invalid reference type");
    limits(m, r, &m->table_size, &max, &hm, MAX_TABLE, 0);
    m->has_table = 1;
}

static void sec_mem(M* m, Rd* r) {
    uint32_t n = rd_u32(m, r);
    if (n > 1) fail(m, "multiple memories are not supported");
    if (n == 0) return;
    limits(m, r, &m->mem_min, &m->mem_max, &m->mem_has_max, 65536, 1);
    m->has_mem = 1;
}

static Val const_expr(M* m, Rd* r, uint8_t type) {
    Val v;
    uint8_t op = rd_u8(m, r), t;
    v.u64 = 0;
    switch (op) {
    case 0x41: v.i32 = (int32_t)(uint32_t)leb(m, r, 32, 1); t = WASM_I32; break;
    case 0x42: v.u64 = leb(m, r, 64, 1); t = WASM_I64; break;
    case 0x43: memcpy(&v.f32, take(m, r, 4), 4); t = WASM_F32; break;
    case 0x44: memcpy(&v.f64, take(m, r, 8), 8); t = WASM_F64; break;
    case 0x23: fail(m, "unknown global");
    default: fail(m, "constant expression required");
    }
    if (rd_u8(m, r) != 0x0B) fail(m, "constant expression required");
    if (t != type) fail(m, "type mismatch");
    return v;
}

static void sec_global(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_GLOBALS, "globals"), i;
    m->globals = alloc(m, n, sizeof(Global));
    for (i = 0; i < n; i++) {
        Global* g = &m->globals[i];
        g->type = valtype(m, r);
        g->mut = rd_u8(m, r);
        if (g->mut > 1) fail(m, "invalid mutability");
        g->v = const_expr(m, r, g->type);
        m->nglobals = i + 1;
    }
}

static void sec_export(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_EXPORTS, "exports"), i, j;
    m->exports = alloc(m, n, sizeof(Export));
    for (i = 0; i < n; i++) {
        Export* e = &m->exports[i];
        rd_name(m, r, &e->off, &e->len);
        e->kind = rd_u8(m, r);
        e->index = rd_u32(m, r);
        e->hash = hash(m->bytes + e->off, e->len, 2166136261u);
        for (j = 0; j < i; j++) {
            if (m->exports[j].hash == e->hash && m->exports[j].len == e->len && same(m->bytes + m->exports[j].off, m->bytes + e->off, e->len)) fail(m, "duplicate export name");
        }
        switch (e->kind) {
        case 0: if (e->index >= m->nfuncs) fail(m, "unknown function"); break;
        case 1: if (e->index >= (uint32_t)m->has_table) fail(m, "unknown table"); break;
        case 2:
            if (e->index >= (uint32_t)m->has_mem) fail(m, "unknown memory");
            if (e->len == 6 && memcmp(m->bytes + e->off, "memory", 6) == 0) m->mem_exported = 1;
            break;
        case 3: if (e->index >= m->nglobals) fail(m, "unknown global"); break;
        case 4: fail(m, "exceptions are not supported");
        default: fail(m, "invalid export kind");
        }
        m->nexports = i + 1;
    }
}

static void sec_start(M* m, Rd* r) {
    uint32_t f = rd_u32(m, r);
    if (f >= m->nfuncs) fail(m, "unknown function");
    if (m->funcs[f].np || m->funcs[f].nr) fail(m, "start function must have no parameters or results");
    m->start = f;
}

static void sec_elem(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_SEGMENTS, "element segments"), i, j;
    m->elems = alloc(m, n, sizeof(Elem));
    for (i = 0; i < n; i++) {
        uint32_t flags = rd_u32(m, r), offset = 0, cnt;
        int active, exprs;
        if (flags > 7) fail(m, "invalid element segment");
        active = !(flags & 1);
        exprs = (flags & 4) != 0;
        if (active && (flags & 2) && rd_u32(m, r) != 0) fail(m, "unknown table");
        if (active) {
            if (!m->has_table) fail(m, "unknown table");
            offset = const_expr(m, r, WASM_I32).u32;
        }
        if (flags & 3) {
            uint8_t k = rd_u8(m, r);
            if (exprs ? k != 0x70 : k != 0x00) fail(m, "invalid element kind");
        }
        cnt = rd_count(m, r, NONE, "elements");
        if (active) {
            Elem* e = &m->elems[m->nelems++];
            e->offset = offset;
            e->count = cnt;
            e->first = m->neitems;
            RESERVE(m, m->eitems, m->capeitems, (uint64_t)m->neitems + cnt, MAX_CODE, "too many elements");
        }
        for (j = 0; j < cnt; j++) {
            uint32_t item;
            if (exprs) {
                uint8_t op = rd_u8(m, r);
                if (op == 0xD2) {
                    item = rd_u32(m, r);
                    if (item >= m->nfuncs) fail(m, "unknown function");
                    item++;
                } else if (op == 0xD0) {
                    if (rd_u8(m, r) != 0x70) fail(m, "type mismatch");
                    item = 0;
                } else {
                    fail(m, "constant expression required");
                }
                if (rd_u8(m, r) != 0x0B) fail(m, "constant expression required");
            } else {
                item = rd_u32(m, r);
                if (item >= m->nfuncs) fail(m, "unknown function");
                item++;
            }
            if (active) m->eitems[m->neitems++] = item;
        }
    }
}

static void sec_datacount(M* m, Rd* r) {
    m->datacount = rd_u32(m, r);
    if (m->datacount > MAX_SEGMENTS) fail(m, "too many data segments");
    m->has_datacount = 1;
}

static void sec_data(M* m, Rd* r) {
    uint32_t n = rd_count(m, r, MAX_SEGMENTS, "data segments"), i;
    if (m->has_datacount && n != m->datacount) fail(m, "data count and data section have inconsistent lengths");
    m->seen_data = 1;
    m->data = alloc(m, n, sizeof(Data));
    for (i = 0; i < n; i++) {
        Data* d = &m->data[i];
        uint32_t flags = rd_u32(m, r);
        const uint8_t* p;
        if (flags > 2) fail(m, "invalid data segment");
        if (flags == 2 && rd_u32(m, r) != 0) fail(m, "multiple memories are not supported");
        d->active = flags != 1;
        if (d->active) {
            if (!m->has_mem) fail(m, "unknown memory");
            d->offset = const_expr(m, r, WASM_I32).u32;
        }
        d->len = rd_u32(m, r);
        p = take(m, r, d->len);
        d->off = (uint32_t)(p - m->bytes);
        m->ndata = i + 1;
    }
}

static void emit(M* m, uint32_t w) {
    RESERVE(m, m->code, m->capcode, (uint64_t)m->ncode + 1, MAX_CODE, "module too large");
    m->code[m->ncode++] = w;
}

static Ctrl* top(M* m) { return &m->ctrls[m->nctrls - 1]; }

static void toil(M* m, uint32_t n) {
    if ((m->toil += n) < 1u << 20) return;
    m->toil = 0;
    if (m->limits.stopped && m->limits.stopped(m->limits.opaque)) fail(m, "stopped");
}

static void push(M* m, uint8_t t) {
    toil(m, 1);
    RESERVE(m, m->vals, m->capvals, (uint64_t)m->nvals + 1, MAX_CODE, "function too large");
    m->vals[m->nvals++] = t;
    if (m->nvals > m->maxh) m->maxh = m->nvals;
}

static uint8_t pop(M* m) {
    Ctrl* c = top(m);
    toil(m, 1);
    if (m->nvals == c->height) {
        if (c->unreachable) return 0;
        fail(m, "type mismatch");
    }
    return m->vals[--m->nvals];
}

static uint8_t pope(M* m, uint8_t want) {
    uint8_t t = pop(m);
    if (t && want && t != want) fail(m, "type mismatch");
    return t ? t : want;
}

static uint8_t peek(M* m, uint32_t j) {
    Ctrl* c = top(m);
    if ((uint64_t)j >= (uint64_t)m->nvals - c->height) {
        if (c->unreachable) return 0;
        fail(m, "type mismatch");
    }
    return m->vals[m->nvals - 1 - j];
}

static void unreachable(M* m) {
    Ctrl* c = top(m);
    m->nvals = c->height;
    c->unreachable = 1;
}

static void push_ctrl(M* m, uint8_t kind, const uint8_t* pt, uint32_t np, const uint8_t* rt, uint32_t nr) {
    Ctrl* c;
    uint32_t i;
    for (i = np; i-- > 0;) pope(m, pt[i]);
    RESERVE(m, m->ctrls, m->capctrls, (uint64_t)m->nctrls + 1, MAX_NESTING, "blocks nested too deeply");
    c = &m->ctrls[m->nctrls++];
    c->kind = kind;
    c->pt = pt;
    c->np = np;
    c->rt = rt;
    c->nr = nr;
    c->height = m->nvals;
    c->unreachable = 0;
    c->start = m->ncode;
    c->patch = NONE;
    c->els = NONE;
    for (i = 0; i < np; i++) push(m, pt[i]);
}

static void pop_results(M* m, Ctrl* c) {
    uint32_t i;
    for (i = c->nr; i-- > 0;) pope(m, c->rt[i]);
    if (m->nvals != c->height) fail(m, "type mismatch");
}

static Ctrl* label(M* m, uint32_t depth, const uint8_t** lt, uint32_t* n) {
    Ctrl* c;
    if (depth >= m->nctrls) fail(m, "unknown label");
    c = &m->ctrls[m->nctrls - 1 - depth];
    if (c->kind == 0x03) { *lt = c->pt; *n = c->np; }
    else { *lt = c->rt; *n = c->nr; }
    return c;
}

static void target(M* m, Ctrl* c) {
    if (c->kind == 0x03) {
        emit(m, c->start);
    } else {
        emit(m, c->patch);
        c->patch = m->ncode - 1;
    }
}

static void emit_br(M* m, Ctrl* c, uint32_t arity, uint32_t height, uint32_t jmp, uint32_t br) {
    if ((uint64_t)c->height + arity == height) {
        emit(m, jmp);
        target(m, c);
    } else {
        emit(m, br);
        target(m, c);
        emit(m, m->nlocals + c->height);
        emit(m, arity);
    }
}

static void blocktype(M* m, Rd* r, const uint8_t** pt, uint32_t* np, const uint8_t** rt, uint32_t* nr) {
    uint8_t b;
    int64_t x;
    if (r->p >= r->end) fail(m, "unexpected end");
    b = *r->p;
    *pt = *rt = NULL;
    *np = *nr = 0;
    if (b == 0x40) { r->p++; return; }
    if (b >= WASM_F64 && b <= WASM_I32) {
        r->p++;
        *rt = &VT[WASM_I32 - b];
        *nr = 1;
        return;
    }
    if (b == 0x7B) fail(m, "SIMD is not supported");
    x = (int64_t)leb(m, r, 33, 1);
    if (x < 0) fail(m, "invalid block type");
    if (x >= (int64_t)m->ntypes) fail(m, "unknown type");
    *np = m->types[x].np;
    *nr = m->types[x].nr;
    *pt = m->tbytes + m->types[x].off;
    *rt = *pt + *np;
}

static const struct { uint16_t lo, hi; uint8_t a, b, r; } SIG[] = {
    { 0x45, 0x45, WASM_I32, 0, WASM_I32 }, { 0x46, 0x4F, WASM_I32, WASM_I32, WASM_I32 },
    { 0x50, 0x50, WASM_I64, 0, WASM_I32 }, { 0x51, 0x5A, WASM_I64, WASM_I64, WASM_I32 },
    { 0x5B, 0x60, WASM_F32, WASM_F32, WASM_I32 }, { 0x61, 0x66, WASM_F64, WASM_F64, WASM_I32 },
    { 0x67, 0x69, WASM_I32, 0, WASM_I32 }, { 0x6A, 0x78, WASM_I32, WASM_I32, WASM_I32 },
    { 0x79, 0x7B, WASM_I64, 0, WASM_I64 }, { 0x7C, 0x8A, WASM_I64, WASM_I64, WASM_I64 },
    { 0x8B, 0x91, WASM_F32, 0, WASM_F32 }, { 0x92, 0x98, WASM_F32, WASM_F32, WASM_F32 },
    { 0x99, 0x9F, WASM_F64, 0, WASM_F64 }, { 0xA0, 0xA6, WASM_F64, WASM_F64, WASM_F64 },
    { 0xA7, 0xA7, WASM_I64, 0, WASM_I32 }, { 0xA8, 0xA9, WASM_F32, 0, WASM_I32 },
    { 0xAA, 0xAB, WASM_F64, 0, WASM_I32 }, { 0xAC, 0xAD, WASM_I32, 0, WASM_I64 },
    { 0xAE, 0xAF, WASM_F32, 0, WASM_I64 }, { 0xB0, 0xB1, WASM_F64, 0, WASM_I64 },
    { 0xB2, 0xB3, WASM_I32, 0, WASM_F32 }, { 0xB4, 0xB5, WASM_I64, 0, WASM_F32 },
    { 0xB6, 0xB6, WASM_F64, 0, WASM_F32 }, { 0xB7, 0xB8, WASM_I32, 0, WASM_F64 },
    { 0xB9, 0xBA, WASM_I64, 0, WASM_F64 }, { 0xBB, 0xBB, WASM_F32, 0, WASM_F64 },
    { 0xBC, 0xBC, WASM_F32, 0, WASM_I32 }, { 0xBD, 0xBD, WASM_F64, 0, WASM_I64 },
    { 0xBE, 0xBE, WASM_I32, 0, WASM_F32 }, { 0xBF, 0xBF, WASM_I64, 0, WASM_F64 },
    { 0xC0, 0xC1, WASM_I32, 0, WASM_I32 }, { 0xC2, 0xC4, WASM_I64, 0, WASM_I64 },
    { 0x100, 0x101, WASM_F32, 0, WASM_I32 }, { 0x102, 0x103, WASM_F64, 0, WASM_I32 },
    { 0x104, 0x105, WASM_F32, 0, WASM_I64 }, { 0x106, 0x107, WASM_F64, 0, WASM_I64 },
};

static void numeric(M* m, uint32_t op) {
    uint32_t i;
    for (i = 0; i < sizeof SIG / sizeof SIG[0]; i++) {
        if (op >= SIG[i].lo && op <= SIG[i].hi) {
            if (SIG[i].b) pope(m, SIG[i].b);
            pope(m, SIG[i].a);
            push(m, SIG[i].r);
            emit(m, op);
            return;
        }
    }
    fail(m, "unknown instruction 0x%02x", (unsigned)op);
}

static const uint8_t MEMT[23] = { WASM_I32, WASM_I64, WASM_F32, WASM_F64, WASM_I32, WASM_I32, WASM_I32, WASM_I32,
    WASM_I64, WASM_I64, WASM_I64, WASM_I64, WASM_I64, WASM_I64, WASM_I32, WASM_I64, WASM_F32, WASM_F64,
    WASM_I32, WASM_I32, WASM_I64, WASM_I64, WASM_I64 };
static const uint8_t MEMA[23] = { 2, 3, 2, 3, 0, 0, 1, 1, 0, 0, 1, 1, 2, 2, 2, 3, 2, 3, 0, 1, 0, 1, 2 };

static void need_mem(M* m) {
    if (!m->has_mem) fail(m, "unknown memory");
}

static void zero_byte(M* m, Rd* r) {
    if (rd_u8(m, r) != 0) fail(m, "multiple memories are not supported");
}

static void need_data(M* m, uint32_t seg) {
    if (!m->has_datacount) fail(m, "data count section required");
    if (seg >= m->datacount) fail(m, "unknown data segment");
}

static void op_misc(M* m, Rd* r) {
    uint32_t sub = rd_u32(m, r), seg;
    if (sub <= 7) {
        numeric(m, 0x100 + sub);
        return;
    }
    switch (sub) {
    case 8:
        seg = rd_u32(m, r);
        zero_byte(m, r);
        need_data(m, seg);
        need_mem(m);
        pope(m, WASM_I32); pope(m, WASM_I32); pope(m, WASM_I32);
        emit(m, 0x108); emit(m, seg);
        m->n_bulk++;
        break;
    case 9:
        seg = rd_u32(m, r);
        need_data(m, seg);
        emit(m, 0x109); emit(m, seg);
        m->n_bulk++;
        break;
    case 10:
        zero_byte(m, r);
        zero_byte(m, r);
        need_mem(m);
        pope(m, WASM_I32); pope(m, WASM_I32); pope(m, WASM_I32);
        emit(m, 0x10A);
        m->n_bulk++;
        break;
    case 11:
        zero_byte(m, r);
        need_mem(m);
        pope(m, WASM_I32); pope(m, WASM_I32); pope(m, WASM_I32);
        emit(m, 0x10B);
        m->n_bulk++;
        break;
    case 12: case 13: case 14: case 15: case 16: case 17:
        fail(m, "table instructions are not supported");
    default:
        fail(m, "unknown instruction 0xfc %u", (unsigned)sub);
    }
}

static void op(M* m, Rd* r, const Type* ft) {
    uint8_t code = rd_u8(m, r);
    const uint8_t *pt, *rt, *lt;
    uint32_t np, nr, n, i, x, y, h;
    Ctrl* c;
    uint8_t t, t2;
    switch (code) {
    case 0x00: emit(m, 0x00); unreachable(m); break;
    case 0x01: break;
    case 0x02: case 0x03: case 0x04:
        blocktype(m, r, &pt, &np, &rt, &nr);
        if (code == 0x04) {
            pope(m, WASM_I32);
            emit(m, X_IF);
            emit(m, NONE);
        }
        push_ctrl(m, code, pt, np, rt, nr);
        if (code == 0x04) top(m)->els = m->ncode - 1;
        if (code == 0x03) m->n_loop++;
        break;
    case 0x05:
        c = top(m);
        if (c->kind != 0x04) fail(m, "else without if");
        pop_results(m, c);
        emit(m, X_JMP);
        emit(m, c->patch);
        c->patch = m->ncode - 1;
        m->code[c->els] = m->ncode;
        c->els = NONE;
        c->kind = 0x05;
        c->unreachable = 0;
        for (i = 0; i < c->np; i++) push(m, c->pt[i]);
        break;
    case 0x0B: {
        Ctrl e;
        c = top(m);
        pop_results(m, c);
        e = *c;
        m->nctrls--;
        if (e.kind == 0x04) {
            if (e.np != e.nr || !same(e.pt, e.rt, e.np)) fail(m, "type mismatch");
            m->code[e.els] = m->ncode;
        }
        for (x = e.patch; x != NONE; x = y) {
            y = m->code[x];
            m->code[x] = m->ncode;
        }
        if (m->nctrls == 0) {
            emit(m, X_RETURN);
            return;
        }
        for (i = 0; i < e.nr; i++) push(m, e.rt[i]);
        break;
    }
    case 0x0C:
        c = label(m, rd_u32(m, r), &lt, &n);
        h = m->nvals;
        for (i = n; i-- > 0;) pope(m, lt[i]);
        emit_br(m, c, n, h, X_JMP, X_BR);
        unreachable(m);
        break;
    case 0x0D:
        c = label(m, rd_u32(m, r), &lt, &n);
        pope(m, WASM_I32);
        h = m->nvals;
        for (i = n; i-- > 0;) pope(m, lt[i]);
        emit_br(m, c, n, h, X_BRIF_JMP, X_BRIF);
        for (i = 0; i < n; i++) push(m, lt[i]);
        break;
    case 0x0E: {
        uint32_t arity = NONE, k;
        n = rd_count(m, r, NONE, "branch targets");
        pope(m, WASM_I32);
        emit(m, X_BR_TABLE);
        emit(m, n);
        for (k = 0; k <= n; k++) {
            uint32_t ln;
            c = label(m, rd_u32(m, r), &lt, &ln);
            toil(m, ln);
            if (arity == NONE) arity = ln;
            else if (ln != arity) fail(m, "type mismatch");
            for (i = 0; i < ln; i++) {
                t = peek(m, i);
                if (t && t != lt[ln - 1 - i]) fail(m, "type mismatch");
            }
            target(m, c);
            emit(m, m->nlocals + c->height);
            emit(m, ln);
        }
        for (i = 0; i < arity; i++) pop(m);
        unreachable(m);
        break;
    }
    case 0x0F:
        for (i = ft->nr; i-- > 0;) pope(m, m->tbytes[ft->off + ft->np + i]);
        emit(m, X_RETURN);
        unreachable(m);
        break;
    case 0x10: {
        const Func* f;
        x = rd_u32(m, r);
        if (x >= m->nfuncs) fail(m, "unknown function");
        f = &m->funcs[x];
        pt = m->tbytes + m->types[f->type].off;
        for (i = f->np; i-- > 0;) pope(m, pt[i]);
        for (i = 0; i < f->nr; i++) push(m, pt[f->np + i]);
        emit(m, X_CALL);
        emit(m, x);
        m->n_call++;
        break;
    }
    case 0x11: {
        const Type* ty;
        x = rd_u32(m, r);
        if (x >= m->ntypes) fail(m, "unknown type");
        if (rd_u32(m, r) != 0 || !m->has_table) fail(m, "unknown table");
        ty = &m->types[x];
        pt = m->tbytes + ty->off;
        pope(m, WASM_I32);
        for (i = ty->np; i-- > 0;) pope(m, pt[i]);
        for (i = 0; i < ty->nr; i++) push(m, pt[ty->np + i]);
        emit(m, X_CALL_INDIRECT);
        emit(m, ty->canon);
        m->n_call_indirect++;
        break;
    }
    case 0x1A:
        pop(m);
        emit(m, X_DROP);
        break;
    case 0x1B:
        pope(m, WASM_I32);
        t = pop(m);
        t2 = pop(m);
        if (t && t2 && t != t2) fail(m, "type mismatch");
        push(m, t ? t : t2);
        emit(m, X_SELECT);
        break;
    case 0x1C:
        if (rd_u32(m, r) != 1) fail(m, "invalid result arity");
        t = valtype(m, r);
        pope(m, WASM_I32);
        pope(m, t);
        pope(m, t);
        push(m, t);
        emit(m, X_SELECT);
        break;
    case 0x20: case 0x21: case 0x22:
        x = rd_u32(m, r);
        if (x >= m->nlocals) fail(m, "unknown local");
        t = m->ltypes[x];
        if (code != 0x20) pope(m, t);
        if (code != 0x21) push(m, t);
        emit(m, code);
        emit(m, x);
        break;
    case 0x23: case 0x24:
        x = rd_u32(m, r);
        if (x >= m->nglobals) fail(m, "unknown global");
        t = m->globals[x].type;
        if (code == 0x24) {
            if (!m->globals[x].mut) fail(m, "global is immutable");
            pope(m, t);
        } else {
            push(m, t);
        }
        emit(m, code);
        emit(m, x);
        break;
    case 0x28: case 0x29: case 0x2A: case 0x2B: case 0x2C: case 0x2D: case 0x2E: case 0x2F:
    case 0x30: case 0x31: case 0x32: case 0x33: case 0x34: case 0x35: case 0x36: case 0x37:
    case 0x38: case 0x39: case 0x3A: case 0x3B: case 0x3C: case 0x3D: case 0x3E: {
        uint32_t align, offset, k = code - 0x28u;
        need_mem(m);
        align = rd_u32(m, r);
        if (align & 0x40) fail(m, "multiple memories are not supported");
        if (align > MEMA[k]) fail(m, "alignment must not be larger than natural");
        offset = rd_u32(m, r);
        if (code < 0x36) {
            pope(m, WASM_I32);
            push(m, MEMT[k]);
        } else {
            pope(m, MEMT[k]);
            pope(m, WASM_I32);
        }
        emit(m, code);
        emit(m, offset);
        break;
    }
    case 0x3F:
        zero_byte(m, r);
        need_mem(m);
        push(m, WASM_I32);
        emit(m, code);
        break;
    case 0x40:
        zero_byte(m, r);
        need_mem(m);
        pope(m, WASM_I32);
        push(m, WASM_I32);
        emit(m, code);
        m->n_grow++;
        break;
    case 0x41:
        emit(m, code);
        emit(m, (uint32_t)leb(m, r, 32, 1));
        push(m, WASM_I32);
        break;
    case 0x42: {
        uint64_t v = leb(m, r, 64, 1);
        emit(m, code);
        emit(m, (uint32_t)v);
        emit(m, (uint32_t)(v >> 32));
        push(m, WASM_I64);
        break;
    }
    case 0x43: {
        uint32_t v;
        memcpy(&v, take(m, r, 4), 4);
        emit(m, code);
        emit(m, v);
        push(m, WASM_F32);
        break;
    }
    case 0x44: {
        uint64_t v;
        memcpy(&v, take(m, r, 8), 8);
        emit(m, code);
        emit(m, (uint32_t)v);
        emit(m, (uint32_t)(v >> 32));
        push(m, WASM_F64);
        break;
    }
    case 0xFC: op_misc(m, r); break;
    case 0xFD: fail(m, "SIMD is not supported");
    case 0xFE: fail(m, "threads are not supported");
    case 0xFB: fail(m, "GC is not supported");
    case 0x06: case 0x07: case 0x08: case 0x09: case 0x0A: case 0x18: case 0x19: case 0x1F:
        fail(m, "exceptions are not supported");
    case 0x12: case 0x13: case 0x15:
        fail(m, "tail calls are not supported");
    case 0x14:
        fail(m, "function references are not supported");
    case 0x25: case 0x26: case 0xD0: case 0xD1: case 0xD2: case 0xD3: case 0xD4: case 0xD5: case 0xD6:
        fail(m, "reference types are not supported");
    default:
        if (code >= 0x45 && code <= 0xC4) numeric(m, code);
        else fail(m, "unknown instruction 0x%02x", (unsigned)code);
    }
}

static void compile(M* m, uint32_t fi, Rd* r) {
    Func* f = &m->funcs[fi];
    const Type* t = &m->types[f->type];
    uint32_t nl = t->np, groups, g;
    if (!m->ltypes) m->ltypes = alloc(m, MAX_LOCALS + MAX_PARAMS, 1);
    if (t->np) memcpy(m->ltypes, m->tbytes + t->off, t->np);
    groups = rd_count(m, r, MAX_LOCALS, "locals");
    for (g = 0; g < groups; g++) {
        uint32_t c = rd_u32(m, r);
        uint8_t vt = valtype(m, r);
        if ((uint64_t)nl + c > MAX_LOCALS || (m->total_locals += c) > MAX_CODE) fail(m, "too many locals");
        memset(m->ltypes + nl, vt, c);
        nl += c;
    }
    m->nlocals = nl;
    f->nlocals = nl;
    f->code = m->ncode;
    m->nvals = 0;
    m->nctrls = 0;
    m->maxh = 0;
    push_ctrl(m, 0x02, NULL, 0, m->tbytes + t->off + t->np, t->nr);
    while (m->nctrls) op(m, r, t);
    if ((uint64_t)nl + m->maxh > MAX_STACK) fail(m, "function too large");
    f->frame = nl + m->maxh;
}

static void sec_code(M* m, Rd* r) {
    uint32_t n = rd_u32(m, r), i;
    if (n != m->nfuncs - m->nimports) fail(m, "function and code section have inconsistent lengths");
    m->seen_code = 1;
    for (i = 0; i < n; i++) {
        uint32_t size = rd_u32(m, r);
        Rd b;
        b.p = take(m, r, size);
        b.end = b.p + size;
        m->code_bytes += size;
        compile(m, m->nimports + i, &b);
        if (b.p != b.end) fail(m, "section size mismatch");
        m->defined++;
    }
}

static void parse(M* m) {
    static const int8_t rank[13] = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 10 };
    static const uint8_t magic[8] = { 0, 'a', 's', 'm', 1, 0, 0, 0 };
    Rd r;
    int last = 0;
    if (m->length < 8 || memcmp(m->bytes, magic, 4) != 0) fail(m, "not a WebAssembly module");
    if (memcmp(m->bytes + 4, magic + 4, 4) != 0) fail(m, "unsupported WebAssembly version");
    r.p = m->bytes + 8;
    r.end = m->bytes + m->length;
    while (r.p < r.end) {
        uint8_t id = rd_u8(m, &r);
        uint32_t size = rd_u32(m, &r);
        Rd s;
        s.p = take(m, &r, size);
        s.end = s.p + size;
        if (id == 0) {
            uint32_t off, len;
            rd_name(m, &s, &off, &len);
            continue;
        }
        if (id == 13) fail(m, "exceptions are not supported");
        if (id > 12) fail(m, "malformed section id");
        if (rank[id] <= last) fail(m, "unexpected section");
        last = rank[id];
        switch (id) {
        case 1: sec_type(m, &s); break;
        case 2: sec_import(m, &s); break;
        case 3: sec_func(m, &s); break;
        case 4: sec_table(m, &s); break;
        case 5: sec_mem(m, &s); break;
        case 6: sec_global(m, &s); break;
        case 7: sec_export(m, &s); break;
        case 8: sec_start(m, &s); break;
        case 9: sec_elem(m, &s); break;
        case 10: sec_code(m, &s); break;
        case 11: sec_data(m, &s); break;
        default: sec_datacount(m, &s); break;
        }
        if (s.p != s.end) fail(m, "section size mismatch");
    }
    if (!m->seen_code && m->nfuncs != m->nimports) fail(m, "function and code section have inconsistent lengths");
    if (m->has_datacount && !m->seen_data && m->datacount) fail(m, "data count and data section have inconsistent lengths");
    if (m->import_err[0]) fail(m, "%s", m->import_err);
}

static int load(M* m, const uint8_t* bytes, size_t length) {
    m->start = NONE;
    if (length > MAX_MODULE) {
        snprintf(m->err, sizeof m->err, "module too large");
        return -1;
    }
    if (!bytes && length) {
        snprintf(m->err, sizeof m->err, "not a WebAssembly module");
        return -1;
    }
    m->bytes = malloc(length ? length : 1);
    if (!m->bytes) {
        snprintf(m->err, sizeof m->err, "out of memory");
        return -1;
    }
    if (length) memcpy(m->bytes, bytes, length);
    m->length = (uint32_t)length;
    if (setjmp(m->jb)) return -1;
    parse(m);
    return 0;
}

static int grow_stack(M* m, uint64_t need) {
    uint64_t c = m->cap ? m->cap : 1024;
    Val* s;
    if (need > MAX_STACK) return -1;
    while (c < need) c *= 2;
    if (c > MAX_STACK) c = MAX_STACK;
    if (c <= m->cap) return 0;
    s = realloc(m->stack, (size_t)c * sizeof(Val));
    if (!s) return -1;
    m->stack = s;
    m->cap = (uint32_t)c;
    return 0;
}

static void charge(M* m, int64_t n) {
    if (*m->fuel <= 0) fail(m, "the tool ran too long");
    *m->fuel -= n;
    if (*m->fuel <= 0) fail(m, "the tool ran too long");
}

static void setup(M* m) {
    uint32_t i;
    uint64_t limit = m->limits.max_memory / 65536;
    free(m->vals); m->vals = NULL;
    free(m->ctrls); m->ctrls = NULL;
    free(m->ltypes); m->ltypes = NULL;
    if (limit > MAX_PAGES) limit = MAX_PAGES;
    if (m->has_mem) {
        uint64_t max = m->mem_has_max ? m->mem_max : MAX_PAGES;
        if (max > limit) max = limit;
        if (m->mem_min > max) fail(m, "memory too large");
        m->max_pages = (uint32_t)max;
        m->pages = m->mem_min;
        m->mem_size = (uint64_t)m->pages * 65536;
        if (m->mem_size > SIZE_MAX) fail(m, "memory too large");
        if (m->mem_size) {
            m->mem = calloc(1, (size_t)m->mem_size);
            if (!m->mem) fail(m, "out of memory");
        }
    }
    m->table = alloc(m, m->table_size, sizeof(uint32_t));
    for (i = 0; i < m->nelems; i++) {
        const Elem* e = &m->elems[i];
        if ((uint64_t)e->offset + e->count > m->table_size) fail(m, "out of bounds table access");
        if (e->count) memcpy(m->table + e->offset, m->eitems + e->first, (size_t)e->count * sizeof(uint32_t));
        charge(m, (int64_t)e->count + 1);
    }
    for (i = 0; i < m->ndata; i++) {
        Data* d = &m->data[i];
        if (!d->active) continue;
        if ((uint64_t)d->offset + d->len > m->mem_size) fail(m, "out of bounds memory access");
        if (d->len) memcpy(m->mem + d->offset, m->bytes + d->off, d->len);
        d->dropped = 1;
        charge(m, (int64_t)(d->len >> 6) + 1);
    }
    m->frames = alloc(m, MAX_DEPTH, sizeof(Frame));
    if (grow_stack(m, 1024)) fail(m, "out of memory");
}

static int prepare(M* m) {
    if (setjmp(m->jb)) return -1;
    setup(m);
    return 0;
}

static int refuel(M* m, int64_t* left) {
    int64_t f = *m->fuel, real, take;
    if (f <= 0 || f + *left <= 0) {
        *m->fuel = f <= 0 ? f : f + *left;
        *left = 0;
        return T_FUEL;
    }
    real = f + *left;
    *left = 0;
    if (m->limits.stopped && m->limits.stopped(m->limits.opaque)) {
        *m->fuel = real;
        return T_STOP;
    }
    take = real < POLL ? real : POLL;
    *m->fuel = real - take;
    *left = take;
    return 0;
}

static int host(M* m, int id, Val* a) {
    switch (id) {
    case 0: a[0].f64 = sin(a[0].f64); break;
    case 1: a[0].f64 = cos(a[0].f64); break;
    case 2: a[0].f64 = tan(a[0].f64); break;
    case 3: a[0].f64 = asin(a[0].f64); break;
    case 4: a[0].f64 = acos(a[0].f64); break;
    case 5: a[0].f64 = atan(a[0].f64); break;
    case 6: a[0].f64 = atan2(a[0].f64, a[1].f64); break;
    case 7: a[0].f64 = exp(a[0].f64); break;
    case 8: a[0].f64 = log(a[0].f64); break;
    case 9: a[0].f64 = pow(a[0].f64, a[1].f64); break;
    case 10: a[0].f64 = fmod(a[0].f64, a[1].f64); break;
    case 11: a[0].f32 = sinf(a[0].f32); break;
    case 12: a[0].f32 = cosf(a[0].f32); break;
    case 13: a[0].f32 = tanf(a[0].f32); break;
    case 14: a[0].f32 = atan2f(a[0].f32, a[1].f32); break;
    case 15: a[0].f32 = expf(a[0].f32); break;
    case 16: a[0].f32 = logf(a[0].f32); break;
    case 17: a[0].f32 = powf(a[0].f32, a[1].f32); break;
    case 18: a[0].f32 = fmodf(a[0].f32, a[1].f32); break;
    case H_PRINT: {
        uint32_t p = a[0].u32, n = a[1].u32;
        if ((uint64_t)p + n > m->mem_size) return T_MEM;
        if (n > MAX_PRINT) n = MAX_PRINT;
        *m->fuel -= n >> 4;
        if (n && m->limits.print) m->limits.print(m->limits.opaque, (const char*)m->mem + p, n);
        break;
    }
    default: return T_UNREACHABLE;
    }
    return 0;
}

static int grow_mem(M* m, uint32_t delta) {
    uint64_t pages = (uint64_t)m->pages + delta, size = pages * 65536;
    uint8_t* p;
    if (pages > m->max_pages) return -1;
    if (delta == 0) return 0;
    p = realloc(m->mem, (size_t)size);
    if (!p) return -1;
    memset(p + m->mem_size, 0, (size_t)(size - m->mem_size));
    m->mem = p;
    m->mem_size = size;
    m->pages = (uint32_t)pages;
    return 0;
}

static uint32_t clz32(uint32_t x) { uint32_t n = 0; if (!x) return 32; while (!(x & 0x80000000u)) { x <<= 1; n++; } return n; }
static uint32_t ctz32(uint32_t x) { uint32_t n = 0; if (!x) return 32; while (!(x & 1)) { x >>= 1; n++; } return n; }
static uint32_t pop32(uint32_t x) { uint32_t n = 0; while (x) { x &= x - 1; n++; } return n; }
static uint64_t clz64(uint64_t x) { uint64_t n = 0; if (!x) return 64; while (!(x & 0x8000000000000000ull)) { x <<= 1; n++; } return n; }
static uint64_t ctz64(uint64_t x) { uint64_t n = 0; if (!x) return 64; while (!(x & 1)) { x >>= 1; n++; } return n; }
static uint64_t pop64(uint64_t x) { uint64_t n = 0; while (x) { x &= x - 1; n++; } return n; }
static int32_t sar32(int32_t a, uint32_t n) { return a < 0 ? ~(~a >> n) : a >> n; }
static int64_t sar64(int64_t a, uint64_t n) { return a < 0 ? ~(~a >> n) : a >> n; }
static uint32_t rotl32(uint32_t x, uint32_t n) { n &= 31; return n ? (x << n) | (x >> (32 - n)) : x; }
static uint32_t rotr32(uint32_t x, uint32_t n) { n &= 31; return n ? (x >> n) | (x << (32 - n)) : x; }
static uint64_t rotl64(uint64_t x, uint64_t n) { n &= 63; return n ? (x << n) | (x >> (64 - n)) : x; }
static uint64_t rotr64(uint64_t x, uint64_t n) { n &= 63; return n ? (x >> n) | (x << (64 - n)) : x; }

static float fmin32(float a, float b) {
    if (a != a || b != b) return a + b;
    if (a == 0 && b == 0) return signbit(a) ? a : b;
    return a < b ? a : b;
}
static float fmax32(float a, float b) {
    if (a != a || b != b) return a + b;
    if (a == 0 && b == 0) return signbit(a) ? b : a;
    return a > b ? a : b;
}
static double fmin64(double a, double b) {
    if (a != a || b != b) return a + b;
    if (a == 0 && b == 0) return signbit(a) ? a : b;
    return a < b ? a : b;
}
static double fmax64(double a, double b) {
    if (a != a || b != b) return a + b;
    if (a == 0 && b == 0) return signbit(a) ? b : a;
    return a > b ? a : b;
}

static int trunc_check(double x, double lo, double hi) {
    if (x != x) return T_CONV;
    if (!(x > lo && x < hi)) return T_OVERFLOW;
    return 0;
}

#define LO_I32 -2147483649.0
#define HI_I32 2147483648.0
#define HI_U32 4294967296.0
#define LO_I64 -9223372036854777856.0
#define HI_I64 9223372036854775808.0
#define HI_U64 18446744073709551616.0

static int32_t sat_i32(double x) { if (x != x) return 0; if (x <= LO_I32) return INT32_MIN; if (x >= HI_I32) return INT32_MAX; return (int32_t)x; }
static uint32_t sat_u32(double x) { if (x != x || x <= -1.0) return 0; if (x >= HI_U32) return UINT32_MAX; return (uint32_t)x; }
static int64_t sat_i64(double x) { if (x != x) return 0; if (x <= LO_I64) return INT64_MIN; if (x >= HI_I64) return INT64_MAX; return (int64_t)x; }
static uint64_t sat_u64(double x) { if (x != x || x <= -1.0) return 0; if (x >= HI_U64) return UINT64_MAX; return (uint64_t)x; }

#define BRANCH(e) do { \
    Val* d_ = fp + (e)[1]; \
    uint32_t a_ = (e)[2]; \
    if (a_ && d_ != sp - a_) memmove(d_, sp - a_, (size_t)a_ * sizeof(Val)); \
    left -= a_ >> 3; \
    sp = d_ + a_; \
    pc = (e)[0]; \
} while (0)

#define LOAD(n) uint64_t ea = (uint64_t)sp[-1].u32 + code[pc++]; if (ea + (n) > msize) goto oob
#define STORE(n) uint64_t ea = (uint64_t)sp[-2].u32 + code[pc++]; if (ea + (n) > msize) goto oob
#define CMP(f, o) sp--; sp[-1].u32 = sp[-1].f o sp[0].f; break
#define BIN(f, o) sp--; sp[-1].f = sp[-1].f o sp[0].f; break
#define UN(f, e) sp[-1].f = e; break
#define TRUNC(src, lo, hi, dst, ty) \
    if ((trap = trunc_check((double)sp[-1].src, lo, hi)) != 0) goto out; \
    sp[-1].dst = (ty)sp[-1].src; break

static int exec(M* m, uint32_t entry) {
    const uint32_t* code = m->code;
    Func* f = &m->funcs[entry];
    Val *st, *fp, *sp;
    uint8_t* mem = m->mem;
    uint64_t msize = m->mem_size;
    uint32_t pc, depth = 0, cur = entry, callee = 0;
    int64_t left = 0;
    int trap = 0;
    if (f->frame > m->cap && grow_stack(m, f->frame)) return T_STACK;
    st = m->stack;
    fp = st;
    if (f->nlocals > f->np) memset(fp + f->np, 0, (size_t)(f->nlocals - f->np) * sizeof(Val));
    sp = fp + f->nlocals;
    pc = f->code;
    for (;;) {
        if (--left < 0 && (trap = refuel(m, &left)) != 0) goto out;
        switch (code[pc++]) {
        case 0x00: trap = T_UNREACHABLE; goto out;
        case X_JMP: pc = code[pc]; break;
        case X_BR: { const uint32_t* e = code + pc; BRANCH(e); break; }
        case X_BRIF_JMP: if ((--sp)->u32) pc = code[pc]; else pc++; break;
        case X_BRIF: if ((--sp)->u32) { const uint32_t* e = code + pc; BRANCH(e); } else pc += 3; break;
        case X_BR_TABLE: {
            uint32_t n = code[pc], i = (--sp)->u32;
            const uint32_t* e;
            if (i > n) i = n;
            e = code + pc + 1 + 3 * (size_t)i;
            BRANCH(e);
            break;
        }
        case X_IF: if ((--sp)->u32) pc++; else pc = code[pc]; break;
        case X_RETURN: {
            uint32_t nr = f->nr;
            const Frame* fr;
            if (nr && fp != sp - nr) memmove(fp, sp - nr, (size_t)nr * sizeof(Val));
            left -= nr >> 3;
            sp = fp + nr;
            if (depth == 0) goto out;
            fr = &m->frames[--depth];
            cur = fr->func;
            f = &m->funcs[cur];
            pc = fr->pc;
            fp = st + fr->fp;
            break;
        }
        case X_CALL: callee = code[pc++]; goto call;
        case X_CALL_INDIRECT: {
            uint32_t want = code[pc++], i = (--sp)->u32, e;
            if (i >= m->table_size) { trap = T_UNDEF; goto out; }
            e = m->table[i];
            if (!e) { trap = T_UNINIT; goto out; }
            callee = e - 1;
            if (m->types[m->funcs[callee].type].canon != want) { trap = T_SIG; goto out; }
            goto call;
        }
        case X_DROP: sp--; break;
        case X_SELECT: sp -= 2; if (!sp[1].u32) sp[-1] = sp[0]; break;
        case 0x20: *sp++ = fp[code[pc++]]; break;
        case 0x21: fp[code[pc++]] = *--sp; break;
        case 0x22: fp[code[pc++]] = sp[-1]; break;
        case 0x23: *sp++ = m->globals[code[pc++]].v; break;
        case 0x24: m->globals[code[pc++]].v = *--sp; break;
        case 0x28: { LOAD(4); { uint32_t v; memcpy(&v, mem + ea, 4); sp[-1].u32 = v; } break; }
        case 0x29: { LOAD(8); { uint64_t v; memcpy(&v, mem + ea, 8); sp[-1].u64 = v; } break; }
        case 0x2A: { LOAD(4); { float v; memcpy(&v, mem + ea, 4); sp[-1].f32 = v; } break; }
        case 0x2B: { LOAD(8); { double v; memcpy(&v, mem + ea, 8); sp[-1].f64 = v; } break; }
        case 0x2C: { LOAD(1); sp[-1].i32 = (int8_t)mem[ea]; break; }
        case 0x2D: { LOAD(1); sp[-1].u32 = mem[ea]; break; }
        case 0x2E: { LOAD(2); { int16_t v; memcpy(&v, mem + ea, 2); sp[-1].i32 = v; } break; }
        case 0x2F: { LOAD(2); { uint16_t v; memcpy(&v, mem + ea, 2); sp[-1].u32 = v; } break; }
        case 0x30: { LOAD(1); sp[-1].i64 = (int8_t)mem[ea]; break; }
        case 0x31: { LOAD(1); sp[-1].u64 = mem[ea]; break; }
        case 0x32: { LOAD(2); { int16_t v; memcpy(&v, mem + ea, 2); sp[-1].i64 = v; } break; }
        case 0x33: { LOAD(2); { uint16_t v; memcpy(&v, mem + ea, 2); sp[-1].u64 = v; } break; }
        case 0x34: { LOAD(4); { int32_t v; memcpy(&v, mem + ea, 4); sp[-1].i64 = v; } break; }
        case 0x35: { LOAD(4); { uint32_t v; memcpy(&v, mem + ea, 4); sp[-1].u64 = v; } break; }
        case 0x36: { STORE(4); memcpy(mem + ea, &sp[-1].u32, 4); sp -= 2; break; }
        case 0x37: { STORE(8); memcpy(mem + ea, &sp[-1].u64, 8); sp -= 2; break; }
        case 0x38: { STORE(4); memcpy(mem + ea, &sp[-1].f32, 4); sp -= 2; break; }
        case 0x39: { STORE(8); memcpy(mem + ea, &sp[-1].f64, 8); sp -= 2; break; }
        case 0x3A: { STORE(1); mem[ea] = (uint8_t)sp[-1].u32; sp -= 2; break; }
        case 0x3B: { STORE(2); { uint16_t v = (uint16_t)sp[-1].u32; memcpy(mem + ea, &v, 2); } sp -= 2; break; }
        case 0x3C: { STORE(1); mem[ea] = (uint8_t)sp[-1].u64; sp -= 2; break; }
        case 0x3D: { STORE(2); { uint16_t v = (uint16_t)sp[-1].u64; memcpy(mem + ea, &v, 2); } sp -= 2; break; }
        case 0x3E: { STORE(4); { uint32_t v = (uint32_t)sp[-1].u64; memcpy(mem + ea, &v, 4); } sp -= 2; break; }
        case 0x3F: (sp++)->u32 = m->pages; break;
        case 0x40: {
            uint32_t d = sp[-1].u32, old = m->pages;
            if (grow_mem(m, d) == 0) {
                sp[-1].u32 = old;
                left -= (int64_t)d << 10;
                mem = m->mem;
                msize = m->mem_size;
            } else {
                sp[-1].i32 = -1;
            }
            break;
        }
        case 0x41: (sp++)->u32 = code[pc++]; break;
        case 0x42: (sp++)->u64 = code[pc] | (uint64_t)code[pc + 1] << 32; pc += 2; break;
        case 0x43: { uint32_t b = code[pc++]; float v; memcpy(&v, &b, 4); (sp++)->f32 = v; break; }
        case 0x44: { uint64_t b = code[pc] | (uint64_t)code[pc + 1] << 32; double v; memcpy(&v, &b, 8); pc += 2; (sp++)->f64 = v; break; }
        case 0x45: UN(u32, sp[-1].u32 == 0);
        case 0x46: CMP(u32, ==);
        case 0x47: CMP(u32, !=);
        case 0x48: CMP(i32, <);
        case 0x49: CMP(u32, <);
        case 0x4A: CMP(i32, >);
        case 0x4B: CMP(u32, >);
        case 0x4C: CMP(i32, <=);
        case 0x4D: CMP(u32, <=);
        case 0x4E: CMP(i32, >=);
        case 0x4F: CMP(u32, >=);
        case 0x50: sp[-1].u32 = sp[-1].u64 == 0; break;
        case 0x51: CMP(u64, ==);
        case 0x52: CMP(u64, !=);
        case 0x53: CMP(i64, <);
        case 0x54: CMP(u64, <);
        case 0x55: CMP(i64, >);
        case 0x56: CMP(u64, >);
        case 0x57: CMP(i64, <=);
        case 0x58: CMP(u64, <=);
        case 0x59: CMP(i64, >=);
        case 0x5A: CMP(u64, >=);
        case 0x5B: CMP(f32, ==);
        case 0x5C: CMP(f32, !=);
        case 0x5D: CMP(f32, <);
        case 0x5E: CMP(f32, >);
        case 0x5F: CMP(f32, <=);
        case 0x60: CMP(f32, >=);
        case 0x61: CMP(f64, ==);
        case 0x62: CMP(f64, !=);
        case 0x63: CMP(f64, <);
        case 0x64: CMP(f64, >);
        case 0x65: CMP(f64, <=);
        case 0x66: CMP(f64, >=);
        case 0x67: UN(u32, clz32(sp[-1].u32));
        case 0x68: UN(u32, ctz32(sp[-1].u32));
        case 0x69: UN(u32, pop32(sp[-1].u32));
        case 0x6A: BIN(u32, +);
        case 0x6B: BIN(u32, -);
        case 0x6C: BIN(u32, *);
        case 0x6D:
            sp--;
            if (sp[0].i32 == 0) { trap = T_DIV0; goto out; }
            if (sp[0].i32 == -1 && sp[-1].i32 == INT32_MIN) { trap = T_OVERFLOW; goto out; }
            sp[-1].i32 /= sp[0].i32;
            break;
        case 0x6E:
            sp--;
            if (sp[0].u32 == 0) { trap = T_DIV0; goto out; }
            sp[-1].u32 /= sp[0].u32;
            break;
        case 0x6F:
            sp--;
            if (sp[0].i32 == 0) { trap = T_DIV0; goto out; }
            sp[-1].i32 = sp[0].i32 == -1 ? 0 : sp[-1].i32 % sp[0].i32;
            break;
        case 0x70:
            sp--;
            if (sp[0].u32 == 0) { trap = T_DIV0; goto out; }
            sp[-1].u32 %= sp[0].u32;
            break;
        case 0x71: BIN(u32, &);
        case 0x72: BIN(u32, |);
        case 0x73: BIN(u32, ^);
        case 0x74: sp--; sp[-1].u32 <<= (sp[0].u32 & 31); break;
        case 0x75: sp--; sp[-1].i32 = sar32(sp[-1].i32, sp[0].u32 & 31); break;
        case 0x76: sp--; sp[-1].u32 >>= (sp[0].u32 & 31); break;
        case 0x77: sp--; sp[-1].u32 = rotl32(sp[-1].u32, sp[0].u32); break;
        case 0x78: sp--; sp[-1].u32 = rotr32(sp[-1].u32, sp[0].u32); break;
        case 0x79: UN(u64, clz64(sp[-1].u64));
        case 0x7A: UN(u64, ctz64(sp[-1].u64));
        case 0x7B: UN(u64, pop64(sp[-1].u64));
        case 0x7C: BIN(u64, +);
        case 0x7D: BIN(u64, -);
        case 0x7E: BIN(u64, *);
        case 0x7F:
            sp--;
            if (sp[0].i64 == 0) { trap = T_DIV0; goto out; }
            if (sp[0].i64 == -1 && sp[-1].i64 == INT64_MIN) { trap = T_OVERFLOW; goto out; }
            sp[-1].i64 /= sp[0].i64;
            break;
        case 0x80:
            sp--;
            if (sp[0].u64 == 0) { trap = T_DIV0; goto out; }
            sp[-1].u64 /= sp[0].u64;
            break;
        case 0x81:
            sp--;
            if (sp[0].i64 == 0) { trap = T_DIV0; goto out; }
            sp[-1].i64 = sp[0].i64 == -1 ? 0 : sp[-1].i64 % sp[0].i64;
            break;
        case 0x82:
            sp--;
            if (sp[0].u64 == 0) { trap = T_DIV0; goto out; }
            sp[-1].u64 %= sp[0].u64;
            break;
        case 0x83: BIN(u64, &);
        case 0x84: BIN(u64, |);
        case 0x85: BIN(u64, ^);
        case 0x86: sp--; sp[-1].u64 <<= (sp[0].u64 & 63); break;
        case 0x87: sp--; sp[-1].i64 = sar64(sp[-1].i64, sp[0].u64 & 63); break;
        case 0x88: sp--; sp[-1].u64 >>= (sp[0].u64 & 63); break;
        case 0x89: sp--; sp[-1].u64 = rotl64(sp[-1].u64, sp[0].u64); break;
        case 0x8A: sp--; sp[-1].u64 = rotr64(sp[-1].u64, sp[0].u64); break;
        case 0x8B: sp[-1].u32 &= 0x7FFFFFFFu; break;
        case 0x8C: sp[-1].u32 ^= 0x80000000u; break;
        case 0x8D: UN(f32, ceilf(sp[-1].f32));
        case 0x8E: UN(f32, floorf(sp[-1].f32));
        case 0x8F: UN(f32, truncf(sp[-1].f32));
        case 0x90: UN(f32, nearbyintf(sp[-1].f32));
        case 0x91: UN(f32, sqrtf(sp[-1].f32));
        case 0x92: BIN(f32, +);
        case 0x93: BIN(f32, -);
        case 0x94: BIN(f32, *);
        case 0x95: BIN(f32, /);
        case 0x96: sp--; sp[-1].f32 = fmin32(sp[-1].f32, sp[0].f32); break;
        case 0x97: sp--; sp[-1].f32 = fmax32(sp[-1].f32, sp[0].f32); break;
        case 0x98: sp--; sp[-1].u32 = (sp[-1].u32 & 0x7FFFFFFFu) | (sp[0].u32 & 0x80000000u); break;
        case 0x99: sp[-1].u64 &= 0x7FFFFFFFFFFFFFFFull; break;
        case 0x9A: sp[-1].u64 ^= 0x8000000000000000ull; break;
        case 0x9B: UN(f64, ceil(sp[-1].f64));
        case 0x9C: UN(f64, floor(sp[-1].f64));
        case 0x9D: UN(f64, trunc(sp[-1].f64));
        case 0x9E: UN(f64, nearbyint(sp[-1].f64));
        case 0x9F: UN(f64, sqrt(sp[-1].f64));
        case 0xA0: BIN(f64, +);
        case 0xA1: BIN(f64, -);
        case 0xA2: BIN(f64, *);
        case 0xA3: BIN(f64, /);
        case 0xA4: sp--; sp[-1].f64 = fmin64(sp[-1].f64, sp[0].f64); break;
        case 0xA5: sp--; sp[-1].f64 = fmax64(sp[-1].f64, sp[0].f64); break;
        case 0xA6: sp--; sp[-1].u64 = (sp[-1].u64 & 0x7FFFFFFFFFFFFFFFull) | (sp[0].u64 & 0x8000000000000000ull); break;
        case 0xA7: UN(u32, (uint32_t)sp[-1].u64);
        case 0xA8: TRUNC(f32, LO_I32, HI_I32, i32, int32_t);
        case 0xA9: TRUNC(f32, -1.0, HI_U32, u32, uint32_t);
        case 0xAA: TRUNC(f64, LO_I32, HI_I32, i32, int32_t);
        case 0xAB: TRUNC(f64, -1.0, HI_U32, u32, uint32_t);
        case 0xAC: UN(i64, sp[-1].i32);
        case 0xAD: UN(u64, sp[-1].u32);
        case 0xAE: TRUNC(f32, LO_I64, HI_I64, i64, int64_t);
        case 0xAF: TRUNC(f32, -1.0, HI_U64, u64, uint64_t);
        case 0xB0: TRUNC(f64, LO_I64, HI_I64, i64, int64_t);
        case 0xB1: TRUNC(f64, -1.0, HI_U64, u64, uint64_t);
        case 0xB2: UN(f32, (float)sp[-1].i32);
        case 0xB3: UN(f32, (float)sp[-1].u32);
        case 0xB4: UN(f32, (float)sp[-1].i64);
        case 0xB5: UN(f32, (float)sp[-1].u64);
        case 0xB6: UN(f32, (float)sp[-1].f64);
        case 0xB7: UN(f64, (double)sp[-1].i32);
        case 0xB8: UN(f64, (double)sp[-1].u32);
        case 0xB9: UN(f64, (double)sp[-1].i64);
        case 0xBA: UN(f64, (double)sp[-1].u64);
        case 0xBB: UN(f64, (double)sp[-1].f32);
        case 0xBC: case 0xBD: case 0xBE: case 0xBF: break;
        case 0xC0: UN(i32, (int8_t)sp[-1].u32);
        case 0xC1: UN(i32, (int16_t)sp[-1].u32);
        case 0xC2: UN(i64, (int8_t)sp[-1].u64);
        case 0xC3: UN(i64, (int16_t)sp[-1].u64);
        case 0xC4: UN(i64, (int32_t)sp[-1].u64);
        case 0x100: UN(i32, sat_i32(sp[-1].f32));
        case 0x101: UN(u32, sat_u32(sp[-1].f32));
        case 0x102: UN(i32, sat_i32(sp[-1].f64));
        case 0x103: UN(u32, sat_u32(sp[-1].f64));
        case 0x104: UN(i64, sat_i64(sp[-1].f32));
        case 0x105: UN(u64, sat_u64(sp[-1].f32));
        case 0x106: UN(i64, sat_i64(sp[-1].f64));
        case 0x107: UN(u64, sat_u64(sp[-1].f64));
        case 0x108: {
            const Data* d = &m->data[code[pc++]];
            uint32_t n = sp[-1].u32, s = sp[-2].u32, t = sp[-3].u32, len = d->dropped ? 0 : d->len;
            sp -= 3;
            if ((uint64_t)s + n > len || (uint64_t)t + n > msize) goto oob;
            if (n) memcpy(mem + t, m->bytes + d->off + s, n);
            left -= n >> 6;
            break;
        }
        case 0x109: m->data[code[pc++]].dropped = 1; break;
        case 0x10A: {
            uint32_t n = sp[-1].u32, s = sp[-2].u32, t = sp[-3].u32;
            sp -= 3;
            if ((uint64_t)s + n > msize || (uint64_t)t + n > msize) goto oob;
            if (n) memmove(mem + t, mem + s, n);
            left -= n >> 6;
            break;
        }
        case 0x10B: {
            uint32_t n = sp[-1].u32, v = sp[-2].u32, t = sp[-3].u32;
            sp -= 3;
            if ((uint64_t)t + n > msize) goto oob;
            if (n) memset(mem + t, (int)(uint8_t)v, n);
            left -= n >> 6;
            break;
        }
        default: trap = T_UNREACHABLE; goto out;
        }
        continue;
    call: {
            Func* g = &m->funcs[callee];
            Val* nfp = sp - g->np;
            uint64_t need;
            if (g->host >= 0) {
                if ((trap = host(m, g->host, nfp)) != 0) goto out;
                sp = nfp + g->nr;
                continue;
            }
            if (depth + 1 >= MAX_DEPTH) { trap = T_STACK; goto out; }
            need = (uint64_t)(nfp - st) + g->frame;
            if (need > m->cap) {
                size_t ofp = (size_t)(fp - st), onfp = (size_t)(nfp - st);
                if (grow_stack(m, need)) { trap = T_STACK; goto out; }
                st = m->stack;
                fp = st + ofp;
                nfp = st + onfp;
            }
            m->frames[depth].func = cur;
            m->frames[depth].pc = pc;
            m->frames[depth].fp = (uint32_t)(fp - st);
            depth++;
            if (g->nlocals > g->np) {
                memset(nfp + g->np, 0, (size_t)(g->nlocals - g->np) * sizeof(Val));
                left -= (g->nlocals - g->np) >> 3;
            }
            fp = nfp;
            sp = nfp + g->nlocals;
            f = g;
            cur = callee;
            pc = g->code;
        }
    }
oob:
    trap = T_MEM;
out:
    *m->fuel += left;
    return trap;
}

static int invoke(M* m, uint32_t fidx, Val* io) {
    const Func* f = &m->funcs[fidx];
    int trap;
    if (m->busy) return T_BUSY;
    if (m->cap < f->np + 1 && grow_stack(m, f->np + 1)) return T_OOM;
    if (f->np) memcpy(m->stack, io, (size_t)f->np * sizeof(Val));
    m->busy = 1;
    if (f->host >= 0) {
        if (*m->fuel <= 0) trap = T_FUEL;
        else {
            --*m->fuel;
            trap = host(m, f->host, m->stack);
        }
    } else {
        trap = exec(m, fidx);
    }
    m->busy = 0;
    if (!trap && f->nr) memcpy(io, m->stack, (size_t)f->nr * sizeof(Val));
    return trap;
}

void wasm_free(WasmInstance* m) {
    if (!m) return;
    free(m->bytes);
    free(m->types);
    free(m->tbytes);
    free(m->imports);
    free(m->funcs);
    free(m->globals);
    free(m->exports);
    free(m->data);
    free(m->elems);
    free(m->eitems);
    free(m->table);
    free(m->code);
    free(m->vals);
    free(m->ctrls);
    free(m->ltypes);
    free(m->mem);
    free(m->stack);
    free(m->frames);
    free(m);
}

WasmInstance* wasm_instantiate(const uint8_t* bytes, size_t length, const ToolWasmLimits* limits, char* error, size_t error_size) {
    M* m;
    if (!limits) { set_error(error, error_size, "missing limits"); return NULL; }
    if (limits->instances_left) {
        if (*limits->instances_left <= 0) { set_error(error, error_size, "too many WebAssembly modules"); return NULL; }
        --*limits->instances_left;
    }
    m = calloc(1, sizeof *m);
    if (!m) { set_error(error, error_size, "out of memory"); return NULL; }
    m->limits = *limits;
    m->own_fuel = INT64_MAX;
    m->fuel = limits->fuel ? limits->fuel : &m->own_fuel;
    if (load(m, bytes, length) || prepare(m)) {
        set_error(error, error_size, m->err);
        wasm_free(m);
        return NULL;
    }
    if (m->start != NONE) {
        Val io[1];
        int trap = invoke(m, m->start, io);
        if (trap) {
            set_error(error, error_size, TRAPS[trap]);
            wasm_free(m);
            return NULL;
        }
    }
    return m;
}

static int find_export(const M* m, const char* name, size_t len, uint32_t* fidx) {
    uint32_t i;
    for (i = 0; i < m->nexports; i++) {
        const Export* e = &m->exports[i];
        if (e->kind == 0 && e->len == len && same(m->bytes + e->off, (const uint8_t*)name, e->len)) {
            *fidx = e->index;
            return 1;
        }
    }
    return 0;
}

static const uint8_t* params(const M* m, uint32_t fidx) {
    return m->tbytes + m->types[m->funcs[fidx].type].off;
}

int wasm_call(WasmInstance* m, const char* name, const WasmValue* args, int argc, WasmValue* results, int max_results, int* result_count, char* error, size_t error_size) {
    uint32_t fi, i, n;
    const Func* f;
    const uint8_t* pt;
    Val* io;
    int trap;
    if (result_count) *result_count = 0;
    if (!m || !name || argc < 0 || (argc && !args)) return set_error(error, error_size, "invalid arguments");
    if (!find_export(m, name, strlen(name), &fi)) {
        if (error && error_size) snprintf(error, error_size, "unknown export: %.64s", name);
        return -1;
    }
    f = &m->funcs[fi];
    pt = params(m, fi);
    if ((uint32_t)argc != f->np) return set_error(error, error_size, "wrong number of arguments");
    if (max_results < 0 || f->nr > (uint32_t)max_results || (f->nr && !results)) return set_error(error, error_size, "too many results");
    n = f->np > f->nr ? f->np : f->nr;
    io = malloc((size_t)(n + 1) * sizeof(Val));
    if (!io) return set_error(error, error_size, "out of memory");
    for (i = 0; i < f->np; i++) {
        if (args[i].type != pt[i]) {
            free(io);
            return set_error(error, error_size, "wrong argument type");
        }
        switch (pt[i]) {
        case WASM_I32: io[i].i32 = args[i].v.i32; break;
        case WASM_I64: io[i].i64 = args[i].v.i64; break;
        case WASM_F32: io[i].f32 = args[i].v.f32; break;
        default: io[i].f64 = args[i].v.f64; break;
        }
    }
    trap = invoke(m, fi, io);
    if (trap) {
        free(io);
        return set_error(error, error_size, TRAPS[trap]);
    }
    for (i = 0; i < f->nr; i++) {
        uint8_t t = pt[f->np + i];
        results[i].type = t;
        switch (t) {
        case WASM_I32: results[i].v.i32 = io[i].i32; break;
        case WASM_I64: results[i].v.i64 = io[i].i64; break;
        case WASM_F32: results[i].v.f32 = io[i].f32; break;
        default: results[i].v.f64 = io[i].f64; break;
        }
    }
    if (result_count) *result_count = (int)f->nr;
    free(io);
    return 0;
}

uint8_t* wasm_memory(WasmInstance* m, uint32_t* size) {
    if (!m || !m->mem_exported) {
        if (size) *size = 0;
        return NULL;
    }
    if (size) *size = (uint32_t)m->mem_size;
    return m->mem;
}

typedef struct { char* p; size_t n, cap; int bad; } Str;

static void put(Str* s, const char* t, size_t n) {
    if (s->bad) return;
    if (s->n + n + 1 > s->cap) {
        size_t c = s->cap ? s->cap : 256;
        char* q;
        while (c < s->n + n + 1) c *= 2;
        q = realloc(s->p, c);
        if (!q) { s->bad = 1; return; }
        s->p = q;
        s->cap = c;
    }
    memcpy(s->p + s->n, t, n);
    s->n += n;
    s->p[s->n] = 0;
}

static void puts_(Str* s, const char* t) { put(s, t, strlen(t)); }

static void putq(Str* s, const uint8_t* t, size_t n) {
    size_t i;
    put(s, "\"", 1);
    for (i = 0; i < n; i++) {
        char b[8];
        if (t[i] == '"' || t[i] == '\\') { b[0] = '\\'; b[1] = (char)t[i]; put(s, b, 2); }
        else if (t[i] < 0x20) { snprintf(b, sizeof b, "\\u%04x", t[i]); put(s, b, 6); }
        else put(s, (const char*)t + i, 1);
    }
    put(s, "\"", 1);
}

static void putn(Str* s, uint64_t v) {
    char b[32];
    snprintf(b, sizeof b, "%llu", (unsigned long long)v);
    puts_(s, b);
}

int wasm_inventory(const uint8_t* bytes, size_t length, char* out, size_t out_size) {
    M* m = calloc(1, sizeof *m);
    Str s;
    uint32_t i;
    int bad, first = 1, rc = -1;
    if (!m) return -1;
    memset(&s, 0, sizeof s);
    bad = load(m, bytes, length);
    puts_(&s, "{\"imports\":[");
    for (i = 0; i < m->nimports_all; i++) {
        const Import* im = &m->imports[i];
        size_t n = (size_t)im->mlen + im->nlen + 1;
        uint8_t* t = malloc(n);
        if (!t) { s.bad = 1; break; }
        memcpy(t, m->bytes + im->moff, im->mlen);
        t[im->mlen] = '.';
        memcpy(t + im->mlen + 1, m->bytes + im->noff, im->nlen);
        if (i) put(&s, ",", 1);
        putq(&s, t, n);
        free(t);
    }
    puts_(&s, "],\"exports\":[");
    for (i = 0; i < m->nexports; i++) {
        const Export* e = &m->exports[i];
        if (e->kind != 0) continue;
        if (!first) put(&s, ",", 1);
        first = 0;
        putq(&s, m->bytes + e->off, e->len);
    }
    puts_(&s, "],\"memory\":");
    if (m->has_mem) {
        puts_(&s, "{\"min\":");
        putn(&s, m->mem_min);
        puts_(&s, ",\"max\":");
        if (m->mem_has_max) putn(&s, m->mem_max);
        else puts_(&s, "null");
        puts_(&s, "}");
    } else {
        puts_(&s, "null");
    }
    puts_(&s, ",\"functions\":");
    putn(&s, m->defined);
    puts_(&s, ",\"codeBytes\":");
    putn(&s, m->code_bytes);
    puts_(&s, ",\"ops\":{\"loop\":");
    putn(&s, m->n_loop);
    puts_(&s, ",\"call\":");
    putn(&s, m->n_call);
    puts_(&s, ",\"call_indirect\":");
    putn(&s, m->n_call_indirect);
    puts_(&s, ",\"memory.grow\":");
    putn(&s, m->n_grow);
    puts_(&s, ",\"bulk\":");
    putn(&s, m->n_bulk);
    puts_(&s, "},\"error\":");
    if (bad) putq(&s, (const uint8_t*)m->err, strlen(m->err));
    else puts_(&s, "null");
    puts_(&s, "}");
    if (!s.bad && out && s.n < out_size) {
        memcpy(out, s.p, s.n + 1);
        rc = 0;
    } else if (out && out_size) {
        out[0] = 0;
    }
    free(s.p);
    wasm_free(m);
    return rc;
}

static void js_finalizer(JSRuntime* rt, JSValueConst val) {
    (void)rt;
    wasm_free(JS_GetOpaque(val, JS_GetClassID(val)));
}

static JSClassID js_class(JSContext* ctx) {
    JSRuntime* rt = JS_GetRuntime(ctx);
    JSAtom want = JS_NewAtom(ctx, CLASS_NAME);
    JSClassID found = 0, id;
    int misses = 0;
    if (want == JS_ATOM_NULL) return 0;
    for (id = 1; !found && misses < 256 && id < 65536; id++) {
        JSAtom a;
        if (!JS_IsRegisteredClass(rt, id)) { misses++; continue; }
        misses = 0;
        a = JS_GetClassName(rt, id);
        if (a == want) found = id;
        if (a != JS_ATOM_NULL) JS_FreeAtom(ctx, a);
    }
    JS_FreeAtom(ctx, want);
    if (!found) {
        JSClassDef def;
        memset(&def, 0, sizeof def);
        def.class_name = CLASS_NAME;
        def.finalizer = js_finalizer;
        JS_NewClassID(rt, &found);
        if (JS_NewClass(rt, found, &def) < 0) {
            JS_ThrowOutOfMemory(ctx);
            return 0;
        }
    }
    return found;
}

static M* js_inst(JSValueConst* data) {
    return JS_GetOpaque(data[0], JS_GetClassID(data[0]));
}

static JSValue js_fail(JSContext* ctx, const char* text) {
    return JS_ThrowPlainError(ctx, "WebAssembly: %s", text);
}

static int js_index(JSContext* ctx, JSValueConst v, double max, uint32_t* out, const char* what) {
    double d;
    if (JS_ToFloat64(ctx, &d, v)) return -1;
    if (!(d >= 0 && d <= max) || d != floor(d)) {
        JS_ThrowPlainError(ctx, "WebAssembly: bad %s", what);
        return -1;
    }
    *out = (uint32_t)d;
    return 0;
}

static JSValue js_value(JSContext* ctx, uint8_t t, Val v) {
    switch (t) {
    case WASM_I32: return JS_NewInt32(ctx, v.i32);
    case WASM_I64: return JS_NewInt64(ctx, v.i64);
    case WASM_F32: return JS_NewFloat64(ctx, (double)v.f32);
    default: return JS_NewFloat64(ctx, v.f64);
    }
}

static JSValue js_call(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic, JSValueConst* data) {
    M* m = js_inst(data);
    size_t len;
    const char* name;
    uint32_t fi, i, n;
    const Func* f;
    const uint8_t* pt;
    Val* io;
    int trap;
    JSValue res;
    (void)this_val;
    (void)magic;
    if (!m) return js_fail(ctx, "bad module");
    name = JS_ToCStringLen(ctx, &len, argv[0]);
    if (!name) return JS_EXCEPTION;
    if (!find_export(m, name, len, &fi)) {
        res = JS_ThrowPlainError(ctx, "WebAssembly: unknown export: %.*s", (int)clip((const uint8_t*)name, (uint32_t)(len > 64 ? 65 : len)), name);
        JS_FreeCString(ctx, name);
        return res;
    }
    JS_FreeCString(ctx, name);
    f = &m->funcs[fi];
    pt = params(m, fi);
    if (argc < 1 || (uint32_t)(argc - 1) != f->np) return js_fail(ctx, "wrong number of arguments");
    n = f->np > f->nr ? f->np : f->nr;
    io = js_malloc(ctx, (size_t)(n + 1) * sizeof(Val));
    if (!io) return JS_EXCEPTION;
    for (i = 0; i < f->np; i++) {
        JSValueConst a = argv[i + 1];
        int err = 0;
        switch (pt[i]) {
        case WASM_I32: err = JS_ToInt32(ctx, &io[i].i32, a); break;
        case WASM_I64:
            if (JS_IsBigInt(a)) {
                err = JS_ToBigInt64(ctx, &io[i].i64, a);
            } else {
                double d;
                err = JS_ToFloat64(ctx, &d, a);
                if (!err && (!(d >= -9007199254740991.0 && d <= 9007199254740991.0) || d != floor(d))) {
                    js_fail(ctx, "i64 arguments must be safe integers or BigInts");
                    err = -1;
                }
                if (!err) io[i].i64 = (int64_t)d;
            }
            break;
        case WASM_F32: {
            double d;
            err = JS_ToFloat64(ctx, &d, a);
            io[i].f32 = (float)d;
            break;
        }
        default: err = JS_ToFloat64(ctx, &io[i].f64, a); break;
        }
        if (err) {
            js_free(ctx, io);
            return JS_EXCEPTION;
        }
    }
    trap = invoke(m, fi, io);
    if (trap) {
        js_free(ctx, io);
        return js_fail(ctx, TRAPS[trap]);
    }
    if (f->nr == 0) res = JS_UNDEFINED;
    else if (f->nr == 1) res = js_value(ctx, pt[f->np], io[0]);
    else {
        res = JS_NewArray(ctx);
        for (i = 0; i < f->nr && !JS_IsException(res); i++) {
            if (JS_DefinePropertyValueUint32(ctx, res, i, js_value(ctx, pt[f->np + i], io[i]), JS_PROP_C_W_E) < 0) {
                JS_FreeValue(ctx, res);
                res = JS_EXCEPTION;
            }
        }
    }
    js_free(ctx, io);
    return res;
}

static const char* const MTYPES[8] = { "u8", "i8", "u16", "i16", "u32", "i32", "f32", "f64" };
static const uint8_t MSIZES[8] = { 1, 1, 2, 2, 4, 4, 4, 8 };

static int js_mtype(JSContext* ctx, JSValueConst v) {
    const char* s = JS_ToCString(ctx, v);
    int i, found = -1;
    if (!s) return -1;
    for (i = 0; i < 8; i++) if (strcmp(s, MTYPES[i]) == 0) found = i;
    JS_FreeCString(ctx, s);
    if (found < 0) js_fail(ctx, "unknown memory type");
    return found;
}

static JSValue js_read(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic, JSValueConst* data) {
    M* m = js_inst(data);
    uint32_t ptr, count, i;
    int ty;
    JSValue arr;
    (void)this_val;
    (void)argc;
    (void)magic;
    if (!m) return js_fail(ctx, "bad module");
    if ((ty = js_mtype(ctx, argv[0])) < 0) return JS_EXCEPTION;
    if (js_index(ctx, argv[1], 4294967295.0, &ptr, "pointer") || js_index(ctx, argv[2], MAX_JS_COUNT, &count, "count")) return JS_EXCEPTION;
    if (!m->mem_exported) return js_fail(ctx, "the module has no exported memory");
    if ((uint64_t)ptr + (uint64_t)count * MSIZES[ty] > m->mem_size) return js_fail(ctx, TRAPS[T_MEM]);
    arr = JS_NewArray(ctx);
    if (JS_IsException(arr)) return arr;
    for (i = 0; i < count; i++) {
        uint64_t ea = (uint64_t)ptr + (uint64_t)i * MSIZES[ty];
        const uint8_t* p;
        JSValue v;
        if (ea + MSIZES[ty] > m->mem_size) {
            JS_FreeValue(ctx, arr);
            return js_fail(ctx, TRAPS[T_MEM]);
        }
        p = m->mem + ea;
        switch (ty) {
        case 0: v = JS_NewInt32(ctx, p[0]); break;
        case 1: v = JS_NewInt32(ctx, (int8_t)p[0]); break;
        case 2: { uint16_t x; memcpy(&x, p, 2); v = JS_NewInt32(ctx, x); break; }
        case 3: { int16_t x; memcpy(&x, p, 2); v = JS_NewInt32(ctx, x); break; }
        case 4: { uint32_t x; memcpy(&x, p, 4); v = JS_NewInt64(ctx, x); break; }
        case 5: { int32_t x; memcpy(&x, p, 4); v = JS_NewInt32(ctx, x); break; }
        case 6: { float x; memcpy(&x, p, 4); v = JS_NewFloat64(ctx, (double)x); break; }
        default: { double x; memcpy(&x, p, 8); v = JS_NewFloat64(ctx, x); break; }
        }
        if (JS_DefinePropertyValueUint32(ctx, arr, i, v, JS_PROP_C_W_E) < 0) {
            JS_FreeValue(ctx, arr);
            return JS_EXCEPTION;
        }
    }
    return arr;
}

static JSValue js_write(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic, JSValueConst* data) {
    M* m = js_inst(data);
    uint32_t ptr, i;
    int64_t count;
    int ty;
    (void)this_val;
    (void)argc;
    (void)magic;
    if (!m) return js_fail(ctx, "bad module");
    if ((ty = js_mtype(ctx, argv[0])) < 0) return JS_EXCEPTION;
    if (js_index(ctx, argv[1], 4294967295.0, &ptr, "pointer")) return JS_EXCEPTION;
    if (!JS_IsArray(argv[2]) && JS_GetTypedArrayType(argv[2]) < 0) return js_fail(ctx, "values must be an array or a typed array");
    if (JS_GetLength(ctx, argv[2], &count)) return JS_EXCEPTION;
    if (count < 0 || count > MAX_JS_COUNT) return js_fail(ctx, "bad count");
    if (!m->mem_exported) return js_fail(ctx, "the module has no exported memory");
    if ((uint64_t)ptr + (uint64_t)count * MSIZES[ty] > m->mem_size) return js_fail(ctx, TRAPS[T_MEM]);
    for (i = 0; i < (uint32_t)count; i++) {
        JSValue v = JS_GetPropertyUint32(ctx, argv[2], i);
        uint64_t ea = (uint64_t)ptr + (uint64_t)i * MSIZES[ty];
        double d = 0;
        int32_t n = 0;
        int err;
        if (JS_IsException(v)) return v;
        err = ty < 6 ? JS_ToInt32(ctx, &n, v) : JS_ToFloat64(ctx, &d, v);
        JS_FreeValue(ctx, v);
        if (err) return JS_EXCEPTION;
        if (!m->mem_exported || ea + MSIZES[ty] > m->mem_size) return js_fail(ctx, TRAPS[T_MEM]);
        switch (ty) {
        case 0: case 1: m->mem[ea] = (uint8_t)n; break;
        case 2: case 3: { uint16_t x = (uint16_t)n; memcpy(m->mem + ea, &x, 2); break; }
        case 4: case 5: memcpy(m->mem + ea, &n, 4); break;
        case 6: { float x = (float)d; memcpy(m->mem + ea, &x, 4); break; }
        default: memcpy(m->mem + ea, &d, 8); break;
        }
    }
    return JS_UNDEFINED;
}

static JSValue js_text(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic, JSValueConst* data) {
    M* m = js_inst(data);
    uint32_t ptr, len;
    (void)this_val;
    (void)argc;
    (void)magic;
    if (!m) return js_fail(ctx, "bad module");
    if (js_index(ctx, argv[0], 4294967295.0, &ptr, "pointer") || js_index(ctx, argv[1], MAX_JS_COUNT, &len, "length")) return JS_EXCEPTION;
    if (!m->mem_exported) return js_fail(ctx, "the module has no exported memory");
    if ((uint64_t)ptr + len > m->mem_size) return js_fail(ctx, TRAPS[T_MEM]);
    if (len == 0) return JS_NewStringLen(ctx, "", 0);
    return JS_NewStringLen(ctx, (const char*)m->mem + ptr, len);
}

static JSValue js_answer_error(JSContext* ctx, char* answer, size_t size) {
    char text[300];
    size_t n = size > 1 ? size - 1 : 0;
    if (n >= sizeof text) n = sizeof text - 1;
    if (n) memcpy(text, answer + 1, n);
    text[n] = 0;
    free(answer);
    return js_fail(ctx, n ? text : "the app could not answer");
}

static JSValue js_read_file(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic, JSValueConst* data) {
    M* m = js_inst(data);
    uint32_t ptr;
    size_t handle_length = 0, size = 0;
    const char* handle;
    char* answer;
    (void)this_val;
    (void)argc;
    (void)magic;
    if (!m) return js_fail(ctx, "bad module");
    if (!m->limits.exchange) return js_fail(ctx, "files are not available here");
    if (js_index(ctx, argv[1], 4294967295.0, &ptr, "pointer")) return JS_EXCEPTION;
    if (!m->mem_exported) return js_fail(ctx, "the module has no exported memory");
    handle = JS_ToCStringLen(ctx, &handle_length, argv[0]);
    if (!handle) return JS_EXCEPTION;
    answer = m->limits.exchange(m->limits.opaque, TOOL_READ_FILE, handle, handle_length, &size);
    JS_FreeCString(ctx, handle);
    if (!answer || size < 1) {
        free(answer);
        return js_fail(ctx, "the app could not answer");
    }
    if (answer[0] != 'R') return js_answer_error(ctx, answer, size);
    if (!m->mem_exported || (uint64_t)ptr + (size - 1) > m->mem_size) {
        free(answer);
        return js_fail(ctx, TRAPS[T_MEM]);
    }
    if (size > 1) memcpy(m->mem + ptr, answer + 1, size - 1);
    free(answer);
    return JS_NewInt64(ctx, (int64_t)(size - 1));
}

static JSValue js_write_file(JSContext* ctx, JSValueConst this_val, int argc, JSValueConst* argv, int magic, JSValueConst* data) {
    M* m = js_inst(data);
    uint32_t ptr, length;
    size_t name_length = 0, size = 0;
    const char* name;
    char* payload;
    char* answer;
    JSValue result;
    (void)this_val;
    (void)argc;
    (void)magic;
    if (!m) return js_fail(ctx, "bad module");
    if (!m->limits.exchange) return js_fail(ctx, "files are not available here");
    if (js_index(ctx, argv[0], 4294967295.0, &ptr, "pointer") || js_index(ctx, argv[1], 4294967295.0, &length, "length")) return JS_EXCEPTION;
    if (!m->mem_exported) return js_fail(ctx, "the module has no exported memory");
    if ((uint64_t)ptr + length > m->mem_size) return js_fail(ctx, TRAPS[T_MEM]);
    if (length > (256u << 20)) return js_fail(ctx, "the file is too big to write");
    name = JS_ToCStringLen(ctx, &name_length, argv[2]);
    if (!name) return JS_EXCEPTION;
    if (name_length == 0 || name_length > 64 || strlen(name) != name_length) {
        JS_FreeCString(ctx, name);
        return js_fail(ctx, "bad file name");
    }
    payload = malloc(name_length + 1 + (size_t)length);
    if (!payload) {
        JS_FreeCString(ctx, name);
        return JS_ThrowOutOfMemory(ctx);
    }
    memcpy(payload, name, name_length);
    payload[name_length] = 0;
    if (length) memcpy(payload + name_length + 1, m->mem + ptr, length);
    JS_FreeCString(ctx, name);
    answer = m->limits.exchange(m->limits.opaque, TOOL_WRITE_FILE, payload, name_length + 1 + (size_t)length, &size);
    free(payload);
    if (!answer || size < 1) {
        free(answer);
        return js_fail(ctx, "the app could not answer");
    }
    if (answer[0] != 'R') return js_answer_error(ctx, answer, size);
    result = JS_NewStringLen(ctx, answer + 1, size - 1);
    free(answer);
    return result;
}

JSValue tool_wasm_bind(JSContext* ctx, const uint8_t* bytes, size_t length, const ToolWasmLimits* limits) {
    static const struct { const char* name; JSCFunctionData* fn; int length; } METHODS[] = {
        { "call", js_call, 1 }, { "read", js_read, 3 }, { "write", js_write, 3 }, { "text", js_text, 2 },
        { "readFile", js_read_file, 2 }, { "writeFile", js_write_file, 3 },
    };
    char err[200];
    JSClassID id = js_class(ctx);
    M* m;
    JSValue holder, obj, names;
    uint32_t i, k = 0;
    if (!id) return JS_EXCEPTION;
    m = wasm_instantiate(bytes, length, limits, err, sizeof err);
    if (!m) return js_fail(ctx, err);
    holder = JS_NewObjectClass(ctx, id);
    if (JS_IsException(holder)) {
        wasm_free(m);
        return holder;
    }
    JS_SetOpaque(holder, m);
    obj = JS_NewObject(ctx);
    names = JS_NewArray(ctx);
    if (JS_IsException(obj) || JS_IsException(names)) goto fail;
    for (i = 0; i < m->nexports; i++) {
        const Export* e = &m->exports[i];
        if (e->kind != 0) continue;
        if (JS_DefinePropertyValueUint32(ctx, names, k++, JS_NewStringLen(ctx, (const char*)m->bytes + e->off, e->len), JS_PROP_C_W_E) < 0) goto fail;
    }
    if (JS_FreezeObject(ctx, names) < 0) goto fail;
    if (JS_DefinePropertyValueStr(ctx, obj, "exports", names, JS_PROP_ENUMERABLE) < 0) {
        names = JS_UNDEFINED;
        goto fail;
    }
    names = JS_UNDEFINED;
    for (i = 0; i < sizeof METHODS / sizeof METHODS[0]; i++) {
        JSValue fn = JS_NewCFunctionData(ctx, METHODS[i].fn, METHODS[i].length, 0, 1, &holder);
        if (JS_IsException(fn)) goto fail;
        if (JS_DefinePropertyValueStr(ctx, obj, METHODS[i].name, fn, JS_PROP_ENUMERABLE) < 0) goto fail;
    }
    if (JS_FreezeObject(ctx, obj) < 0) goto fail;
    JS_FreeValue(ctx, holder);
    return obj;
fail:
    JS_FreeValue(ctx, names);
    JS_FreeValue(ctx, obj);
    JS_FreeValue(ctx, holder);
    return JS_EXCEPTION;
}
