// Talks to the NoMount driver, so redirecting an app needs no CLI of the root manager.
//
// Covers the part of NoMount's own nm that Morphe and the scripts of its modules use, with the same
// arguments and output. The driver takes a page of commands through the payload of a key that is
// never created, a format that has not changed since protocol 22, the first with UID scoped rules.
//
// Where Hybrid Mount's driver is loaded instead of NoMount's, its CLI is run for the same rules, as
// only Hybrid Mount knows the protocol of its driver. See addHybridRule.
//
// See https://github.com/maxsteeel/nomount and https://github.com/Hybrid-Mount/meta-hybrid_mount
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/fsuid.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <unistd.h>

#define KEY_TYPE "nomount"
#define KEY_DESCRIPTION "trigger"
#define MAGIC 0x4E4F4D4F554E54ULL
#define PAGE_BYTES 4096
// Where the driver leaves the cursor once the whole list was read
#define LIST_END UINT32_MAX

#define HYBRID_MOUNT "/data/adb/modules/hybrid_mount/hybrid-mount"
// The NoMount protocol whose rules Hybrid Mount is made to take
#define HYBRID_NOMOUNT_PROTOCOL 22
// Hybrid Mount turns a command down while it runs another, which modules booting together run into
#define HYBRID_BUSY_ATTEMPTS 20
#define HYBRID_BUSY_WAIT_US (250 * 1000)

#define EXIT_USAGE 2

enum { COMMAND_VERSION = 1, COMMAND_ADD_RULE = 2, COMMAND_DELETE_RULE = 3, COMMAND_LIST_RULES = 9 };

enum { FLAG_VIRTUAL_DIR = 1 << 1, FLAG_WHITEOUT = 1 << 2, FLAG_OPAQUE = 1 << 3 };

struct payload {
    uint64_t magic;
    uint32_t command;
    uint32_t targetUid;
    int32_t status;
    uint32_t cursor;
    uint32_t size;
    char data[PAGE_BYTES - 28];
} __attribute__((packed));

_Static_assert(sizeof(struct payload) == PAGE_BYTES, "The driver reads exactly one page");

// The UIDs a rule applies to. All zero, the default, is every UID
struct scope {
    uint32_t first;
    uint32_t last;
    uint32_t excludedFirst;
    uint32_t excludedLast;
};

struct ruleHeader {
    uint32_t flags;
    struct scope scope;
    uint16_t virtualLength;
    uint16_t realLength;
} __attribute__((packed));

struct deleteHeader {
    struct scope scope;
    uint16_t virtualLength;
} __attribute__((packed));

// The UID of a Hybrid Mount rule for all of them. One with a rule of its own ignores that rule
#define EVERY_UID 0

// The driver rejects a payload that crosses a page
static struct payload payload __attribute__((aligned(PAGE_BYTES)));

// Runs command on the data in the payload and returns 0 or a negative errno. The driver answers
// in the payload and fails the system call either way, so the status tells whether it is there
static int run(uint32_t command) {
    payload.magic = MAGIC;
    payload.command = command;
    payload.status = INT_MIN;
    const uintptr_t address = (uintptr_t) &payload;
    const long result = syscall(SYS_add_key, KEY_TYPE, KEY_DESCRIPTION, &address, sizeof(address), -1);
    if (payload.status != INT_MIN) return payload.status;
    return result < 0 ? -errno : -EIO;
}

static int report(int status) {
    if (status == 0) return EXIT_SUCCESS;
    fprintf(stderr, "nomount: %s\n", strerror(abs(status)));
    return EXIT_FAILURE;
}

static bool append(const void *bytes, size_t length) {
    if (length > sizeof(payload.data) - payload.size) return false;
    memcpy(payload.data + payload.size, bytes, length);
    payload.size += length;
    return true;
}

