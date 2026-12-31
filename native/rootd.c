/*
 * PhoneAgent rootd — native bionic root daemon
 * - TCP binary RPC on 127.0.0.1:8765 (backwards compatible with pa.py)
 * - HTTP/1.1 REST API on 127.0.0.1:8766 (X-PA-Token header or ?token=)
 * Runs as uid=0 in u:r:ksu:s0 (or root) domain, detached from callers via double-fork.
 */
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <signal.h>
#include <errno.h>
#include <time.h>
#include <poll.h>
#include <pthread.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <sys/stat.h>
#include <netinet/in.h>
#include <netinet/tcp.h>

#define TCP_PORT 8765
#define HTTP_PORT 8766
#define DIR "/data/adb/phone-agent"
#define TOKEN_PATH DIR "/token"
#define HTTP_TOKEN_PATH DIR "/http_token"
#define TOKEN_B64_PATH "/sdcard/Android/.phoneagent_token" /* only written if needed, prefer app-private */
#define LOG_PATH DIR "/rootd.log"

static char TOKEN[128] = {0};

static void write_file(const char *path, const char *data, mode_t mode) {
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC, mode);
    if (fd >= 0) {
        size_t len = strlen(data);
        ssize_t w = write(fd, data, len);
        (void)w;
        close(fd);
        chmod(path, mode);
    }
}

static void load_token(void) {
    int fd = open(TOKEN_PATH, O_RDONLY);
    if (fd >= 0) {
        ssize_t n = read(fd, TOKEN, sizeof(TOKEN) - 1);
        close(fd);
        if (n > 0) {
            TOKEN[n] = '\0';
            while (n > 0 && (TOKEN[n-1] == '\n' || TOKEN[n-1] == '\r' || TOKEN[n-1] == ' ')) TOKEN[--n] = '\0';
        }
    }
    if (!TOKEN[0]) {
        unsigned char rnd[16];
        int rfd = open("/dev/urandom", O_RDONLY);
        if (rfd >= 0) { ssize_t r = read(rfd, rnd, 16); (void)r; close(rfd); }
        char hex[40];
        for (int i = 0; i < 16; i++) sprintf(hex + i * 2, "%02x", rnd[i]);
        strcpy(TOKEN, hex);
        write_file(TOKEN_PATH, TOKEN, 0600);
    }
    // Mirror token to rootd dir (mode 0640 owned root, readable by root bridge clients via su if needed)
    write_file(HTTP_TOKEN_PATH, TOKEN, 0600);
    // Also mirror into app's files dir so PhoneAgent App UI can show status without extra su
    write_file("/data/data/com.phoneagent.app/files/token", TOKEN, 0644);

}

static char *json_get_str(const char *buf, const char *key) {
    char pat[128];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    const char *p = strstr(buf, pat);
    if (!p) return NULL;
    p = strchr(p + strlen(pat), ':');
    if (!p) return NULL;
    p++;
    while (*p == ' ' || *p == '\t') p++;
    if (*p != '"') return NULL;
    p++;
    char *out = malloc(strlen(p) + 1);
    char *w = out;
    while (*p && *p != '"') {
        if (*p == '\\' && p[1]) {
            p++;
            if (*p == 'n') *w++ = '\n';
            else if (*p == 'r') *w++ = '\r';
            else if (*p == 't') *w++ = '\t';
            else if (*p == 'u' && p[1]) {
                unsigned int cp = (unsigned int)strtoul(p + 1, NULL, 16);
                p += 4;
                // Encode UTF-8
                if (cp < 0x80) *w++ = (char)cp;
                else if (cp < 0x800) { *w++ = (char)(0xC0 | (cp >> 6)); *w++ = (char)(0x80 | (cp & 0x3F)); }
                else { *w++ = (char)(0xE0 | (cp >> 12)); *w++ = (char)(0x80 | ((cp >> 6) & 0x3F)); *w++ = (char)(0x80 | (cp & 0x3F)); }
            } else *w++ = *p;
            p++;
        } else {
            *w++ = *p++;
        }
    }
    *w = '\0';
    return out;
}

