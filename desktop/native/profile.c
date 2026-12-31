#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <unistd.h>

int bubo_home(const unsigned char *path, size_t len) {
    umask(0077);
    char *dir = strndup((const char *)path, len);
    int ok = dir && chdir(dir) == 0;
    free(dir);
    return ok;
}

int bubo_lock(void) {
    int fd = open("bridge.lock", O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (fd >= 0 && flock(fd, LOCK_EX) != 0) {
        close(fd);
        return -1;
    }
    return fd;
}

void bubo_unlock(int fd) { close(fd); }

size_t bubo_path(unsigned char *out, size_t len) {
    ssize_t n = readlink("/proc/self/exe", (char *)out, len);
    return n > 0 && (size_t)n < len ? (size_t)n : 0;
}
