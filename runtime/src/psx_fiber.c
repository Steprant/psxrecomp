/*
 * psx_fiber.c — Win32, Android arm64, and POSIX backends for psx_fiber.h.
 */
#include "psx_fiber.h"

#if defined(_WIN32)

#define WIN32_LEAN_AND_MEAN
#include <windows.h>

psx_fiber_t psx_fiber_convert_thread(void)
{
    /* Attempt the conversion unconditionally and check the error code on
     * failure. The 0x1E00000000000000 TEB sentinel for "not yet a fiber"
     * is MSVC-internal and not guaranteed by MinGW's GetCurrentFiber()
     * implementation — reading it before ConvertThreadToFiber is called
     * can return an unspecified TEB value that isn't the sentinel, causing
     * the sentinel check to silently skip ConvertThreadToFiber, leaving
     * the thread as a non-fiber, and crashing the first SwitchToFiber. */
    void* fib = ConvertThreadToFiber(NULL);
    if (!fib && GetLastError() == ERROR_ALREADY_FIBER)
        fib = GetCurrentFiber();
    return (psx_fiber_t)fib;
}

psx_fiber_t psx_fiber_current(void)      { return (psx_fiber_t)GetCurrentFiber(); }

psx_fiber_t psx_fiber_create(size_t stack_size, psx_fiber_entry entry, void* arg)
{
    return (psx_fiber_t)CreateFiber((SIZE_T)stack_size,
                                    (LPFIBER_START_ROUTINE)entry, arg);
}

void psx_fiber_switch(psx_fiber_t target) { SwitchToFiber((LPVOID)target); }
void psx_fiber_destroy(psx_fiber_t fiber) { if (fiber) DeleteFiber((LPVOID)fiber); }

#elif defined(__ANDROID__)

#if !defined(__aarch64__)
#  error "The Android fiber backend requires arm64-v8a"
#endif
#if defined(__has_feature)
#  if __has_feature(shadow_call_stack)
#    error "Android fibers require separate shadow stacks with ShadowCallStack"
#  endif
#endif

#include <stdint.h>
#include <stdlib.h>

typedef struct psx_arm64_context {
    uint64_t x19_to_x29[11];
    uint64_t lr;
    uint64_t sp;
    uint64_t fpcr;
    uint64_t fpsr;
    uint64_t d8_to_d15[8];
} psx_arm64_context;

_Static_assert(offsetof(psx_arm64_context, lr) == 88 &&
               offsetof(psx_arm64_context, sp) == 96 &&
               offsetof(psx_arm64_context, fpcr) == 104 &&
               offsetof(psx_arm64_context, fpsr) == 112 &&
               offsetof(psx_arm64_context, d8_to_d15) == 120,
               "Android fiber context does not match the assembly offsets");

typedef struct psx_fiber_impl {
    psx_arm64_context ctx;
    void*             stack;
    psx_fiber_entry   entry;
    void*             arg;
} psx_fiber_impl;

static psx_fiber_impl* s_current;

void psx_fiber_swap_arm64(psx_arm64_context* from, const psx_arm64_context* to);

/* AAPCS64 switch at a call boundary. Android reserves x18 for the platform.
 * Save the floating-point environment along with the nonvolatile registers. */
__asm__(
    ".text\n"
    ".p2align 2\n"
    ".global psx_fiber_swap_arm64\n"
    ".hidden psx_fiber_swap_arm64\n"
    ".type psx_fiber_swap_arm64, %function\n"
    "psx_fiber_swap_arm64:\n"
    "hint #34\n" /* BTI c, a hint on earlier arm64 CPUs. */
    "stp x19, x20, [x0, #0]\n"
    "stp x21, x22, [x0, #16]\n"
    "stp x23, x24, [x0, #32]\n"
    "stp x25, x26, [x0, #48]\n"
    "stp x27, x28, [x0, #64]\n"
    "stp x29, x30, [x0, #80]\n"
    "mov x2, sp\n"
    "mrs x3, fpcr\n"
    "stp x2, x3, [x0, #96]\n"
    "mrs x2, fpsr\n"
    "str x2, [x0, #112]\n"
    "stp d8, d9, [x0, #120]\n"
    "stp d10, d11, [x0, #136]\n"
    "stp d12, d13, [x0, #152]\n"
    "stp d14, d15, [x0, #168]\n"
    "ldp x19, x20, [x1, #0]\n"
    "ldp x21, x22, [x1, #16]\n"
    "ldp x23, x24, [x1, #32]\n"
    "ldp x25, x26, [x1, #48]\n"
    "ldp x27, x28, [x1, #64]\n"
    "ldp x29, x30, [x1, #80]\n"
    "ldp x2, x3, [x1, #96]\n"
    "mov sp, x2\n"
    "msr fpcr, x3\n"
    "ldr x2, [x1, #112]\n"
    "msr fpsr, x2\n"
    "ldp d8, d9, [x1, #120]\n"
    "ldp d10, d11, [x1, #136]\n"
    "ldp d12, d13, [x1, #152]\n"
    "ldp d14, d15, [x1, #168]\n"
    "ret\n"
    ".size psx_fiber_swap_arm64, .-psx_fiber_swap_arm64\n");

static void psx_fiber_trampoline(void)
{
    psx_fiber_impl* f = s_current;
    f->entry(f->arg);
    abort();
}