static int json_get_int(const char *buf, const char *key, int def) {
    char pat[128];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    const char *p = strstr(buf, pat);
    if (!p) return def;
    p = strchr(p + strlen(pat), ':');
    if (!p) return def;
    return atoi(p + 1);
}

static void send_all(int fd, const void *buf, size_t len) {
    const char *p = (const char *)buf;
    while (len > 0) {
        ssize_t n = write(fd, p, len);
        if (n <= 0) {
            if (errno == EINTR) continue;
            return;
        }
        p += n;
        len -= n;
    }
}

static int build_env(char **envp, int maxenv) {
    extern char **environ;
    int ei = 0;
    envp[ei++] = "PATH=/system/bin:/system/xbin:/product/bin:/vendor/bin:/data/adb/ksu/bin";
    envp[ei++] = "HOME=/data/local/tmp";
    envp[ei++] = "USER=root";
    envp[ei++] = "LOGNAME=root";
    envp[ei++] = "SHELL=/system/bin/sh";
    envp[ei++] = "EXTERNAL_STORAGE=/sdcard";
    envp[ei++] = "ANDROID_STORAGE=/storage";
    for (char **ep = environ; *ep && ei < maxenv - 2; ep++) {
        if (strncmp(*ep, "ANDROID_", 8) == 0 || strncmp(*ep, "BOOTCLASSPATH=", 14) == 0 ||
            strncmp(*ep, "DEX2OATBOOTCLASSPATH=", 20) == 0) {
            if (strcmp(*ep, "ANDROID_STORAGE=/storage") == 0) continue;
            if (strlen(*ep) < 6000) envp[ei++] = strdup(*ep);
        }
    }
    if (!getenv("BOOTCLASSPATH")) {
        envp[ei++] = "BOOTCLASSPATH=/apex/com.android.art/javalib/core-oj.jar:/apex/com.android.art/javalib/core-libart.jar:/apex/com.android.art/javalib/okhttp.jar:/apex/com.android.art/javalib/bouncycastle.jar:/apex/com.android.art/javalib/apache-xml.jar:/system/framework/framework.jar:/system/framework/framework-graphics.jar:/system/framework/framework-location.jar:/system/framework/ext.jar:/system/framework/telephony-common.jar:/system/framework/voip-common.jar:/system/framework/ims-common.jar:/system/framework/tcmiface.jar:/system/framework/qcom.fmradio.jar:/system/framework/QPerformance.jar:/system/framework/UxPerformance.jar:/system/framework/WfdCommon.jar:/system/framework/oplus-framework.jar:/system/framework/subsystem-framework.jar:/apex/com.android.i18n/javalib/core-icu4j.jar";
    }
    envp[ei] = NULL;
    return ei;
}

