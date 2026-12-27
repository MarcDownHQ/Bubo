#define _DEFAULT_SOURCE
#include <arpa/inet.h>
#include <arpa/nameser.h>
#include <errno.h>
#include <iconv.h>
#include <ifaddrs.h>
#include <json-c/json.h>
#include <net/if.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define SERVICE "\014_elementcast\004_tcp\005local"
#define EXPIRY_SECONDS 15
#define MAX_TVS 64

int bubo_local_ipv4(struct in_addr ip);

struct sighting {
    struct in_addr source;
    char name[NS_MAXLABEL + 1], id[17];
    uint16_t port;
    int64_t updated, txt_until, srv_until;
};

static struct sighting tvs[MAX_TVS];
static struct sockaddr_in group;

static int open_socket(void) {
    group.sin_family = AF_INET;
    group.sin_port = htons(5353);
    group.sin_addr.s_addr = htonl(0xe00000fb);
    int fd = socket(AF_INET, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    int on = 1, ttl = 255;
    struct sockaddr_in address = {.sin_family = AF_INET, .sin_port = group.sin_port};
    if (setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &on, sizeof(on)) ||
        setsockopt(fd, SOL_SOCKET, SO_REUSEPORT, &on, sizeof(on)) ||
        setsockopt(fd, IPPROTO_IP, IP_MULTICAST_TTL, &ttl, sizeof(ttl)) ||
        bind(fd, (struct sockaddr *)&address, sizeof(address))) {
        close(fd);
        return -1;
    }
    return fd;
}

static void query(int fd) {
    static const char ptr[] = "\0\0\0\0\0\1\0\0\0\0\0\0" SERVICE "\0\0\014\0\1";
    struct ifaddrs *interfaces;
    if (getifaddrs(&interfaces)) return;
    for (struct ifaddrs *i = interfaces; i; i = i->ifa_next) {
        if (!i->ifa_addr || i->ifa_addr->sa_family != AF_INET ||
            !(i->ifa_flags & IFF_UP) || !(i->ifa_flags & IFF_MULTICAST)) continue;
        struct ip_mreq req = {
            .imr_multiaddr = group.sin_addr,
            .imr_interface = ((struct sockaddr_in *)i->ifa_addr)->sin_addr
        };
        if (setsockopt(fd, IPPROTO_IP, IP_ADD_MEMBERSHIP, &req, sizeof(req)) &&
            errno != EADDRINUSE) continue;
        if (!setsockopt(fd, IPPROTO_IP, IP_MULTICAST_IF, &req.imr_interface, sizeof(req.imr_interface)))
            sendto(fd, ptr, sizeof(ptr)-1, 0, (const struct sockaddr *)&group, sizeof(group));
    }
    freeifaddrs(interfaces);
}

static struct sighting *lookup(struct in_addr from, const char *name) {
    struct sighting *oldest = tvs;
    for (int i = 0; i < MAX_TVS; ++i) {
        if (tvs[i].source.s_addr == from.s_addr && !strcmp(tvs[i].name, name)) return &tvs[i];
        if (tvs[i].updated < oldest->updated) oldest = &tvs[i];
    }
    *oldest = (struct sighting){.source = from};
    strcpy(oldest->name, name);
    return oldest;
}

static bool instance(const char *dns, char *name) {
    unsigned char wire[NS_MAXCDNAME] = {0};
    if (ns_name_pton(dns, wire, sizeof(wire)) < 0) return false;
    size_t len = wire[0];
    if (!len || len > NS_MAXLABEL || memchr(wire+1, 0, len) ||
        strcasecmp((char *)wire+len+1, SERVICE)) return false;
    iconv_t utf8 = iconv_open("UTF-8", "UTF-8");
    if (utf8 == (iconv_t)-1) return false;
    char *start = (char *)wire+1;
    size_t room = NS_MAXLABEL;
    bool valid = iconv(utf8, &start, &len, &name, &room) != (size_t)-1;
    iconv_close(utf8);
    *name = 0;
    return valid;
}

