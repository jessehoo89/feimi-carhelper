/*
 * feimi_uhid_pad —— 飞谧自研 UHID 虚拟手柄 helper（GPL-3.0）
 *
 * 只做一件事：把 stdin 上固定 18 字节的状态帧翻译成标准 HID 手柄输入报告，写入 /dev/uhid。
 * 不使用 root / Shizuku / SELinux 修改；只打开 /dev/uhid，不写系统文件。
 *
 * CLI:
 *   feimi_uhid_pad --slot 1|2 --vid 0xFE1A --pid 0x1001|0x1002 \
 *                  --name "FeiMi Pad P1|P2" --token <32 hex> [--probe]
 *
 * 协议：
 *   stdout  READY <slot>        创建设备成功（已发中性报告）
 *           ERR <code> <why>    失败并以非 0 退出
 *           BYE                 EOF/SIGTERM 清理完成
 *   stdin   18 字节帧（[0]=1；[1..12] 六轴 u16 LE；[13/14] hat；[15/16] 按钮；[17]=0）
 *
 * 18 字节轴序：X, Y, RX, RY, Z, RZ（与 PadState.frame18 一致）。
 * HID 报告 9 字节：X,Y,Z,Rz,Rx,Ry, buttons(2), hat(4bit)+pad。
 */

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uhid.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define FRAME_SIZE 18
#define REPORT_SIZE 9
#define ERR_USAGE 10
#define ERR_BACKEND 11
#define ERR_CREATE 12
#define ERR_IO 13

static volatile sig_atomic_t g_stop = 0;

static void on_signal(int sig) {
    (void) sig;
    g_stop = 1;
}

static void emit(const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vfprintf(stdout, fmt, ap);
    va_end(ap);
    fputc('\n', stdout);
    fflush(stdout);
}

