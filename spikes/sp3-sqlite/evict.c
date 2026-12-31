// evict <file>...: drops the files from the system's memory, and prints how many of their pages stayed and how many there are. Linux and Android.
#define _GNU_SOURCE
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

int main(int count, char **files) {
    long left = 0, all = 0, page = sysconf(_SC_PAGESIZE);
    for (int at = 1; at < count; at++) {
        int file = open(files[at], O_RDONLY);
        struct stat is;
        if (file < 0) continue; // no WAL
        if (fstat(file, &is)) return 1;
        // A page that is not written yet cannot be dropped.
        if (fsync(file) || posix_fadvise(file, 0, 0, POSIX_FADV_DONTNEED)) return 1;
        long pages = (is.st_size + page - 1) / page;
        if (pages) {
            unsigned char *there = malloc(pages);
            void *map = mmap(0, is.st_size, PROT_READ, MAP_SHARED, file, 0);
            if (!there || map == MAP_FAILED || mincore(map, is.st_size, there)) return 1;
            for (long i = 0; i < pages; i++) left += there[i] & 1;
            munmap(map, is.st_size);
            free(there);
        }
        all += pages;
        close(file);
    }
    printf("%ld %ld\n", left, all);
    return all ? 0 : 1;
}
