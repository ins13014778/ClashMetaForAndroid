#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/if_tun.h>
#include <net/if.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

// The privileged process only creates the TUN and passes its descriptor to the app.
int main(int argc, char **argv) {
    if (argc != 4 || strlen(argv[1]) >= IFNAMSIZ ||
        strlen(argv[2]) >= sizeof(((struct sockaddr_un *)0)->sun_path) - 1) {
        return EXIT_FAILURE;
    }

    char *end;
    unsigned long app_uid = strtoul(argv[3], &end, 10);
    if (end == argv[3] || *end != '\0' || app_uid == 0 || (uid_t)app_uid != app_uid) {
        return EXIT_FAILURE;
    }

    int tun = open("/dev/tun", O_RDWR | O_CLOEXEC | O_NONBLOCK);
    if (tun < 0) {
        int first_error = errno;
        tun = open("/dev/net/tun", O_RDWR | O_CLOEXEC | O_NONBLOCK);
        if (tun < 0 && errno == ENOENT) {
            errno = first_error;
        }
    }
    if (tun < 0) {
        perror("open TUN");
        return EXIT_FAILURE;
    }

    struct ifreq interface = {0};
    strcpy(interface.ifr_name, argv[1]);
    interface.ifr_flags = (short)(IFF_TUN | IFF_NO_PI | IFF_TUN_EXCL);
    if (ioctl(tun, TUNSETIFF, &interface) < 0) {
        perror("TUNSETIFF");
        return EXIT_FAILURE;
    }

    int socket_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    struct sockaddr_un address = {.sun_family = AF_UNIX};
    size_t name_size = strlen(argv[2]);
    memcpy(address.sun_path + 1, argv[2], name_size);
    if (socket_fd < 0 || connect(socket_fd, (struct sockaddr *)&address,
                                offsetof(struct sockaddr_un, sun_path) + 1 + name_size) < 0) {
        perror("connect TUN receiver");
        return EXIT_FAILURE;
    }

    struct ucred peer;
    socklen_t peer_len = sizeof(peer);
    if (getsockopt(socket_fd, SOL_SOCKET, SO_PEERCRED, &peer, &peer_len) < 0 ||
        peer.uid != (uid_t)app_uid) {
        fputs("Unexpected TUN receiver UID\n", stderr);
        return EXIT_FAILURE;
    }

    char ready = 'T';
    struct iovec iov = {.iov_base = &ready, .iov_len = 1};
    union {
        struct cmsghdr alignment;
        char bytes[CMSG_SPACE(sizeof(tun))];
    } control = {0};
    struct msghdr message = {
        .msg_iov = &iov, .msg_iovlen = 1,
        .msg_control = control.bytes, .msg_controllen = sizeof(control.bytes)
    };
    struct cmsghdr *header = CMSG_FIRSTHDR(&message);
    header->cmsg_level = SOL_SOCKET;
    header->cmsg_type = SCM_RIGHTS;
    header->cmsg_len = CMSG_LEN(sizeof(tun));
    memcpy(CMSG_DATA(header), &tun, sizeof(tun));
    if (sendmsg(socket_fd, &message, MSG_NOSIGNAL) != 1) {
        perror("pass TUN descriptor");
        return EXIT_FAILURE;
    }
    close(socket_fd);
    close(tun);
    return EXIT_SUCCESS;
}