// Leaves the version of the driver in the payload
static int readVersion(void) {
    const int status = run(COMMAND_VERSION);
    if (status != 0) return status;
    return payload.size > sizeof(payload.data) ? -EPROTO : 0;
}

static int addRule(struct scope scope, const char *virtualPath, const char *realPath) {
    const size_t virtualLength = strlen(virtualPath), realLength = strlen(realPath);
    const struct ruleHeader header = {
            .scope = scope, .virtualLength = virtualLength, .realLength = realLength
    };
    if (!append(&header, sizeof(header)) || !append(virtualPath, virtualLength) ||
        !append(realPath, realLength)) {
        return report(-ENAMETOOLONG);
    }
    return report(run(COMMAND_ADD_RULE));
}

static int deleteRule(struct scope scope, const char *virtualPath) {
    const size_t virtualLength = strlen(virtualPath);
    const struct deleteHeader header = {.scope = scope, .virtualLength = virtualLength};
    if (!append(&header, sizeof(header)) || !append(virtualPath, virtualLength)) {
        return report(-ENAMETOOLONG);
    }
    return report(run(COMMAND_DELETE_RULE));
}

// Starts Hybrid Mount's CLI and returns what it prints, or NULL. Its errors are left out
static FILE *startHybridMount(char *const arguments[], pid_t *process) {
    int ends[2];
    if (pipe(ends) != 0) return NULL;
    *process = fork();
    if (*process == 0) {
        const int nowhere = open("/dev/null", O_RDWR);
        if (nowhere < 0 || dup2(nowhere, STDIN_FILENO) < 0 || dup2(nowhere, STDERR_FILENO) < 0 ||
            dup2(ends[1], STDOUT_FILENO) < 0) {
            _exit(EXIT_FAILURE);
        }
        execv(HYBRID_MOUNT, arguments);
        _exit(EXIT_FAILURE);
    }
    close(ends[1]);
    FILE *output = *process < 0 ? NULL : fdopen(ends[0], "r");
    if (output == NULL) close(ends[0]);
    return output;
}

// Returns whether the CLI succeeded
static bool finishHybridMount(FILE *output, pid_t process) {
    fclose(output);
    int status;
    while (waitpid(process, &status, 0) < 0) {
        if (errno != EINTR) return false;
    }
    return WIFEXITED(status) && WEXITSTATUS(status) == EXIT_SUCCESS;
}

// Runs a command that changes rules, again while Hybrid Mount is busy. It then prints nothing, while
// a command that ran and failed prints what went wrong, which is left in result
static int changeHybridRules(char *const arguments[], char *result, size_t resultSize) {
    for (int attempt = 0; attempt < HYBRID_BUSY_ATTEMPTS; attempt++) {
        if (attempt > 0) usleep(HYBRID_BUSY_WAIT_US);
        pid_t process;
        FILE *output = startHybridMount(arguments, &process);
        if (output == NULL) return -errno;
        const size_t length = fread(result, 1, resultSize - 1, output);
        result[length] = '\0';
        // Read to the end, or the CLI fails on what it can no longer print
        while (fgetc(output) != EOF) {}
        if (finishHybridMount(output, process)) return 0;
        if (length > 0) return -EIO;
    }
    return -EBUSY;
}

struct redirect {
    char virtualPath[PATH_MAX];
    char realPath[PATH_MAX];
    uint32_t uid;
};

// Reads the next redirect of "vfs rule list", listed as "virtual" -> "real" [UID: 0, flags: 0]. Rules
// that hide a path or stand for a directory only come from Hybrid Mount itself and are skipped
static bool readRedirect(FILE *output, struct redirect *redirect) {
    _Static_assert(PATH_MAX == 4096, "The widths below leave room for the terminator");
    char *line = NULL;
    size_t size = 0;
    bool found = false;
    while (!found && getline(&line, &size, output) > 0) {
        found = sscanf(line, "\"%4095[^\"]\" -> \"%4095[^\"]\" [UID: %u",
                       redirect->virtualPath, redirect->realPath, &redirect->uid) == 3;
    }
    free(line);
    return found;
}

