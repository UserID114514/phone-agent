#include <unistd.h>
#include <stdio.h>
#include <stdlib.h>
#include <selinux/selinux.h>
int main(int argc, char **argv) {
    // usage: run_as <uid> <gid> <seclabel or "-"> <prog> [args...]
    if (argc < 5) return 2;
    uid_t uid = atoi(argv[1]);
    gid_t gid = atoi(argv[2]);
    if (strcmp(argv[3], "-") != 0) {
        if (setcon(argv[3]) < 0) perror("setcon");
    }
    if (setgroups(0, NULL) < 0) perror("setgroups");
    if (setgid(gid) < 0) perror("setgid");
    if (setuid(uid) < 0) perror("setuid");
    execvp(argv[4], &argv[4]);
    perror("execvp");
    return 127;
}
