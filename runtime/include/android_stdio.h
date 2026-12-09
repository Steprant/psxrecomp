/* android_stdio.h — see runtime/src/android_stdio.c. Android only. */
#ifndef PSX_ANDROID_STDIO_H
#define PSX_ANDROID_STDIO_H

#ifdef __cplusplus
extern "C" {
#endif

/* Redirect stdout and stderr to logcat (tag "psxrecomp"). Returns 1 when the
 * forwarding is active, 0 when the pipe or thread could not be set up. */
int android_stdio_to_logcat(void);

#ifdef __cplusplus
}
#endif

#endif