static bool read_id(const unsigned char *data, size_t n, char *id) {
    while (n > 0) {
        size_t len = *data++;
        if (len >= n) return false;
        if (len == 19 && !memcmp(data, "id=", 3)) {
            memcpy(id, data+3, 16);
            id[16] = 0;
            return strspn(id, "0123456789abcdef") == 16;
        }
        n -= len + 1;
        data += len;
    }
    return false;
}

static void parse(const unsigned char *data, int n, struct in_addr from, int64_t now) {
    ns_msg msg;
    if (!bubo_local_ipv4(from) || ns_initparse(data, n, &msg) ||
        !ns_msg_getflag(msg, ns_f_qr)) return;
    for (int section = ns_s_an; section <= ns_s_ar; ++section) {
        for (int i = 0; i < ns_msg_count(msg, section); ++i) {
            ns_rr rr;
            if (ns_parserr(&msg, section, i, &rr)) return;
            int type = ns_rr_type(rr);
            if ((ns_rr_class(rr) & 0x7fff) != ns_c_in || (type != ns_t_srv && type != ns_t_txt)) continue;
            char name[NS_MAXLABEL+1], id[17];
            if (!instance(ns_rr_name(rr), name)) continue;
            uint32_t ttl = ns_rr_ttl(rr);
            int64_t until = now + (ttl < EXPIRY_SECONDS ? ttl : EXPIRY_SECONDS)*1000;
            const unsigned char *body = ns_rr_rdata(rr);
            size_t len = ns_rr_rdlen(rr);
            struct sighting *entry;
            if (type == ns_t_srv) {
                if (len < 7) continue;
                entry = lookup(from, name);
                entry->port = ns_get16(body+4);
                entry->srv_until = until;
            } else {
                if (!read_id(body, len, id)) continue;
                entry = lookup(from, name);
                memcpy(entry->id, id, sizeof(id));
                entry->txt_until = until;
            }
            entry->updated = now;
        }
    }
}

size_t bubo_discover(unsigned char *out, size_t len) {
    static int fd = -1, interval = 300;
    static int64_t next;
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    int64_t now = (int64_t)ts.tv_sec*1000 + ts.tv_nsec/1000000;
    if (now >= next) {
        if (fd < 0) fd = open_socket();
        if (fd >= 0) query(fd);
        next = now + interval;
        interval = interval < 2000 ? 2*interval : 4000;
    }
    for (int i = 0; fd >= 0 && i < 128; ++i) {
        unsigned char packet[9000];
        struct sockaddr_in source;
        socklen_t size = sizeof(source);
        ssize_t got = recvfrom(fd, packet, sizeof(packet), MSG_TRUNC, (struct sockaddr *)&source, &size);
        if (got < 0) break;
        if ((size_t)got <= sizeof(packet)) parse(packet, got, source.sin_addr, now);
    }
    struct json_object *list = json_object_new_array();
    struct json_object *seen = json_object_new_object();
    for (int i = 0; i < MAX_TVS; ++i) {
        struct sighting *tv = &tvs[i];
        if (now >= tv->txt_until || now >= tv->srv_until || !tv->port) continue;
        if (json_object_object_get_ex(seen, tv->id, NULL)) continue;
        json_object_object_add(seen, tv->id, NULL);
        char ip[INET_ADDRSTRLEN], address[INET_ADDRSTRLEN+6];
        if (!inet_ntop(AF_INET, &tv->source, ip, sizeof(ip))) continue;
        snprintf(address, sizeof(address), "%s:%u", ip, tv->port);
        struct json_object *row = json_object_new_object();
        json_object_object_add(row, "id", json_object_new_string(tv->id));
        json_object_object_add(row, "name", json_object_new_string(tv->name));
        json_object_object_add(row, "address", json_object_new_string(address));
        json_object_array_add(list, row);
    }
    json_object_put(seen);
    size_t n;
    const char *body = json_object_to_json_string_length(list, JSON_C_TO_STRING_PLAIN, &n);
    if (n <= len) memcpy(out, body, n);
    else n = 0;
    json_object_put(list);
    return n;
}
