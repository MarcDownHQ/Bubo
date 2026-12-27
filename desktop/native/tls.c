#define _DEFAULT_SOURCE
#include <arpa/inet.h>
#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <net/if.h>
#include <netinet/tcp.h>
#include <openssl/err.h>
#include <openssl/ssl.h>
#include <poll.h>
#include <signal.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <sys/time.h>
#include <unistd.h>

#define IDENTITY "identity.pem"
enum { UNREACHABLE = 1, IDENTITY_MISMATCH, BAD_ADDRESS };
static _Thread_local int last_error;
static SSL_CTX *context;

struct connection {
    SSL *ssl;
    int fd;
    bool pinned;
    unsigned char pin[32], peer[32];
};

static int generate(FILE *file) {
    EVP_PKEY *key = EVP_EC_gen("P-256");
    X509 *cert = X509_new();
    X509_NAME *subject = X509_NAME_new();
    BIGNUM *serial = BN_new();
    int ok = key && cert && subject && serial &&
        BN_rand(serial, 120, BN_RAND_TOP_ONE, BN_RAND_BOTTOM_ANY) &&
        BN_to_ASN1_INTEGER(serial, X509_get_serialNumber(cert)) &&
        X509_set_version(cert, 2) &&
        X509_NAME_add_entry_by_txt(subject, "CN", MBSTRING_ASC,
                                   (const unsigned char *)"element-cast", -1, -1, 0) &&
        X509_set_subject_name(cert, subject) && X509_set_issuer_name(cert, subject) &&
        ASN1_TIME_set_string(X509_getm_notBefore(cert), "700101000000Z") &&
        ASN1_TIME_set_string(X509_getm_notAfter(cert), "20990101000000Z") &&
        X509_set_pubkey(cert, key) && X509_sign(cert, key, EVP_sha256()) > 0 &&
        PEM_write_X509(file, cert) && PEM_write_PrivateKey(file, key, NULL, NULL, 0, NULL, NULL) &&
        fflush(file) == 0 && fsync(fileno(file)) == 0;
    BN_free(serial);
    X509_NAME_free(subject);
    X509_free(cert);
    EVP_PKEY_free(key);
    return ok;
}

static int ensure_identity(void) {
    if (access(IDENTITY, F_OK) == 0) return 1;
    if (errno != ENOENT) return 0;
    char path[] = ".identity-XXXXXX";
    int fd = mkstemp(path);
    if (fd < 0) return 0;
    FILE *file = fdopen(fd, "w");
    int ok = file && generate(file);
    if (!file) close(fd);
    else if (fclose(file)) ok = 0;
    // Concurrent browser hosts must never overwrite the first published key.
    if (ok && link(path, IDENTITY) && errno != EEXIST) ok = 0;
    unlink(path);
    return ok;
}

static int fingerprint(X509 *cert, unsigned char *out) {
    unsigned char digest[EVP_MAX_MD_SIZE];
    unsigned int n;
    if (!cert || !X509_digest(cert, EVP_sha256(), digest, &n) || n != 32) return 0;
    memcpy(out, digest, 32);
    return 1;
}

static int verify_tv(X509_STORE_CTX *store, void *unused) {
    (void)unused;
    SSL *ssl = X509_STORE_CTX_get_ex_data(store, SSL_get_ex_data_X509_STORE_CTX_idx());
    struct connection *conn = SSL_get_app_data(ssl);
    if (fingerprint(X509_STORE_CTX_get0_cert(store), conn->peer) &&
        (!conn->pinned || CRYPTO_memcmp(conn->peer, conn->pin, 32) == 0)) return 1;
    last_error = IDENTITY_MISMATCH;
    X509_STORE_CTX_set_error(store, X509_V_ERR_APPLICATION_VERIFICATION);
    return 0;
}

int bubo_identity(unsigned char *out, size_t len) {
    if (len < 32 || !ensure_identity()) return 0;
    signal(SIGPIPE, SIG_IGN);
    SSL_CTX *ctx = SSL_CTX_new(TLS_client_method());
    if (!ctx || !SSL_CTX_set_min_proto_version(ctx, TLS1_3_VERSION) ||
        !SSL_CTX_set_max_proto_version(ctx, TLS1_3_VERSION) ||
        !SSL_CTX_use_certificate_file(ctx, IDENTITY, SSL_FILETYPE_PEM) ||
        !SSL_CTX_use_PrivateKey_file(ctx, IDENTITY, SSL_FILETYPE_PEM) ||
        !SSL_CTX_check_private_key(ctx) || !fingerprint(SSL_CTX_get0_certificate(ctx), out)) {
        SSL_CTX_free(ctx);
        return 0;
    }
    SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER, NULL);
    SSL_CTX_set_cert_verify_callback(ctx, verify_tv, NULL);
    SSL_CTX_free(context);
    context = ctx;
    return 1;
}

int bubo_local_ipv4(struct in_addr ip) {
    uint32_t v = ntohl(ip.s_addr);
    return v >> 24 == 10 || v >> 24 == 127 || v >> 20 == 0xac1 ||
           v >> 16 == 0xc0a8 || v >> 16 == 0xa9fe;
}