psx_fiber_t psx_fiber_convert_thread(void)
{
    if (!s_current)
        s_current = calloc(1, sizeof(*s_current));
    return s_current;
}

psx_fiber_t psx_fiber_current(void) { return s_current; }

psx_fiber_t psx_fiber_create(size_t stack_size, psx_fiber_entry entry, void* arg)
{
    if (stack_size < 16384) stack_size = 16384;
    psx_fiber_impl* f = calloc(1, sizeof(*f));
    if (!f) return NULL;
    f->stack = malloc(stack_size);
    if (!f->stack) { free(f); return NULL; }
    f->entry = entry;
    f->arg = arg;
    f->ctx.sp = ((uintptr_t)f->stack + stack_size) & ~(uintptr_t)15;
    f->ctx.lr = (uintptr_t)psx_fiber_trampoline;
    __asm__ volatile("mrs %0, fpcr" : "=r"(f->ctx.fpcr));
    __asm__ volatile("mrs %0, fpsr" : "=r"(f->ctx.fpsr));
    return f;
}

void psx_fiber_switch(psx_fiber_t target)
{
    psx_fiber_impl* to = target;
    psx_fiber_impl* from = s_current;
    if (!from || !to || to == from) return;
    s_current = to;
    psx_fiber_swap_arm64(&from->ctx, &to->ctx);
}

void psx_fiber_destroy(psx_fiber_t fiber)
{
    psx_fiber_impl* f = fiber;
    if (!f) return;
    free(f->stack);
    free(f);
}

#else /* POSIX: ucontext */

#ifndef _XOPEN_SOURCE
#  define _XOPEN_SOURCE 700
#endif
#ifdef __APPLE__
#  define _DARWIN_C_SOURCE 1
#endif

#include <ucontext.h>
#include <stdlib.h>
#include <stdint.h>
#include <stdio.h>
#include <signal.h>    /* SIGSTKSZ — minimum fiber stack floor */

/* glibc >= 2.34 no longer exposes SIGSTKSZ as a compile-time constant under
 * _XOPEN_SOURCE; provide a portable fallback (used only as a stack floor). */
#ifndef SIGSTKSZ
#  define SIGSTKSZ 16384
#endif

#if defined(__clang__) || defined(__GNUC__)
#  pragma GCC diagnostic ignored "-Wdeprecated-declarations"
#endif

typedef struct psx_fiber_impl {
    ucontext_t      ctx;
    void*           stack;    /* NULL for the thread-fiber */
    psx_fiber_entry entry;
    void*           arg;
} psx_fiber_impl;

/* Cooperative + single-threaded, so a plain static tracks who's running. */
static psx_fiber_impl* s_current = NULL;

/* makecontext only passes ints; split the fiber pointer across two. */
static void psx_fiber_trampoline(unsigned int hi, unsigned int lo)
{
    uintptr_t p = ((uintptr_t)hi << 32) | (uintptr_t)lo;
    psx_fiber_impl* f = (psx_fiber_impl*)p;
    f->entry(f->arg);
    /* The BIOS thread entry never returns normally (it switches back to its
     * scheduler target, or trap_crashes). Reaching here is a bug. */
    abort();
}

psx_fiber_t psx_fiber_convert_thread(void)
{
    if (!s_current) {
        psx_fiber_impl* f = (psx_fiber_impl*)calloc(1, sizeof(*f));
        f->stack = NULL;       /* runs on the real thread stack */
        s_current = f;
    }
    return (psx_fiber_t)s_current;
}

psx_fiber_t psx_fiber_current(void) { return (psx_fiber_t)s_current; }

psx_fiber_t psx_fiber_create(size_t stack_size, psx_fiber_entry entry, void* arg)
{
    if (stack_size < SIGSTKSZ) stack_size = SIGSTKSZ;
    psx_fiber_impl* f = (psx_fiber_impl*)calloc(1, sizeof(*f));
    if (!f) return NULL;
    f->stack = malloc(stack_size);
    if (!f->stack) { free(f); return NULL; }
    f->entry = entry;
    f->arg   = arg;
    if (getcontext(&f->ctx) != 0) { free(f->stack); free(f); return NULL; }
    f->ctx.uc_stack.ss_sp   = f->stack;
    f->ctx.uc_stack.ss_size = stack_size;
    f->ctx.uc_link          = NULL;   /* entry never returns; see trampoline */
    uintptr_t p = (uintptr_t)f;
    makecontext(&f->ctx, (void (*)(void))psx_fiber_trampoline, 2,
                (unsigned int)(p >> 32), (unsigned int)(p & 0xFFFFFFFFu));
    return (psx_fiber_t)f;
}

void psx_fiber_switch(psx_fiber_t target)
{
    psx_fiber_impl* to   = (psx_fiber_impl*)target;
    psx_fiber_impl* from = s_current;
    if (!to || to == from) return;
    s_current = to;
    swapcontext(&from->ctx, &to->ctx);
    /* Resumed: s_current was set back to `from` by whoever switched here. */
}

void psx_fiber_destroy(psx_fiber_t fiber)
{
    psx_fiber_impl* f = (psx_fiber_impl*)fiber;
    if (!f) return;
    free(f->stack);
    free(f);
}

#endif /* _WIN32 */
