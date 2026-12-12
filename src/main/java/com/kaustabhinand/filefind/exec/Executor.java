package com.kaustabhinand.filefind.exec;

import com.kaustabhinand.filefind.model.Expr;
import com.kaustabhinand.filefind.model.FileInfo;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributes;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class Executor {

    /** Directories that are skipped unless includeHidden is set. Compared case-insensitively. */
    private static final Set<String> PRUNED_DIRS = Set.of(
            ".git", "node_modules", "$recycle.bin", "system volume information", "AppData");

    /** Safety net against runaway recursion (e.g. reparse-point cycles). */
    private static final int MAX_DEPTH = 100;

    // Diagnostics: run with  java -Dfilefind.debug=true -jar ...  to print, every
    // 5 seconds, how many files were visited and which directory each thread is in.
    private static final boolean DEBUG = Boolean.getBoolean("filefind.debug");
    private static final ConcurrentHashMap<String, String> IN_PROGRESS = new ConcurrentHashMap<>();
    private static final AtomicLong VISITED = new AtomicLong();

    /**
     * Walks the tree and calls onMatch for every matching file as soon as it is found.
     * Returns the total number of matches.
     * onMatch may be called from several threads at once, so it must be thread-safe
     * (System.out::println is).
     */
    public static long execute(String searchpath, String filename, Expr filter,
                               Consumer<String> onMatch) {
        return execute(searchpath, filename, filter, onMatch, false);
    }

    /**
     * Same as above. By default, directories flagged hidden or system (AppData,
     * ProgramData, the recycle bin, ...) and known noise folders (.git,
     * node_modules) are skipped using the attributes the walk already has;
     * includeHidden = true searches them too. The search root itself is never skipped.
     */
    public static long execute(String searchpath, String filename, Expr filter,
                               Consumer<String> onMatch, boolean includeHidden) {
        Path root = Paths.get(searchpath);
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Invalid search path: " + searchpath);
        }

        AtomicLong count = new AtomicLong();
        Consumer<String> counting = hit -> {
            count.incrementAndGet();
            onMatch.accept(hit);
        };

        if (DEBUG) startWatchdog();

        // The root's direct files are checked inline; each subdirectory becomes one task.
        List<Callable<Void>> tasks = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (Path entry : stream) {
                BasicFileAttributes attrs;
                try {
                    attrs = Files.readAttributes(entry, BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                } catch (IOException | SecurityException e) {
                    continue; // broken junction, permission quirk
                }

                if (attrs.isDirectory()) {
                    // Junctions / mount points report isDirectory() AND isOther().
                    // Following them can loop forever, so skip them.
                    if (!attrs.isOther() && (includeHidden || !(isPruned(entry) || isHiddenOrSystem(attrs)))) {
                        tasks.add(() -> {
                            walk(entry, counting, filename, filter, includeHidden);
                            return null;
                        });
                    }
                } else if (!attrs.isSymbolicLink()) {
                    check(entry, counting, filename, filter);
                }
            }
        } catch (IOException | SecurityException | DirectoryIteratorException e) {
            return count.get(); // root can't be listed - nothing to search
        }

        if (!tasks.isEmpty()) {
            int threads = Math.min(tasks.size(),
                    Math.max(2, Runtime.getRuntime().availableProcessors()));
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                pool.invokeAll(tasks);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pool.shutdownNow();
            }
        }

        return count.get();
    }

    /** Sequential walk of one subtree; runs on a pool thread. */
    private static void walk(Path start, Consumer<String> onMatch, String filename,
                             Expr filter, boolean includeHidden) {
        try {
            Files.walkFileTree(start, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (DEBUG) IN_PROGRESS.put(Thread.currentThread().getName(), dir.toString());
                    if (!dir.equals(start)) {
                        // Junctions / reparse points: never descend (cycle risk).
                        if (attrs.isOther()) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        if (!includeHidden && (isPruned(dir) || isHiddenOrSystem(attrs))) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (DEBUG) VISITED.incrementAndGet();
                    // Skip symlinks. Directories only reach here when MAX_DEPTH is hit.
                    if (!attrs.isSymbolicLink() && !attrs.isDirectory()) {
                        check(file, onMatch, filename, filter);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE; // access denied etc. - skip it
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | SecurityException e) {
            // Failure is isolated to this subtree.
        } finally {
            if (DEBUG) IN_PROGRESS.remove(Thread.currentThread().getName());
        }
    }

    private static void check(Path path, Consumer<String> onMatch, String filename, Expr filter) {
        try {
            if (matches(path, filename, filter)) {
                onMatch.accept(path.toAbsolutePath().toString());
            }
        } catch (Exception e) {
            // Skip files we can't read attributes for
        }
    }

    private static void startWatchdog() { // Debug stuff, can be removed
        Thread t = new Thread(() -> {
            long last = -1;
            while (true) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
                long now = VISITED.get();
                System.err.println("[debug] files visited: " + now + (now == last ? "  (NO PROGRESS)" : ""));
                last = now;
                IN_PROGRESS.forEach((thread, dir) -> System.err.println("[debug]   " + thread + " -> " + dir));
            }
        }, "filefind-watchdog");
        t.setDaemon(true);
        t.start();
    }

    /** Windows hidden/system flag, read from attributes we already have (no extra syscall). */
    private static boolean isHiddenOrSystem(BasicFileAttributes attrs) {
        return attrs instanceof DosFileAttributes dos && (dos.isHidden() || dos.isSystem());
    }

    private static boolean isPruned(Path dir) {
        Path name = dir.getFileName();
        return name != null && PRUNED_DIRS.contains(name.toString().toLowerCase(Locale.ROOT));
    }

    /** Exact filename check (case-insensitive) first, then the filter tree, if any. */
    public static boolean matches(Path path, String filename, Expr filter) {
        if (filename != null && !path.getFileName().toString().equalsIgnoreCase(filename)) {
            return false;
        }
        return filter == null || filter.eval(new FileInfo(path));
    }
}