static int address(const unsigned char *text, size_t n, struct sockaddr_storage *target) {
    char buf[INET6_ADDRSTRLEN + IF_NAMESIZE + 10];
    while (n && isspace(*text)) { ++text; --n; }
    while (n && isspace(text[n-1])) --n;
    if (!n || n >= sizeof(buf) || memchr(text, 0, n)) return 0;
    memcpy(buf, text, n);
    buf[n] = 0;
    char *host = buf, *port = NULL;
    if (*host == '[') {
        char *end = strchr(++host, ']');
        if (!end || (end[1] && end[1] != ':')) return 0;
        if (end[1]) port = end + 2;
        *end = 0;
    } else {
        char *colon = strchr(host, ':');
        if (colon && !strchr(colon+1, ':')) {
            *colon = 0;
            port = colon + 1;
        }
    }
    long number = 46980;
    if (port) {
        if (!*port || port[strspn(port, "0123456789")]) return 0;
        number = strtol(port, NULL, 10);
        if (number < 1 || number > 65535) return 0;
    }
    struct sockaddr_in *v4 = (struct sockaddr_in *)target;
    if (inet_pton(AF_INET, host, &v4->sin_addr) == 1) {
        v4->sin_family = AF_INET;
        v4->sin_port = htons(number);
        return bubo_local_ipv4(v4->sin_addr) ? sizeof(*v4) : 0;
    }
    struct sockaddr_in6 *v6 = (struct sockaddr_in6 *)target;
    char *scope = strchr(host, '%');
    if (scope) {
        *scope++ = 0;
        v6->sin6_scope_id = if_nametoindex(scope);
        if (!v6->sin6_scope_id) return 0;
    }
    if (inet_pton(AF_INET6, host, &v6->sin6_addr) != 1) return 0;
    v6->sin6_family = AF_INET6;
    v6->sin6_port = htons(number);
    struct in6_addr *ip = &v6->sin6_addr;
    if (IN6_IS_ADDR_V4MAPPED(ip)) {
        struct in_addr mapped;
        memcpy(&mapped, ip->s6_addr + 12, 4);
        return bubo_local_ipv4(mapped) ? sizeof(*v6) : 0;
    }
    return IN6_IS_ADDR_LOOPBACK(ip) || IN6_IS_ADDR_LINKLOCAL(ip) ||
           (ip->s6_addr[0] & 0xfe) == 0xfc ? sizeof(*v6) : 0;
}

void bubo_close(void *handle) {
    struct connection *conn = handle;
    if (!conn) return;
    SSL_free(conn->ssl);
    close(conn->fd);
    free(conn);
}

int bubo_error(void) { return last_error; }

void *bubo_connect(const unsigned char *addr, size_t addrlen, const unsigned char *pin,
                   size_t pinlen, unsigned char *out, size_t len) {
    struct sockaddr_storage target = {0};
    last_error = BAD_ADDRESS;
    socklen_t size = address(addr, addrlen, &target);
    if (!size) return NULL;
    last_error = IDENTITY_MISMATCH;
    if (!context || len < 32 || (pinlen && pinlen != 32)) return NULL;
    last_error = UNREACHABLE;
    struct connection *conn = calloc(1, sizeof(*conn));
    if (!conn) return NULL;
    conn->pinned = pinlen != 0;
    if (conn->pinned) memcpy(conn->pin, pin, pinlen);
    struct timeval timeout = {.tv_sec = 5};
    int on = 1, buffer = 256 << 10;
    int fd = conn->fd = socket(target.ss_family, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0 || setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout)) ||
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout)) ||
        setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &buffer, sizeof(buffer)) ||
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &on, sizeof(on)) ||
        connect(fd, (struct sockaddr *)&target, size)) goto fail;
    conn->ssl = SSL_new(context);
    if (!conn->ssl || !SSL_set_fd(conn->ssl, fd) || !SSL_set_app_data(conn->ssl, conn) ||
        SSL_connect(conn->ssl) != 1) goto fail;
    memcpy(out, conn->peer, 32);
    last_error = 0;
    return conn;
fail:
    bubo_close(conn);
    return NULL;
}

size_t bubo_read(void *handle, unsigned char *out, size_t len) {
    struct connection *conn = handle;
    size_t n;
    return SSL_read_ex(conn->ssl, out, len, &n) ? n : 0;
}

int bubo_write(void *handle, const unsigned char *data, size_t len) {
    struct connection *conn = handle;
    size_t n;
    return SSL_write_ex(conn->ssl, data, len, &n) && n == len;
}

int bubo_poll(void *handle, int timeout_ms) {
    struct connection *conn = handle;
    struct pollfd fds[] = {{STDIN_FILENO, POLLIN, 0}, {conn ? conn->fd : -1, POLLIN, 0}};
    int pending = conn && SSL_pending(conn->ssl);
    int rc;
    do rc = poll(fds, 2, pending ? 0 : timeout_ms); while (rc < 0 && errno == EINTR);
    if (rc < 0) return -1;
    int result = fds[0].revents ? 1 : 0;
    if (pending) return result | 2;
    if (!fds[1].revents) return result;
    // A TLS 1.3 session ticket can wake poll without making application data available.
    int flags = fcntl(conn->fd, F_GETFL);
    if (flags < 0 || fcntl(conn->fd, F_SETFL, flags | O_NONBLOCK)) return -1;
    unsigned char byte;
    ERR_clear_error();
    int n = SSL_peek(conn->ssl, &byte, 1);
    int error = SSL_get_error(conn->ssl, n);
    if (fcntl(conn->fd, F_SETFL, flags)) return -1;
    return error == SSL_ERROR_WANT_READ ? result : result | 2;
}
