#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>

extern int bubo_identity(unsigned char *, size_t);
extern int bubo_lock(void);
extern void *bubo_queue(void *);
extern size_t bubo_discover(unsigned char *, size_t);

static int rejected = -1;

int __wrap_bind(int fd, const struct sockaddr *address, socklen_t len) {
    (void)address;
    (void)len;
    rejected = fd;
    errno = EADDRINUSE;
    return -1;
}

int __wrap_flock(int fd, int operation) {
    (void)operation;
    rejected = fd;
    errno = ENOLCK;
    return -1;
}

int __wrap_pthread_create(pthread_t *thread, const pthread_attr_t *attr,
                          void *(*run)(void *), void *arg) {
    (void)thread;
    (void)attr;
    (void)run;
    (void)arg;
    return EAGAIN;
}

static void assert_closed(void) {
    assert(rejected >= 0);
    assert(fcntl(rejected, F_GETFD) == -1 && errno == EBADF);
    rejected = -1;
}

int main(void) {
    assert(bubo_lock() == -1);
    assert_closed();
    assert(bubo_queue(NULL) == NULL);

    unsigned char out[32];
    assert(bubo_discover(out, sizeof(out)) == 2 && !memcmp(out, "[]", 2));
    assert_closed();
    assert(!bubo_discover(out, 1));

    FILE *file = fopen("identity.pem", "w");
    assert(file && fputs("damaged", file) >= 0 && !fclose(file));
    assert(!bubo_identity(out, sizeof(out)));
    assert(!remove("identity.pem"));
    assert(bubo_identity(out, sizeof(out)));
    return 0;
}
