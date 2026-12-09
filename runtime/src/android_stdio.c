/* android_stdio.c — forward the runtime's stdout/stderr to logcat on Android.
 *
 * Android discards a native process's stdout and stderr. The runtime reports
 * boot phases, renderer selection and errors there, so on Android both streams
 * are redirected into a pipe whose lines a thread writes to logcat under the
 * "psxrecomp" tag. Other platforms do not compile this file.
 */
#if defined(__ANDROID__)

#include "android_stdio.h"

#include <android/log.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

static int s_read_fd = -1;

static void *forward_lines(void *unused) {
    char line[1024];
    size_t used = 0;
    (void)unused;
    for (;;) {
        char chunk[512];
        ssize_t n = read(s_read_fd, chunk, sizeof chunk);
        if (n <= 0) break;
        for (ssize_t i = 0; i < n; i++) {
            char c = chunk[i];
            if (c == '\n' || used == sizeof line - 1) {
                line[used] = '\0';
                __android_log_write(ANDROID_LOG_INFO, "psxrecomp", line);
                used = 0;
                if (c == '\n') continue;
            }
            line[used++] = c;
        }
    }
    if (used) {
        line[used] = '\0';
        __android_log_write(ANDROID_LOG_INFO, "psxrecomp", line);
    }
    return NULL;
}

int android_stdio_to_logcat(void) {
    int fds[2];
    pthread_t thread;
    if (s_read_fd >= 0) return 1;
    if (pipe(fds) != 0) return 0;
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
    if (dup2(fds[1], STDOUT_FILENO) < 0 || dup2(fds[1], STDERR_FILENO) < 0) {
        close(fds[0]);
        close(fds[1]);
        return 0;
    }
    close(fds[1]);
    s_read_fd = fds[0];
    if (pthread_create(&thread, NULL, forward_lines, NULL) != 0) {
        __android_log_write(ANDROID_LOG_ERROR, "psxrecomp", "stdout forwarding thread failed");
        return 0;
    }
    pthread_detach(thread);
    return 1;
}

#endif /* __ANDROID__ */