/* Run a shell command capturing stdout+stderr into two malloc'd buffers. */
static int run_cmd_capture(const char *cmd, int timeout_s, char **out_buf, size_t *out_len, char **err_buf, size_t *err_len) {
    if (timeout_s <= 0) timeout_s = 30;
    if (timeout_s > 300) timeout_s = 300;

    int outp[2], errp[2];
    if (pipe(outp) < 0 || pipe(errp) < 0) {
        *out_buf = strdup(""); *out_len = 0; *err_buf = strdup(""); *err_len = 0;
        return -3;
    }
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        close(outp[0]); close(errp[0]);
        int devnull = open("/dev/null", O_RDONLY);
        if (devnull >= 0) { dup2(devnull, 0); if (devnull > 2) close(devnull); }
        dup2(outp[1], 1);
        dup2(errp[1], 2);
        close(outp[1]); close(errp[1]);
        for (int fd = 3; fd < 64; fd++) close(fd);

        char *cenv[72];
        build_env(cenv, 72);
        execve("/system/bin/sh", (char *[]){"/system/bin/sh", "-c", cmd, NULL}, cenv);
        _exit(127);
    }

    close(outp[1]); close(errp[1]);
    fcntl(outp[0], F_SETFL, O_NONBLOCK);
    fcntl(errp[0], F_SETFL, O_NONBLOCK);

    size_t ocap = 65536, olen = 0, ecap = 16384, elen = 0;
    char *ob = malloc(ocap), *eb = malloc(ecap);
    int out_open = 1, err_open = 1;
    int child_exited = 0, status = 0;
    struct timespec start, exit_at, now;
    clock_gettime(CLOCK_MONOTONIC, &start);

    while (out_open || err_open) {
        clock_gettime(CLOCK_MONOTONIC, &now);
        double elapsed = (now.tv_sec - start.tv_sec) + (now.tv_nsec - start.tv_nsec) / 1e9;
        if (!child_exited) {
            int st_tmp;
            if (waitpid(pid, &st_tmp, WNOHANG) == pid) {
                child_exited = 1;
                status = st_tmp;
                clock_gettime(CLOCK_MONOTONIC, &exit_at);
            }
        }
        double since_exit = child_exited ? ((now.tv_sec - exit_at.tv_sec) + (now.tv_nsec - exit_at.tv_nsec) / 1e9) : 0;
        if (!child_exited && elapsed > timeout_s) {
            kill(-pid, SIGKILL);
            kill(pid, SIGKILL);
            int st_t = 0;
            while (waitpid(pid, &st_t, 0) < 0 && errno == EINTR) {}
            status = st_t;
            child_exited = 1;
            clock_gettime(CLOCK_MONOTONIC, &exit_at);
            since_exit = 0;
        }
        if (child_exited && since_exit > 1.5) {
            if (out_open) { close(outp[0]); out_open = 0; }
            if (err_open) { close(errp[0]); err_open = 0; }
            break;
        }

        struct pollfd pfd[2];
        int np = 0, io = -1, ie = -1;
        if (out_open) { pfd[np].fd = outp[0]; pfd[np].events = POLLIN; pfd[np].revents = 0; io = np++; }
        if (err_open) { pfd[np].fd = errp[0]; pfd[np].events = POLLIN; pfd[np].revents = 0; ie = np++; }
        int pr = poll(pfd, np, child_exited ? 50 : 100);
        if (pr < 0) { if (errno == EINTR) continue; break; }

        char buf[65536];
        if (io >= 0 && (pfd[io].revents & (POLLIN | POLLHUP | POLLERR))) {
            ssize_t r;
            while ((r = read(outp[0], buf, sizeof(buf))) > 0) {
                if (olen + r > ocap) { ocap = (olen + r) * 2; ob = realloc(ob, ocap); }
                memcpy(ob + olen, buf, r);
                olen += r;
            }
            if (r == 0) { close(outp[0]); out_open = 0; }
        }
        if (ie >= 0 && (pfd[ie].revents & (POLLIN | POLLHUP | POLLERR))) {
            ssize_t r;
            while ((r = read(errp[0], buf, sizeof(buf))) > 0) {
                if (elen + r > ecap) { ecap = (elen + r) * 2; eb = realloc(eb, ecap); }
                memcpy(eb + elen, buf, r);
                elen += r;
            }
            if (r == 0) { close(errp[0]); err_open = 0; }
        }
    }
    if (out_open) close(outp[0]);
    if (err_open) close(errp[0]);
    ob[olen] = '\0';
    eb[elen] = '\0';
    *out_buf = ob; *out_len = olen;
    *err_buf = eb; *err_len = elen;
    return WIFEXITED(status) ? WEXITSTATUS(status) : (WIFSIGNALED(status) ? -WTERMSIG(status) : -1);
}

