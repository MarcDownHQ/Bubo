#include <openssl/ssl.h>
#include <string.h>
#include <sys/time.h>
#include <sys/socket.h>

struct connection {
    SSL *ssl;
    unsigned char pin[32];
};

static int verify_tv(X509_STORE_CTX *store, void *arg) {
    const struct connection *conn = arg;
    X509 *leaf = X509_STORE_CTX_get0_cert(store);
    unsigned char digest[EVP_MAX_MD_SIZE];
    unsigned int len;
    if (leaf && X509_digest(leaf, EVP_sha256(), digest, &len) &&
        len == sizeof(conn->pin) && CRYPTO_memcmp(digest, conn->pin, len) == 0)
        return 1;
    X509_STORE_CTX_set_error(store, X509_V_ERR_APPLICATION_VERIFICATION);
    return 0;
}

void probe_close(struct connection *conn) {
    SSL_free(conn->ssl);
    OPENSSL_free(conn);
}

struct connection *probe_connect(int fd, const unsigned char *pin, size_t len) {
    struct timeval timeout = {.tv_sec = 3};
    if (len != 32 ||
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout)) ||
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout)))
        return NULL;

    struct connection *conn = OPENSSL_zalloc(sizeof(*conn));
    if (!conn) return NULL;
    memcpy(conn->pin, pin, len);
    SSL_CTX *ctx = SSL_CTX_new(TLS_client_method());
    if (!ctx || !SSL_CTX_set_min_proto_version(ctx, TLS1_3_VERSION) ||
        !SSL_CTX_set_max_proto_version(ctx, TLS1_3_VERSION) ||
        !SSL_CTX_use_certificate_file(ctx, "sender.crt", SSL_FILETYPE_PEM) ||
        !SSL_CTX_use_PrivateKey_file(ctx, "sender.key", SSL_FILETYPE_PEM) ||
        !SSL_CTX_check_private_key(ctx))
        goto fail;
    SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER, NULL);
    SSL_CTX_set_cert_verify_callback(ctx, verify_tv, conn);
    conn->ssl = SSL_new(ctx);
    if (!conn->ssl || !SSL_set_fd(conn->ssl, fd) || SSL_connect(conn->ssl) != 1)
        goto fail;
    SSL_CTX_free(ctx);
    return conn;

fail:
    SSL_CTX_free(ctx);
    probe_close(conn);
    return NULL;
}

size_t probe_read(struct connection *conn, unsigned char *out, size_t len) {
    size_t n;
    return SSL_read_ex(conn->ssl, out, len, &n) ? n : 0;
}

int probe_write(struct connection *conn, const unsigned char *in, size_t len) {
    size_t n;
    return SSL_write_ex(conn->ssl, in, len, &n) && n == len;
}