static FILE *startHybridList(pid_t *process) {
    return startHybridMount((char *[]) {HYBRID_MOUNT, "vfs", "rule", "list", NULL}, process);
}

static int listHybridRules(void) {
    pid_t process;
    FILE *output = startHybridList(&process);
    if (output == NULL) return report(-errno);
    struct redirect redirect;
    while (readRedirect(output, &redirect)) {
        printf("%s -> %s", redirect.virtualPath, redirect.realPath);
        if (redirect.uid != EVERY_UID) printf(" [UID: %u]", redirect.uid);
        printf("\n");
    }
    return report(finishHybridMount(output, process) ? 0 : -EIO);
}

// Whether there is certainly no rule of uid for virtualPath
static bool isHybridRuleGone(uint32_t uid, const char *virtualPath) {
    pid_t process;
    FILE *output = startHybridList(&process);
    if (output == NULL) return false;
    bool gone = true;
    struct redirect redirect;
    while (readRedirect(output, &redirect)) {
        if (redirect.uid == uid && strcmp(redirect.virtualPath, virtualPath) == 0) gone = false;
    }
    return finishHybridMount(output, process) && gone;
}

static int putHybridRule(uint32_t uid, const char *virtualPath, const char *realPath) {
    char uidText[11], result[1024];
    snprintf(uidText, sizeof(uidText), "%u", uid);
    const int status = changeHybridRules(
            (char *[]) {HYBRID_MOUNT, "vfs", "rule", "add", (char *) virtualPath, (char *) realPath,
                        "--uid", uidText, "--json", NULL},
            result, sizeof(result));
    if (status != 0) fprintf(stderr, "%s", result);
    return status;
}

// Succeeds without a rule to remove as well
static int dropHybridRule(uint32_t uid, const char *virtualPath) {
    char uidText[11], result[1024];
    snprintf(uidText, sizeof(uidText), "%u", uid);
    const int status = changeHybridRules(
            (char *[]) {HYBRID_MOUNT, "vfs", "rule", "del", (char *) virtualPath, "--uid", uidText,
                        "--json", NULL},
            result, sizeof(result));
    return status == 0 || isHybridRuleGone(uid, virtualPath) ? 0 : status;
}

// Keeps the rule of the excluded UID until the one for every UID is gone, which it would fall back to
static int dropHybridRules(uint32_t excludedUid, const char *virtualPath) {
    const int status = dropHybridRule(EVERY_UID, virtualPath);
    return status != 0 ? status : dropHybridRule(excludedUid, virtualPath);
}

static bool isEveryUid(struct scope scope) {
    return scope.first == 0 && scope.last == 0 && scope.excludedFirst == 0 && scope.excludedLast == 0;
}

// Whether scope is every UID but one, the only exclusion Hybrid Mount rules can stand in for
static bool isEveryUidButOne(struct scope scope) {
    return scope.first == 0 && scope.last == UINT32_MAX && scope.excludedFirst != 0 &&
           scope.excludedFirst == scope.excludedLast;
}

// Reads the file uid finds at path
static int statAs(uint32_t uid, const char *path, struct stat *file) {
    const int previous = setfsuid(uid);
    // It reports no failure, only the UID that was in place before
    const int status = (uint32_t) setfsuid(-1) != uid ? -EPERM : stat(path, file) != 0 ? -errno : 0;
    setfsuid(previous);
    return status;
}

static bool isSameFile(const struct stat *a, const struct stat *b) {
    return a->st_dev == b->st_dev && a->st_ino == b->st_ino && a->st_size == b->st_size &&
           a->st_mtim.tv_sec == b->st_mtim.tv_sec && a->st_mtim.tv_nsec == b->st_mtim.tv_nsec;
}

