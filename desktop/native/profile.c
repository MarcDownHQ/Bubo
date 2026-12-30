#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <unistd.h>

extern int bubo_write(void *, const unsigned char *, size_t);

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

struct packet {
    struct packet *next;
    size_t size;
    uint64_t pts;
    unsigned char data[];
};

struct queue {
    struct packet *head, *tail;
    size_t bytes;
    pthread_mutex_t lock;
    pthread_cond_t available;
    pthread_t writer;
    int stopped;
    void *socket;
};

static void clear(struct queue *q) {
    while (q->head) {
        struct packet *old = q->head;
        q->head = old->next;
        free(old);
    }
    q->tail = NULL;
    q->bytes = 0;
}

static void *send_packets(void *arg) {
    struct queue *q = arg;
    pthread_mutex_lock(&q->lock);
    while (!q->stopped) {
        if (!q->head) {
            pthread_cond_wait(&q->available, &q->lock);
            continue;
        }
        struct packet *p = q->head;
        q->head = p->next;
        if (!q->head) q->tail = NULL;
        q->bytes -= p->size;
        pthread_mutex_unlock(&q->lock);
        int ok = bubo_write(q->socket, p->data, p->size);
        free(p);
        pthread_mutex_lock(&q->lock);
        if (!ok) q->stopped = 1;
    }
    clear(q);
    pthread_mutex_unlock(&q->lock);
    return NULL;
}

void *bubo_queue(void *socket) {
    struct queue *q = calloc(1, sizeof(*q));
    if (!q) return NULL;
    q->socket = socket;
    pthread_mutex_init(&q->lock, NULL);
    pthread_cond_init(&q->available, NULL);
    if (pthread_create(&q->writer, NULL, send_packets, q)) {
        pthread_mutex_destroy(&q->lock);
        pthread_cond_destroy(&q->available);
        free(q);
        return NULL;
    }
    return q;
}

int bubo_enqueue(struct queue *q, const unsigned char *data, size_t size, uint64_t pts) {
    pthread_mutex_lock(&q->lock);
    int result = -1;
    if (q->stopped) goto done;
    if (size + q->bytes > (24u << 20) ||
        (pts && q->head && q->head->pts && pts > q->head->pts + 1200000)) {
        clear(q);
        result = 0;
        goto done;
    }
    struct packet *p = malloc(sizeof(*p) + size);
    if (!p) goto done;
    p->next = NULL;
    p->size = size;
    p->pts = pts;
    memcpy(p->data, data, size);
    if (q->tail) q->tail->next = p;
    else q->head = p;
    q->tail = p;
    q->bytes += size;
    pthread_cond_signal(&q->available);
    result = 1;
done:
    pthread_mutex_unlock(&q->lock);
    return result;
}

void bubo_join(struct queue *q) {
    pthread_mutex_lock(&q->lock);
    q->stopped = 1;
    pthread_cond_signal(&q->available);
    pthread_mutex_unlock(&q->lock);
    pthread_join(q->writer, NULL);
    pthread_mutex_destroy(&q->lock);
    pthread_cond_destroy(&q->available);
    free(q);
}
