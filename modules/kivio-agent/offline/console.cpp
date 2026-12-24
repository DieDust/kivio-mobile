// Local keyboard only. The service runs as an Android isolated UID.
#include <jni.h>
#include <pty.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>
#include <cerrno>
#include <fcntl.h>

extern "C" JNIEXPORT jlong JNICALL Java_app_kivio_agent_ConsoleService_newPty(JNIEnv*, jobject) {
    if (getuid() % 100000 < 90000) return -1;
    winsize size{24, 48, 0, 0};
    int master = -1;
    const pid_t child = forkpty(&master, nullptr, nullptr, &size);
    if (child == -1) return -1;
    if (child == 0) {
        char const* argv[] = {"/system/bin/sh", "-i", nullptr};
        char const* env[] = {"TERM=xterm-256color", "PATH=/system/bin", "HOME=/", "LANG=C.UTF-8", nullptr};
        if (chdir("/") != 0) _exit(126);
        execve(argv[0], const_cast<char**>(argv), const_cast<char**>(env));
        _exit(127);
    }
    fcntl(master, F_SETFD, FD_CLOEXEC);
    return (static_cast<jlong>(child) << 32) | master;
}

extern "C" JNIEXPORT void JNICALL Java_app_kivio_agent_ConsoleService_resizePty(
        JNIEnv*, jobject, jint fd, jint cols, jint rows) {
    winsize size{static_cast<unsigned short>(rows), static_cast<unsigned short>(cols), 0, 0};
    ioctl(fd, TIOCSWINSZ, &size);
}

extern "C" JNIEXPORT void JNICALL Java_app_kivio_agent_ConsoleService_reapPty(JNIEnv*, jobject, jint child) {
    if (child <= 0) return;
    while (waitpid(child, nullptr, 0) == -1 && errno == EINTR) {}
}