static int hexval(int c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static int parse_u32(const char *s, uint32_t *out) {
    if (!s || !*s) return -1;
    char *end = NULL;
    errno = 0;
    unsigned long v = strtoul(s, &end, 0);
    if (errno != 0 || end == s || *end != '\0' || v > 0xffffffffUL) return -1;
    *out = (uint32_t) v;
    return 0;
}

static int valid_token(const char *s) {
    if (!s || strlen(s) != 32) return 0;
    for (int i = 0; i < 32; i++) if (hexval((unsigned char) s[i]) < 0) return 0;
    return 1;
}

static const unsigned char HID_DESCRIPTOR[] = {
        0x05, 0x01,        /* Usage Page (Generic Desktop) */
        0x09, 0x05,        /* Usage (Game Pad) */
        0xA1, 0x01,        /* Collection (Application) */
        0x05, 0x01,        /*   Usage Page (Generic Desktop) */
        0x09, 0x30,        /*   Usage X */
        0x09, 0x31,        /*   Usage Y */
        0x09, 0x32,        /*   Usage Z */
        0x09, 0x35,        /*   Usage Rz */
        0x09, 0x33,        /*   Usage Rx */
        0x09, 0x34,        /*   Usage Ry */
        0x15, 0x00,        /*   Logical Min 0 */
        0x26, 0xFF, 0x00,  /*   Logical Max 255 */
        0x75, 0x08,        /*   Report Size 8 */
        0x95, 0x06,        /*   Report Count 6 */
        0x81, 0x02,        /*   Input (Data,Var,Abs) */
        0x05, 0x09,        /*   Usage Page (Button) */
        0x19, 0x01,        /*   Usage Min 1 */
        0x29, 0x10,        /*   Usage Max 16 */
        0x15, 0x00,        /*   Logical Min 0 */
        0x25, 0x01,        /*   Logical Max 1 */
        0x75, 0x01,        /*   Report Size 1 */
        0x95, 0x10,        /*   Report Count 16 */
        0x81, 0x02,        /*   Input */
        0x05, 0x01,        /*   Usage Page (Generic Desktop) */
        0x09, 0x39,        /*   Usage Hat switch */
        0x15, 0x00,        /*   Logical Min 0 */
        0x25, 0x07,        /*   Logical Max 7 */
        0x35, 0x00,        /*   Physical Min 0 */
        0x46, 0x3B, 0x01,  /*   Physical Max 315 */
        0x65, 0x14,        /*   Unit (degrees) */
        0x75, 0x04,        /*   Report Size 4 */
        0x95, 0x01,        /*   Report Count 1 */
        0x81, 0x42,        /*   Input (Data,Var,Abs,Null State) */
        0x65, 0x00,        /*   Unit none */
        0x75, 0x04,        /*   Report Size 4 (padding) */
        0x95, 0x01,        /*   Report Count 1 */
        0x81, 0x03,        /*   Input (Const,Var,Abs) */
        0xC0               /* End Collection */
};

static uint16_t le16(const unsigned char *p) {
    return (uint16_t) (p[0] | (p[1] << 8));
}

/*
 * 标准 HID hat switch（Logical Min 0 / Max 7，4-bit，Null State）：
 *   value 0=Up, 1=Up-Right, 2=Right, 3=Down-Right, 4=Down, 5=Down-Left, 6=Left, 7=Up-Left；
 *   中性必须使用 Null State = 8（超出 0..7 逻辑范围，4 位可表示）。
 * 旧实现 0=中性 / 1=上 / 8=左上 与描述符错位，会导致系统把中性当“上”。
 */
static int hat_value(int8_t hx, int8_t hy) {
    int x = hx < 0 ? -1 : (hx > 0 ? 1 : 0);
    int y = hy < 0 ? -1 : (hy > 0 ? 1 : 0);
    if (x == 0 && y == -1) return 0; /* Up */
    if (x == 1 && y == -1) return 1; /* Up-Right */
    if (x == 1 && y == 0) return 2;  /* Right */
    if (x == 1 && y == 1) return 3;  /* Down-Right */
    if (x == 0 && y == 1) return 4;  /* Down */
    if (x == -1 && y == 1) return 5; /* Down-Left */
    if (x == -1 && y == 0) return 6; /* Left */
    if (x == -1 && y == -1) return 7;/* Up-Left */
    return 8;                        /* Null State */
}

static void neutral_report(unsigned char *r) {
    memset(r, 0, REPORT_SIZE);
    r[0] = r[1] = r[2] = r[3] = r[4] = r[5] = 128;
    r[8] = 8;   /* hat Null State，不能写成 0（0=Up） */
}

static void frame_to_report(const unsigned char *f, unsigned char *r) {
    uint16_t x = le16(f + 1);
    uint16_t y = le16(f + 3);
    uint16_t rx = le16(f + 5);
    uint16_t ry = le16(f + 7);
    uint16_t lt = le16(f + 9);
    uint16_t rt = le16(f + 11);
    uint16_t buttons = le16(f + 15);
    r[0] = (unsigned char) (x >> 8);
    r[1] = (unsigned char) (y >> 8);
    r[2] = (unsigned char) (lt >> 8);
    r[3] = (unsigned char) (rt >> 8);
    r[4] = (unsigned char) (rx >> 8);
    r[5] = (unsigned char) (ry >> 8);
    r[6] = (unsigned char) (buttons & 0xFF);
    r[7] = (unsigned char) ((buttons >> 8) & 0xFF);
    r[8] = (unsigned char) (hat_value((int8_t) f[13], (int8_t) f[14]) & 0x0F);
}

static int uhid_send(int fd, struct uhid_event *ev) {
    ssize_t n = write(fd, ev, sizeof(*ev));
    if (n < 0) return -errno;
    return 0;
}

static int uhid_input(int fd, const unsigned char *report, int len) {
    struct uhid_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_INPUT2;
    ev.u.input2.size = (uint16_t) len;
    memcpy(ev.u.input2.data, report, (size_t) len);
    return uhid_send(fd, &ev);
}

static int uhid_destroy(int fd) {
    struct uhid_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_DESTROY;
    return uhid_send(fd, &ev);
}

static int create_device(int fd, const char *name, uint32_t vid, uint32_t pid) {
    struct uhid_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_CREATE2;
    snprintf((char *) ev.u.create2.name, sizeof(ev.u.create2.name), "%s", name);
    snprintf((char *) ev.u.create2.phys, sizeof(ev.u.create2.phys), "feimi/virtual");
    ev.u.create2.rd_size = (uint16_t) sizeof(HID_DESCRIPTOR);
    ev.u.create2.bus = BUS_USB;
    ev.u.create2.vendor = vid;
    ev.u.create2.product = pid;
    ev.u.create2.version = 0x0100;
    ev.u.create2.country = 0;
    memcpy(ev.u.create2.rd_data, HID_DESCRIPTOR, sizeof(HID_DESCRIPTOR));
    int rc = uhid_send(fd, &ev);
    if (rc != 0) return rc;
    /* 等 UHID_START（最多 1.5s），期间把 OUTPUT 等事件排空 */
    struct pollfd p = {.fd = fd, .events = POLLIN};
    for (int i = 0; i < 15; i++) {
        int pr = poll(&p, 1, 100);
        if (pr > 0) {
            struct uhid_event in;
            ssize_t n = read(fd, &in, sizeof(in));
            if (n > 0 && in.type == UHID_START) return 0;
            if (n > 0 && (in.type == UHID_STOP || in.type == UHID_DESTROY)) return -EIO;
        }
        if (g_stop) return -EINTR;
    }
    /* 有的内核不发 START；只要 create 写成功就继续，后续 INPUT 会自行证明 */
    return 0;
}

int main(int argc, char **argv) {
    int slot = 0;
    uint32_t vid = 0xFE1A, pid = 0;
    const char *name = NULL;
    const char *token = NULL;
    int probe = 0;

    for (int i = 1; i < argc; i++) {
        const char *a = argv[i];
        if (strcmp(a, "--probe") == 0) {
            probe = 1;
        } else if (strcmp(a, "--slot") == 0 && i + 1 < argc) {
            uint32_t v;
            if (parse_u32(argv[++i], &v) != 0 || v < 1 || v > 2) {
                emit("ERR %d slot must be 1|2", ERR_USAGE);
                return ERR_USAGE;
            }
            slot = (int) v;
        } else if (strcmp(a, "--vid") == 0 && i + 1 < argc) {
            if (parse_u32(argv[++i], &vid) != 0) {
                emit("ERR %d bad vid", ERR_USAGE);
                return ERR_USAGE;
            }
        } else if (strcmp(a, "--pid") == 0 && i + 1 < argc) {
            if (parse_u32(argv[++i], &pid) != 0) {
                emit("ERR %d bad pid", ERR_USAGE);
                return ERR_USAGE;
            }
        } else if (strcmp(a, "--name") == 0 && i + 1 < argc) {
            name = argv[++i];
        } else if (strcmp(a, "--token") == 0 && i + 1 < argc) {
            token = argv[++i];
        } else {
            emit("ERR %d unknown arg", ERR_USAGE);
            return ERR_USAGE;
        }
    }

    setvbuf(stdout, NULL, _IONBF, 0);
    if (probe) {
        int fd = open("/dev/uhid", O_RDWR | O_CLOEXEC);
        if (fd < 0) {
            emit("ERR %d open /dev/uhid: %s", ERR_BACKEND, strerror(errno));
            return ERR_BACKEND;
        }
        close(fd);
        emit("PROBE uhid ok");
        return 0;
    }
    if (slot == 0) {
        emit("ERR %d --slot required", ERR_USAGE);
        return ERR_USAGE;
    }
    if (!valid_token(token)) {
        emit("ERR %d --token must be 32 hex", ERR_USAGE);
        return ERR_USAGE;
    }
    if (pid == 0) pid = slot == 1 ? 0x1001 : 0x1002;
    if (!name) name = slot == 1 ? "FeiMi Pad P1" : "FeiMi Pad P2";

    signal(SIGTERM, on_signal);
    signal(SIGINT, on_signal);
    signal(SIGPIPE, SIG_IGN);

    int fd = open("/dev/uhid", O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        emit("ERR %d open /dev/uhid: %s", ERR_BACKEND, strerror(errno));
        return ERR_BACKEND;
    }
    int rc = create_device(fd, name, vid, pid);
    if (rc != 0) {
        emit("ERR %d create device: %s", ERR_CREATE, strerror(-rc));
        close(fd);
        return ERR_CREATE;
    }

    unsigned char neutral[REPORT_SIZE];
    neutral_report(neutral);
    uhid_input(fd, neutral, REPORT_SIZE);
    emit("READY %d", slot);

    unsigned char frame[FRAME_SIZE];
    int have = 0;
    int exit_code = 0;
    while (!g_stop) {
        struct pollfd pfds[2];
        pfds[0].fd = STDIN_FILENO;
        pfds[0].events = POLLIN;
        pfds[1].fd = fd;
        pfds[1].events = POLLIN;
        int pr = poll(pfds, 2, 100);
        if (pr < 0) {
            if (errno == EINTR) continue;
            emit("ERR %d poll: %s", ERR_IO, strerror(errno));
            exit_code = ERR_IO;
            break;
        }
        if (pr == 0) continue;

        if (pfds[1].revents & POLLIN) {
            struct uhid_event in;
            ssize_t n = read(fd, &in, sizeof(in));
            if (n > 0 && (in.type == UHID_STOP || in.type == UHID_DESTROY)) {
                exit_code = ERR_IO;
                break;
            }
        }
        if (pfds[1].revents & (POLLERR | POLLHUP)) break;

        if (pfds[0].revents & (POLLIN | POLLHUP)) {
            ssize_t n = read(STDIN_FILENO, frame + have, (size_t) (FRAME_SIZE - have));
            if (n <= 0) {
                if (n < 0 && (errno == EINTR || errno == EAGAIN)) continue;
                break; /* EOF */
            }
            have += (int) n;
            if (have == FRAME_SIZE) {
                unsigned char report[REPORT_SIZE];
                frame_to_report(frame, report);
                int irc = uhid_input(fd, report, REPORT_SIZE);
                if (irc != 0) {
                    emit("ERR %d input report: %s", ERR_IO, strerror(-irc));
                    exit_code = ERR_IO;
                    break;
                }
                have = 0;
            }
        } else if (pfds[0].revents & (POLLERR | POLLNVAL)) {
            break;
        }
    }

    /* 清理：先回中性状态，再销毁设备 */
    unsigned char last[REPORT_SIZE];
    neutral_report(last);
    uhid_input(fd, last, REPORT_SIZE);
    uhid_destroy(fd);
    close(fd);
    emit("BYE");
    return exit_code;
}
