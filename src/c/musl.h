/*
 * Linux functions specific to systems using the musl C library.
 *
 * As opposed to the glibc implementations in glibc.h.
 */

#include <limits.h>      // for PATH_MAX
#include <stdio.h>       // for dprintf, snprintf
#include <stdlib.h>      // for NULL, atoi, free, getenv, setenv, unsetenv
#include <string.h>      // for strcmp, strdup, strlen, strncmp, strrchr
#include <unistd.h>      // for close, execv, lseek, read, readlink, syscall, write
#include <sys/syscall.h> // for SYS_memfd_create

#include "logging.h"
#include "common.h"

#define OS_NAME "linux-musl"

// Environment variable for handing directives over to our re-executed self.
#define DIRECTIVES_FD_VAR "JAUNCH_DIRECTIVES_FD"

/* Finds the libjvm path of the first JVM directive, or NULL if there is none. */
static const char *find_libjvm_path(const size_t numOutput, char **output) {
    size_t index = 0;
    while (index + 1 < numOutput && strcmp(output[index], "ABORT") != 0) {
        const int dir_argc = atoi(output[index + 1]);
        if (dir_argc < 0 || dir_argc > numOutput - index - 2) break;
        if (strcmp(output[index], "JVM") == 0 && dir_argc > 0) return output[index + 2];
        index += 2 + dir_argc;
    }
    return NULL;
}

/*
 * Calculates the LD_LIBRARY_PATH needed to launch the given libjvm.
 * Returns a newly allocated string, or NULL if the current value suffices.
 */
static char *jvm_library_path(const char *libjvm_path) {
    // Given /path/to/java/lib/server/libjvm.so, we need both
    // /path/to/java/lib/server and /path/to/java/lib.
    char *server_dir = strdup(libjvm_path);
    if (server_dir == NULL) DIE(ERROR_STRDUP, "Failed to duplicate string");
    char *slash = strrchr(server_dir, '/');
    if (slash == NULL) {
        free(server_dir);
        return NULL;
    }
    *slash = '\0';
    slash = strrchr(server_dir, '/');
    const int lib_dir_len = slash == NULL ? 0 : (int)(slash - server_dir);

    const char *current = getenv("LD_LIBRARY_PATH");
    if (current == NULL) current = "";

    const size_t len = 2 * strlen(server_dir) + strlen(current) + 3;
    char *result = (char *)malloc_or_die(len, "LD_LIBRARY_PATH");
    const int prefix_len = snprintf(result, len, "%s:%.*s",
        server_dir, lib_dir_len, server_dir);
    free(server_dir);

    // Check whether the needed directories are already at the front of the path.
    if (strncmp(current, result, prefix_len) == 0 &&
        (current[prefix_len] == '\0' || current[prefix_len] == ':'))
    {
        free(result);
        return NULL;
    }

    if (current[0] != '\0') {
        snprintf(result + prefix_len, len - prefix_len, ":%s", current);
    }
    return result;
}

/*
 * Writes the directives to an anonymous in-memory file.
 * Returns its file descriptor, or -1 on failure.
 */
static int stash_directives(const size_t numOutput, char **output) {
    const int fd = syscall(SYS_memfd_create, "jaunch-directives", 0);
    if (fd < 0) return -1;
    for (size_t i = 0; i < numOutput; i++) {
        if (dprintf(fd, "%s\n", output[i]) < 0) {
            close(fd);
            return -1;
        }
    }
    if (lseek(fd, 0, SEEK_SET) != 0) {
        close(fd);
        return -1;
    }
    return fd;
}

// ===========================================================
//              common.h FUNCTION IMPLEMENTATIONS
// ===========================================================

int recall_directives(size_t *numOutput, char ***output) {
    const char *fd_string = getenv(DIRECTIVES_FD_VAR);
    if (fd_string == NULL) return 0;
    const int fd = atoi(fd_string);
    // Do not let this variable leak into any subprocesses.
    unsetenv(DIRECTIVES_FD_VAR);
    if (fd <= STDERR_FILENO) return 0;

    char buffer[1024];
    ssize_t bytesRead;
    size_t totalBytesRead = 0;
    size_t bufferSize = 1024;
    char *directives = malloc_or_die(bufferSize, "directives buffer");
    while ((bytesRead = read(fd, buffer, sizeof(buffer))) > 0) {
        append_to_buffer(&directives, &bufferSize, &totalBytesRead, buffer, bytesRead);
    }
    close(fd);

    *output = NULL;
    *numOutput = 0;
    if (totalBytesRead > 0) {
        directives[totalBytesRead] = '\0'; // Null-terminate before parsing.
        split_lines(directives, "\n", output, numOutput);
    }
    free(directives);
    LOG_INFO("MUSL", "Recalled %zu lines of directives", *numOutput);
    return *numOutput > 0;
}

/*
 * The musl way of getting ready to launch a JVM.
 *
 * Several of Java's libraries depend on libjvm.so without knowing where it is.
 * With glibc, that works because libjvm.so is already loaded by then. But musl
 * does not consider a library loaded via absolute path to be a match for a bare
 * library name, so the JVM would fail to initialize, unless the JVM's library
 * directories are on the LD_LIBRARY_PATH. And because musl reads that variable
 * only once, at process startup, we must set it and then re-execute ourselves.
 * OpenJDK's own java launcher does the same thing on musl-based systems.
 *
 * We hand the already computed directives over to the new process, rather than
 * have it invoke the configurator again, because the configurator can be slow,
 * and might have side effects such as printing information or applying updates.
 */
void prepare_directives(const char *argv[],
    const size_t numOutput, char **output)
{
    const char *libjvm_path = find_libjvm_path(numOutput, output);
    if (libjvm_path == NULL) return;
    char *library_path = jvm_library_path(libjvm_path);
    if (library_path == NULL) return;

    const int fd = stash_directives(numOutput, output);
    if (fd < 0) {
        LOG_WARN("Failed to stash directives; Java might not launch correctly.");
        free(library_path);
        return;
    }
    char fd_string[16];
    snprintf(fd_string, sizeof(fd_string), "%d", fd);

    LOG_INFO("MUSL", "Re-executing with LD_LIBRARY_PATH=%s", library_path);
    setenv("LD_LIBRARY_PATH", library_path, 1);
    setenv(DIRECTIVES_FD_VAR, fd_string, 1);

    // Prefer the actual path, so that the process retains its proper name.
    char exe[PATH_MAX];
    const ssize_t exe_len = readlink("/proc/self/exe", exe, sizeof(exe) - 1);
    if (exe_len > 0) {
        exe[exe_len] = '\0';
        execv(exe, (char *const *)argv);
    }
    execv("/proc/self/exe", (char *const *)argv);

    // Note: If we reach this point, execv has failed.
    LOG_WARN("Failed to re-execute launcher; Java might not launch correctly.");
    unsetenv(DIRECTIVES_FD_VAR);
    close(fd);
    free(library_path);
}