// Excludes a UID by giving it a rule of its own that leads the path to the file already there. Drivers
// before Hybrid Mount 6.2.5 take both rules but may serve either to it, and a system_server that finds
// the patched APK removes the app, so the outcome is checked as that UID
static int addHybridRule(struct scope scope, const char *virtualPath, const char *realPath) {
    if (isEveryUid(scope)) return putHybridRule(EVERY_UID, virtualPath, realPath);
    if (!isEveryUidButOne(scope)) return -EOPNOTSUPP;

    const uint32_t excludedUid = scope.excludedFirst;
    // A rule left in place would show through as the original file
    int status = dropHybridRules(excludedUid, virtualPath);
    if (status != 0) return status;
    struct stat original, excluded, redirected;
    status = statAs(excludedUid, virtualPath, &original);
    if (status != 0) return status;

    status = putHybridRule(excludedUid, virtualPath, virtualPath);
    if (status == 0) status = putHybridRule(EVERY_UID, virtualPath, realPath);
    if (status == 0) status = statAs(excludedUid, virtualPath, &excluded);
    if (status == 0) status = statAs(getuid(), virtualPath, &redirected);
    if (status == 0 && (!isSameFile(&original, &excluded) || isSameFile(&original, &redirected))) {
        status = -EOPNOTSUPP;
    }
    if (status != 0) dropHybridRules(excludedUid, virtualPath);
    return status;
}

static int deleteHybridRule(struct scope scope, const char *virtualPath) {
    if (isEveryUid(scope)) return dropHybridRule(EVERY_UID, virtualPath);
    if (!isEveryUidButOne(scope)) return -EOPNOTSUPP;
    return dropHybridRules(scope.excludedFirst, virtualPath);
}

// Prints the version of Hybrid Mount's driver as the NoMount one it stands in for, such as "22 (hm1)"
static bool printHybridVersion(void) {
    pid_t process;
    FILE *output = startHybridMount((char *[]) {HYBRID_MOUNT, "vfs", "version", NULL}, &process);
    if (output == NULL) return false;
    char version[32] = "";
    const bool read = fscanf(output, "%31s", version) == 1;
    if (!finishHybridMount(output, process) || !read) return false;
    printf("%d (%s)\n", HYBRID_NOMOUNT_PROTOCOL, version);
    return true;
}

static int printVersion(void) {
    const int status = readVersion();
    if (status != 0) return printHybridVersion() ? EXIT_SUCCESS : report(status);
    printf("%.*s\n", (int) payload.size, payload.data);
    return EXIT_SUCCESS;
}

// Whether rules go to Hybrid Mount, which leaves its own driver out where there is a NoMount
static bool isHybridMount(void) {
    const bool found = readVersion() != 0 && access(HYBRID_MOUNT, X_OK) == 0;
    // What the driver answered would be read as part of the next command
    payload.cursor = 0;
    payload.size = 0;
    return found;
}

static void printRange(uint32_t first, uint32_t last) {
    printf("%u", first);
    if (first != last) printf("-%u", last);
}

static void printRule(const struct ruleHeader *rule, const char *paths) {
    printf("%.*s", rule->virtualLength, paths);
    if (rule->flags & FLAG_WHITEOUT) {
        printf(" (whiteout)");
    } else if (rule->flags & FLAG_VIRTUAL_DIR) {
        printf(" (virtual dir)");
    } else {
        printf(" -> %.*s", rule->realLength, paths + rule->virtualLength);
        if (rule->flags & FLAG_OPAQUE) printf(" (opaque)");
    }
    const struct scope scope = rule->scope;
    if (scope.first != 0 || scope.last != 0) {
        printf(" [UID: ");
        printRange(scope.first, scope.last);
        if (scope.excludedFirst != 0) {
            printf(" excl ");
            printRange(scope.excludedFirst, scope.excludedLast);
        }
        printf("]");
    }
    printf("\n");
}