/* ---------------- Base64 encode for JSON & shell argv ---------------- */
static const char B64T[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
static char *b64_encode(const unsigned char *src, size_t len) {
    size_t olen = ((len + 2) / 3) * 4;
    char *out = malloc(olen + 1);
    size_t i = 0, j = 0;
    i = 0; j = 0;
    while (i < len) {
        unsigned int a = src[i];
        unsigned int b = (i + 1 < len) ? src[i + 1] : 0;
        unsigned int c = (i + 2 < len) ? src[i + 2] : 0;
        unsigned int t = (a << 16) | (b << 8) | c;
        out[j++] = B64T[(t >> 18) & 63];
        out[j++] = B64T[(t >> 12) & 63];
        out[j++] = (i + 1 < len) ? B64T[(t >> 6) & 63] : '=';
        out[j++] = (i + 2 < len) ? B64T[t & 63] : '=';
        i += 3;
    }
    out[j] = '\0';
    return out;
}

static void json_escape_into(char **dst, size_t *len, size_t *cap, const char *s) {
    for (const char *p = s; *p; p++) {
        if (*len + 8 >= *cap) { *cap *= 2; *dst = realloc(*dst, *cap); }
        unsigned char c = (unsigned char)*p;
        if (c == '"' || c == '\\') { (*dst)[(*len)++] = '\\'; (*dst)[(*len)++] = (char)c; }
        else if (c == '\n') { (*dst)[(*len)++] = '\\'; (*dst)[(*len)++] = 'n'; }
        else if (c == '\r') { (*dst)[(*len)++] = '\\'; (*dst)[(*len)++] = 'r'; }
        else if (c == '\t') { (*dst)[(*len)++] = '\\'; (*dst)[(*len)++] = 't'; }
        else if (c < 32) {
            (*len) += sprintf(*dst + *len, "\\u%04x", c);
        } else (*dst)[(*len)++] = (char)c;
    }
}

/* ---------------- HTTP server helpers ---------------- */
static void http_reply(int fd, int status, const char *status_text, const char *ctype, const void *body, size_t blen) {
    char hdr[512];
    int n = snprintf(hdr, sizeof(hdr),
        "HTTP/1.1 %d %s\r\nContent-Type: %s\r\nContent-Length: %zu\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n",
        status, status_text, ctype, blen);
    send_all(fd, hdr, n);
    if (blen > 0 && body) send_all(fd, body, blen);
}

static void http_json(int fd, int status, const char *status_text, char *json) {
    http_reply(fd, status, status_text, "application/json; charset=utf-8", json, strlen(json));
    free(json);
}

static char *find_query_param(const char *path, const char *key) {
    const char *q = strchr(path, '?');
    if (!q) return NULL;
    size_t klen = strlen(key);
    const char *p = q + 1;
    while (*p) {
        if (strncmp(p, key, klen) == 0 && p[klen] == '=') {
            p += klen + 1;
            const char *end = strchr(p, '&');
            size_t n = end ? (size_t)(end - p) : strlen(p);
            char *s = strndup(p, n);
            return s;
        }
        const char *amp = strchr(p, '&');
        if (!amp) break;
        p = amp + 1;
    }
    return NULL;
}

/* Handle Chinese / Unicode text input via app clipboard + paste keyevent. */
static void input_unicode_text(const char *text, char **outb, size_t *outl, char **errb, size_t *errl, int *rc) {
    // Write text to a temp file root-readable, chmod 0644 in /data/local/tmp (traversable by apps)
    const char *tmpf = "/data/local/tmp/.pa_input_text.bin";
    int fd = open(tmpf, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) { write(fd, text, strlen(text)); close(fd); chmod(tmpf, 0644); }
    char cmd[512];
    // Notify app receiver to read file and set clipboard (avoids all shell/am unicode issues)
    snprintf(cmd, sizeof(cmd),
        "am broadcast -n com.phoneagent.app/.BridgeReceiver -a com.phoneagent.INPUT_TEXT --es path %s >/dev/null 2>&1; "
        "sleep 0.45; input keyevent 279; rm -f %s", tmpf, tmpf);
    *rc = run_cmd_capture(cmd, 10, outb, outl, errb, errl);
}

static void handle_http_client(int cfd) {
    struct timeval tv = {30, 0};
    setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(cfd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    char req[262144];
    size_t used = 0;
    int header_end = -1;
    while (used < sizeof(req) - 1) {
        ssize_t n = read(cfd, req + used, sizeof(req) - 1 - used);
        if (n <= 0) break;
        used += n;
        req[used] = '\0';
        char *he = strstr(req, "\r\n\r\n");
        if (he) { header_end = (int)(he - req) + 4; break; }
    }
    if (header_end < 0) { http_json(cfd, 400, "Bad Request", strdup("{\"error\":\"bad headers\"}")); close(cfd); return; }

    int content_length = 0;
    char *cl = strcasestr(req, "\nContent-Length:");
    if (cl && cl < req + header_end) content_length = atoi(cl + 16);

    char *body = NULL;
    if (content_length > 0) {
        size_t total_have = used - header_end;
        body = calloc(1, (size_t)content_length + 1);
        if (total_have > (size_t)content_length) total_have = content_length;
        if (total_have) memcpy(body, req + header_end, total_have);
        size_t got = total_have;
        while (got < (size_t)content_length) {
            ssize_t n = read(cfd, body + got, (size_t)content_length - got);
            if (n <= 0) break;
            got += n;
        }
        body[got] = '\0';
    }

    char method[16] = {0}, path[2048] = {0};
    sscanf(req, "%15s %2047s", method, path);

    // Auth check
    char *tok_q = find_query_param(path, "token");
    char *tok_h = NULL;
    char *th = strcasestr(req, "\nX-PA-Token:");
    if (th && th < req + header_end) {
        char *s = th + 12;
        while (*s == ' ') s++;
        char *e = strchr(s, '\r');
        if (e && e < req + header_end) tok_h = strndup(s, (size_t)(e - s));
    }
    int auth_ok = 0;
    if ((tok_q && strcmp(tok_q, TOKEN) == 0) || (tok_h && strcmp(tok_h, TOKEN) == 0)) auth_ok = 1;
    free(tok_q); free(tok_h);

    char *qm = strchr(path, '?');
    if (qm) *qm = '\0';

    if (strcmp(path, "/health") == 0) {
        http_json(cfd, 200, "OK", strdup("{\"ok\":true,\"daemon\":\"phoneagent-rootd\",\"version\":2,\"uid\":0}"));
        free(body); close(cfd); return;
    }
    if (!auth_ok) {
        http_json(cfd, 401, "Unauthorized", strdup("{\"error\":\"missing or invalid token\"}"));
        free(body); close(cfd); return;
    }

    char *out = NULL, *err = NULL;
    size_t outl = 0, errl = 0;
    int rc = 0;

    if (strcmp(path, "/screenshot") == 0) {
        rc = run_cmd_capture("screencap -p", 20, &out, &outl, &err, &errl);
        const char *pngsig = "\x89PNG\r\n\x1a\n";
        size_t start_idx = 0;
        for (size_t i = 0; i + 8 < outl; i++) {
            if (memcmp(out + i, pngsig, 8) == 0) { start_idx = i; break; }
        }
        if (rc == 0 && outl > start_idx + 100) {
            http_reply(cfd, 200, "OK", "image/png", out + start_idx, outl - start_idx);
        } else {
            http_reply(cfd, 500, "Internal Error", "text/plain", "screenshot failed", 18);
        }
    } else if (strcmp(path, "/ui") == 0) {
        rc = run_cmd_capture("uiautomator dump /data/local/tmp/.pa_ui.xml >/dev/null 2>&1; cat /data/local/tmp/.pa_ui.xml; rm -f /data/local/tmp/.pa_ui.xml", 30, &out, &outl, &err, &errl);
        http_reply(cfd, rc == 0 && outl > 10 ? 200 : 500, rc == 0 ? "OK" : "Error", "application/xml; charset=utf-8", out, outl);
    } else if (strcmp(path, "/shell") == 0) {
        char *cmd = body ? json_get_str(body, "cmd") : NULL;
        int t = body ? json_get_int(body, "timeout", 30) : 30;
        if (!cmd) {
            http_json(cfd, 400, "Bad Request", strdup("{\"error\":\"missing cmd\"}"));
        } else {
            rc = run_cmd_capture(cmd, t, &out, &outl, &err, &errl);
            char *ob64 = b64_encode((unsigned char *)out, outl);
            char *eb64 = b64_encode((unsigned char *)err, errl);
            size_t cap = strlen(ob64) + strlen(eb64) + 128;
            char *j = malloc(cap);
            sprintf(j, "{\"rc\":%d,\"out_b64\":\"%s\",\"err_b64\":\"%s\"}", rc, ob64, eb64);
            free(ob64); free(eb64); free(cmd);
            http_json(cfd, 200, "OK", j);
        }
    } else if (strcmp(path, "/tap") == 0) {
        int x = body ? json_get_int(body, "x", -1) : -1;
        int y = body ? json_get_int(body, "y", -1) : -1;
        char cmd[128];
        snprintf(cmd, sizeof(cmd), "input tap %d %d", x, y);
        rc = run_cmd_capture(cmd, 10, &out, &outl, &err, &errl);
        http_json(cfd, 200, "OK", strdup(rc == 0 ? "{\"ok\":true}" : "{\"ok\":false}"));
    } else if (strcmp(path, "/swipe") == 0) {
        int x1 = json_get_int(body ? body : "", "x1", 0);
        int y1 = json_get_int(body ? body : "", "y1", 0);
        int x2 = json_get_int(body ? body : "", "x2", 0);
        int y2 = json_get_int(body ? body : "", "y2", 0);
        int ms = json_get_int(body ? body : "", "ms", 300);
        char cmd[160];
        snprintf(cmd, sizeof(cmd), "input swipe %d %d %d %d %d", x1, y1, x2, y2, ms);
        rc = run_cmd_capture(cmd, 15, &out, &outl, &err, &errl);
        http_json(cfd, 200, "OK", strdup("{\"ok\":true}"));
    } else if (strcmp(path, "/key") == 0) {
        char *key = body ? json_get_str(body, "key") : NULL;
        if (!key) key = strdup("BACK");
        char safe[64] = {0};
        int j = 0;
        for (char *p = key; *p && j < 60; p++) if ((*p >= 'A' && *p <= 'Z') || (*p >= '0' && *p <= '9') || *p == '_') safe[j++] = *p;
        char cmd[160];
        if (safe[0] >= '0' && safe[0] <= '9') snprintf(cmd, sizeof(cmd), "input keyevent %s", safe);
        else snprintf(cmd, sizeof(cmd), "input keyevent KEYCODE_%s", safe);
        rc = run_cmd_capture(cmd, 10, &out, &outl, &err, &errl);
        free(key);
        http_json(cfd, 200, "OK", strdup("{\"ok\":true}"));
    } else if (strcmp(path, "/text") == 0) {
        char *text = body ? json_get_str(body, "text") : NULL;
        if (!text) text = strdup("");
        int ascii_only = 1;
        for (char *p = text; *p; p++) if ((unsigned char)*p < 32 || (unsigned char)*p > 126) { ascii_only = 0; break; }
        if (ascii_only) {
            char *ob64 = b64_encode((unsigned char *)text, strlen(text));
            // Decode via base64 on device to avoid any quote escaping problems
            char cmd[16384];
            snprintf(cmd, sizeof(cmd), "echo '%s' | base64 -d > /data/local/tmp/.pa_t.txt && input text \"$(cat /data/local/tmp/.pa_t.txt)\" && rm -f /data/local/tmp/.pa_t.txt", ob64);
            free(ob64);
            rc = run_cmd_capture(cmd, 10, &out, &outl, &err, &errl);
        } else {
            input_unicode_text(text, &out, &outl, &err, &errl, &rc);
        }
        free(text);
        http_json(cfd, 200, "OK", strdup("{\"ok\":true}"));
    } else {
        http_json(cfd, 404, "Not Found", strdup("{\"error\":\"unknown endpoint\"}"));
    }

    free(out); free(err); free(body);
    close(cfd);
}

static void *http_thread(void *arg) {
    int sfd = socket(AF_INET, SOCK_STREAM, 0);
    int one = 1;
    setsockopt(sfd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons(HTTP_PORT);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(sfd, (struct sockaddr *)&addr, sizeof(addr)) < 0 || listen(sfd, 64) < 0) {
        return NULL;
    }
    for (;;) {
        int cfd = accept4(sfd, NULL, NULL, SOCK_CLOEXEC);
        if (cfd < 0) { if (errno == EINTR) continue; usleep(100000); continue; }
        pthread_t th;
        if (pthread_create(&th, NULL, (void *(*)(void *))handle_http_client, (void *)(long)cfd) == 0) {
            pthread_detach(th);
        } else {
            handle_http_client(cfd);
        }
    }
    return NULL;
}

/* ---------------- TCP binary protocol (port 8765) ---------------- */
static void respond_simple(int fd, int rc, const char *err) {
    const char *msg = err ? err : "";
    int mlen = (int)strlen(msg);
    char hdr[256];
    int hlen = snprintf(hdr, sizeof(hdr), "{\"rc\":%d,\"out_len\":0,\"err_len\":%d}\n", rc, mlen);
    send_all(fd, hdr, hlen);
    if (mlen) send_all(fd, msg, mlen);
}

static void handle_tcp_client(int cfd) {
    struct timeval tv = {120, 0};
    setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(cfd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    int one = 1;
    setsockopt(cfd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));

    char req[65536];
    size_t used = 0;
    while (used < sizeof(req) - 1) {
        ssize_t n = read(cfd, req + used, sizeof(req) - 1 - used);
        if (n <= 0) { close(cfd); return; }
        used += n;
        req[used] = '\0';
        if (memchr(req, '\n', used)) break;
    }
    char *nl = memchr(req, '\n', used);
    if (!nl) { respond_simple(cfd, -2, "bad request line"); close(cfd); return; }
    *nl = '\0';

    char *tok = json_get_str(req, "token");
    if (!tok || strcmp(tok, TOKEN) != 0) {
        free(tok);
        respond_simple(cfd, -401, "unauthorized");
        close(cfd);
        return;
    }
    free(tok);

    char *uppath = json_get_str(req, "upload");
    if (uppath) {
        int upmode = json_get_int(req, "mode", 0755);
        long long upsize = (long long)json_get_int(req, "size", -1);
        // size can exceed int -> parse size as long long string manually
        char *sp = strstr(req, "\"size\"");
        if (sp) { sp = strchr(sp, ':'); if (sp) upsize = atoll(sp + 1); }
        char *nl_off = strchr(req, '\n'); (void)nl_off;
        // Offset of body start is right after the newline (stored in `nl`) that we nulled earlier
        size_t off = (size_t)(nl - req) + 1;
        int fd = open(uppath, O_WRONLY | O_CREAT | O_TRUNC, upmode);
        if (fd < 0) {
            respond_simple(cfd, -5, "open failed");
            free(uppath); close(cfd); return;
        }
        fchmod(fd, (mode_t)upmode);
        long long got = 0;
        if (off < used) {
            size_t avail = used - off;
            if ((long long)avail > upsize) avail = (size_t)upsize;
            ssize_t w = write(fd, req + off, avail);
            got += (w > 0 ? w : 0);
        }
        char buf[65536];
        while (got < upsize) {
            ssize_t r = read(cfd, buf, sizeof(buf));
            if (r <= 0) break;
            ssize_t w = write(fd, buf, r);
            if (w <= 0) break;
            got += w;
        }
        close(fd);
        free(uppath);
        char *empty_out = NULL; (void)empty_out;
        char hdr[256];
        int rc_u = (got == upsize) ? 0 : -6;
        int hlen = snprintf(hdr, sizeof(hdr), "{\"rc\":%d,\"out_len\":0,\"err_len\":0}\n", rc_u);
        send_all(cfd, hdr, hlen);
        close(cfd);
        return;
    }

    char *cmd = json_get_str(req, "cmd");
    int timeout_s = json_get_int(req, "timeout", 30);
    if (!cmd) { respond_simple(cfd, -2, "missing cmd"); close(cfd); return; }

    char *out = NULL, *err = NULL;
    size_t outl = 0, errl = 0;
    int rc = run_cmd_capture(cmd, timeout_s, &out, &outl, &err, &errl);
    free(cmd);

    char hdr[256];
    int hlen = snprintf(hdr, sizeof(hdr), "{\"rc\":%d,\"out_len\":%zu,\"err_len\":%zu}\n", rc, outl, errl);
    send_all(cfd, hdr, hlen);
    if (outl) send_all(cfd, out, outl);
    if (errl) send_all(cfd, err, errl);
    free(out); free(err);
    close(cfd);
}

int main(int argc, char **argv) {
    if (argc >= 3 && strcmp(argv[1], "--once") == 0) {
        char *cenv[72];
        build_env(cenv, 72);
        execve("/system/bin/sh", (char *[]){"/system/bin/sh", "-c", argv[2], NULL}, cenv);
        return 127;
    }

    load_token();
    signal(SIGPIPE, SIG_IGN);
    signal(SIGCHLD, SIG_IGN);

    pid_t p1 = fork();
    if (p1 < 0) _exit(1);
    if (p1 > 0) _exit(0);
    if (setsid() < 0) _exit(1);
    pid_t p2 = fork();
    if (p2 < 0) _exit(1);
    if (p2 > 0) _exit(0);

    int devnull = open("/dev/null", O_RDWR);
    int logfd = open(LOG_PATH, O_WRONLY | O_CREAT | O_APPEND, 0600);
    dup2(devnull, 0);
    if (logfd >= 0) { dup2(logfd, 1); dup2(logfd, 2); }
    if (devnull > 2) close(devnull);
    if (logfd > 2) close(logfd);
    for (int fd = 3; fd < 1024; fd++) close(fd);
    umask(077);

    int sfd = socket(AF_INET, SOCK_STREAM, 0);
    if (sfd < 0) _exit(1);
    int one = 1;
    setsockopt(sfd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons(TCP_PORT);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(sfd, (struct sockaddr *)&addr, sizeof(addr)) < 0) _exit(2);
    if (listen(sfd, 64) < 0) _exit(3);

    write_file(DIR "/rootd.pid", "", 0600);
    char pidstr[32];
    snprintf(pidstr, sizeof(pidstr), "%d\n", getpid());
    write_file(DIR "/rootd.pid", pidstr, 0644);

    pthread_t ht;
    if (pthread_create(&ht, NULL, http_thread, NULL) == 0) pthread_detach(ht);

    for (;;) {
        int cfd = accept4(sfd, NULL, NULL, SOCK_CLOEXEC);
        if (cfd < 0) {
            if (errno == EINTR) continue;
            usleep(100000);
            continue;
        }
        pid_t cp = fork();
        if (cp == 0) {
            signal(SIGCHLD, SIG_DFL);
            close(sfd);
            handle_tcp_client(cfd);
            _exit(0);
        }
        close(cfd);
    }
    return 0;
}
