#define _GNU_SOURCE
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>

/* Android has no sun.misc.Signal. Only async-signal-safe operations in the handler;
 * a normal Java thread reads the self-pipe and unregisters through Binder. */
static int event_pipe[2] = {-1, -1};
static _Atomic int armed;
static _Atomic int terminating;
static _Atomic int64_t heartbeat_ns;
static _Atomic int64_t deadline_ns;
static _Atomic int64_t signal_ns;
static _Atomic int64_t stop_ns;

static int64_t now_ns(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (int64_t) now.tv_sec * 1000000000LL + now.tv_nsec;
}

static void on_signal(int number) {
    int saved_errno = errno;
    unsigned char event = (unsigned char) number;
    /* These are lock-free on the two supported 64-bit ABIs. */
    if (atomic_load(&signal_ns) == 0) atomic_store(&signal_ns, now_ns());
    ssize_t ignored = write(event_pipe[1], &event, 1);
    (void) ignored;
    errno = saved_errno;
}

static void *failsafe(void *unused) {
    (void) unused;
    const struct timespec interval = {.tv_sec = 0, .tv_nsec = 10000000};
    for (;;) {
        int64_t now = now_ns();
        int64_t signal_at = atomic_load(&signal_ns);
        int64_t stopped_at = atomic_load(&stop_ns);
        /* Exit also if file finalization/Java shutdown gets stuck after restoration. */
        if ((atomic_load(&terminating) && now - stopped_at > 30000000000LL)
                || (atomic_load(&armed) && signal_at && now - signal_at > 1000000000LL)) _exit(124);
        if (atomic_load(&armed)
                && (now - atomic_load(&heartbeat_ns) > 750000000LL
                    || now > atomic_load(&deadline_ns) + 250000000LL)) {
            /* Binder death removes this process's policy even if Java or Binder is stuck. */
            static const char message[] = "SAFETY native failsafe: exiting to restore routing\n";
            ssize_t ignored = write(STDERR_FILENO, message, sizeof(message) - 1);
            (void) ignored;
            _exit(124);
        }
        nanosleep(&interval, NULL);
    }
    return NULL;
}

JNIEXPORT jboolean JNICALL Java_PassThrough_nativeInstall(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    if (!atomic_is_lock_free(&signal_ns) || pipe2(event_pipe, O_CLOEXEC) != 0) return JNI_FALSE;
    if (fcntl(event_pipe[1], F_SETFL, O_NONBLOCK) == -1) return JNI_FALSE;
    struct sigaction action = {0};
    action.sa_handler = on_signal;
    action.sa_flags = SA_RESTART;
    sigemptyset(&action.sa_mask);
    if (sigaction(SIGTERM, &action, NULL) || sigaction(SIGINT, &action, NULL)
            || sigaction(SIGHUP, &action, NULL)) return JNI_FALSE;
    pthread_t thread;
    if (pthread_create(&thread, NULL, failsafe, NULL) != 0) return JNI_FALSE;
    pthread_detach(thread);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL Java_PassThrough_nativeWaitSignal(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    unsigned char event;
    ssize_t count;
    do { count = read(event_pipe[0], &event, 1); } while (count == -1 && errno == EINTR);
    return count == 1 ? event : -1;
}

JNIEXPORT void JNICALL Java_PassThrough_nativeArm(JNIEnv *env, jclass type, jlong deadline) {
    (void) env;
    (void) type;
    atomic_store(&deadline_ns, deadline);
    atomic_store(&heartbeat_ns, now_ns());
    atomic_store(&armed, 1);
}

JNIEXPORT void JNICALL Java_PassThrough_nativeHeartbeat(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    atomic_store(&heartbeat_ns, now_ns());
}

JNIEXPORT void JNICALL Java_PassThrough_nativeDisarm(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    atomic_store(&armed, 0);
}

JNIEXPORT void JNICALL Java_PassThrough_nativeStopping(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    atomic_store(&stop_ns, now_ns());
    atomic_store(&terminating, 1);
}
