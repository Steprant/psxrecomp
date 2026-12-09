#include "psx_fiber.h"

#undef NDEBUG
#include <assert.h>
#include <stdlib.h>

#if defined(__ANDROID__) && defined(__aarch64__)
#include <fenv.h>
#include <stdint.h>
#endif

typedef struct fiber_fixture {
    psx_fiber_t main_fiber;
    psx_fiber_t child;
    int step;
} fiber_fixture;

static void child_entry(void* arg)
{
    fiber_fixture* fixture = arg;
    volatile int stack_value = 41;

    assert(psx_fiber_current() == fixture->child);
    assert(fixture->step == 0);
    fixture->step = 1;

#if defined(__ANDROID__) && defined(__aarch64__)
    assert(fegetround() == FE_UPWARD);
    assert(fesetround(FE_DOWNWARD) == 0);
    register uint64_t saved_integer __asm__("x19") = UINT64_C(0x123456789abcdef0);
    register double saved_float __asm__("d8") = 17.25;
    __asm__ volatile("" : "+r"(saved_integer), "+w"(saved_float));
#endif
    psx_fiber_switch(fixture->main_fiber);
#if defined(__ANDROID__) && defined(__aarch64__)
    __asm__ volatile("" : "+r"(saved_integer), "+w"(saved_float));
    assert(saved_integer == UINT64_C(0x123456789abcdef0));
    assert(saved_float == 17.25);
    assert(fegetround() == FE_DOWNWARD);
#endif

    assert(psx_fiber_current() == fixture->child);
    assert(fixture->step == 2);
    assert(stack_value == 41);
    fixture->step = 3;
    psx_fiber_switch(fixture->main_fiber);
    abort();
}

int main(void)
{
    fiber_fixture fixture = {0};
    fixture.main_fiber = psx_fiber_convert_thread();
    assert(fixture.main_fiber);
    assert(psx_fiber_convert_thread() == fixture.main_fiber);

#if defined(__ANDROID__) && defined(__aarch64__)
    assert(fesetround(FE_UPWARD) == 0);
#endif
    fixture.child = psx_fiber_create(256 * 1024, child_entry, &fixture);
    assert(fixture.child);
    psx_fiber_switch(fixture.child);
    assert(psx_fiber_current() == fixture.main_fiber);
    assert(fixture.step == 1);
#if defined(__ANDROID__) && defined(__aarch64__)
    assert(fegetround() == FE_UPWARD);
#endif

    fixture.step = 2;
    psx_fiber_switch(fixture.child);
    assert(psx_fiber_current() == fixture.main_fiber);
    assert(fixture.step == 3);
    psx_fiber_destroy(fixture.child);
    return 0;
}