static int listRules(void) {
    uint32_t cursor = 0;
    do {
        payload.cursor = cursor;
        payload.size = 0;
        const int status = run(COMMAND_LIST_RULES);
        if (status != 0) return report(status);
        if (payload.size == 0) break;
        if (payload.size > sizeof(payload.data) || payload.cursor == cursor) return report(-EPROTO);

        for (size_t offset = 0; offset < payload.size;) {
            struct ruleHeader rule;
            if (payload.size - offset < sizeof(rule)) return report(-EPROTO);
            memcpy(&rule, payload.data + offset, sizeof(rule));
            offset += sizeof(rule);
            const size_t length = (size_t) rule.virtualLength + rule.realLength;
            if (payload.size - offset < length) return report(-EPROTO);
            printRule(&rule, payload.data + offset);
            offset += length;
        }
        cursor = payload.cursor;
    } while (cursor != LIST_END);
    return EXIT_SUCCESS;
}

static bool parseUid(const char *text, char end, uint32_t *uid, const char **rest) {
    if (*text < '0' || *text > '9') return false;
    char *parsed;
    errno = 0;
    const unsigned long long value = strtoull(text, &parsed, 10);
    if (errno != 0 || value > UINT32_MAX || *parsed != end) return false;
    *uid = (uint32_t) value;
    *rest = parsed + 1;
    return true;
}

// Reads a range such as 1000-1000
static bool parseRange(const char *text, uint32_t *first, uint32_t *last) {
    return parseUid(text, '-', first, &text) && parseUid(text, '\0', last, &text) && *first <= *last;
}

// Reads the scope options at the start of arguments and returns how many there are, or -1
static int parseScope(int count, char **arguments, struct scope *scope) {
    int index = 0;
    for (; index < count && strncmp(arguments[index], "--", 2) == 0; index += 2) {
        if (index + 1 == count) return -1;
        const char *option = arguments[index], *value = arguments[index + 1];
        if (strcmp(option, "--uid-range") == 0) {
            if (strcmp(value, "all") == 0) {
                scope->first = 0;
                scope->last = UINT32_MAX;
            } else if (!parseRange(value, &scope->first, &scope->last)) {
                return -1;
            }
        } else if (strcmp(option, "--uid-excluded") != 0 ||
                   !parseRange(value, &scope->excludedFirst, &scope->excludedLast)) {
            return -1;
        }
    }
    return index;
}

static int usage(void) {
    fprintf(stderr,
            "Usage: nm version\n"
            "       nm rule add [scope] <virtual path> <real path>\n"
            "       nm rule del [scope] <virtual path>\n"
            "       nm rule list\n"
            "Scope: --uid-range <all|first-last> [--uid-excluded <first-last>]\n");
    return EXIT_USAGE;
}

int main(int argc, char **argv) {
    if (argc == 2 && strcmp(argv[1], "version") == 0) return printVersion();
    if (argc < 3 || strcmp(argv[1], "rule") != 0) return usage();

    const char *action = argv[2];
    char **arguments = argv + 3;
    int count = argc - 3;
    const bool hybrid = isHybridMount();
    if (count == 0 && strcmp(action, "list") == 0) return hybrid ? listHybridRules() : listRules();

    struct scope scope = {0};
    const int options = parseScope(count, arguments, &scope);
    if (options < 0) return usage();
    arguments += options;
    count -= options;
    // The driver has no working directory to resolve a relative path from
    for (int i = 0; i < count; i++) {
        if (arguments[i][0] != '/') return usage();
    }

    if (count == 2 && strcmp(action, "add") == 0) {
        return hybrid ? report(addHybridRule(scope, arguments[0], arguments[1]))
                      : addRule(scope, arguments[0], arguments[1]);
    }
    if (count == 1 && strcmp(action, "del") == 0) {
        return hybrid ? report(deleteHybridRule(scope, arguments[0])) : deleteRule(scope, arguments[0]);
    }
    return usage();
}
