/*
 * Linux functions specific to systems using the GNU C library (glibc).
 *
 * As opposed to the musl implementations in musl.h.
 */

#define OS_NAME "linux"

// ===========================================================
//              common.h FUNCTION IMPLEMENTATIONS
// ===========================================================

int recall_directives(size_t *numOutput, char ***output) { return 0; }
void prepare_directives(const char *argv[],
    const size_t numOutput, char **output) {}
