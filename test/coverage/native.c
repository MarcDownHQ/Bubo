#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>

extern int bubo_identity(unsigned char *, size_t);
extern int bubo_lock(void);

static int rejected = -1;

int __wrap_flock(int fd, int operation) {
    (void)operation;
    rejected = fd;
    errno = ENOLCK;
    return -1;
}

static void assert_closed(void) {
    assert(rejected >= 0);
    assert(fcntl(rejected, F_GETFD) == -1 && errno == EBADF);
    rejected = -1;
}

int main(void) {
    assert(bubo_lock() == -1);
    assert_closed();

    unsigned char out[32];
    FILE *file = fopen("identity.pem", "w");
    assert(file && fputs("damaged", file) >= 0 && !fclose(file));
    assert(!bubo_identity(out, sizeof(out)));
    assert(!remove("identity.pem"));
    assert(bubo_identity(out, sizeof(out)));
    return 0;
}
