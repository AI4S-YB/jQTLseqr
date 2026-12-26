package qtlseq.io;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;

/** Filesystem primitives shared by output transactions and their guarded reader. */
final class TransactionFiles {
    static final String PREFIX = ".qtlseq-txn-";
    static final String LOCK = ".qtlseq-output.lock";
    private static final ReentrantLock JVM_LOCK = new ReentrantLock();

    private TransactionFiles() { }

    static boolean exists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    static Path canonicalTarget(Path path) throws IOException {
        // Resolve the parent before lexical normalization: link/../file need
        // not name the same inode as file when link points into another tree.
        Path absolute = path.toAbsolutePath();
        if (absolute.getFileName() == null || absolute.getParent() == null
                || absolute.getFileName().toString().equals(".") || absolute.getFileName().toString().equals("..")) {
            throw new IOException("output is not a file: " + path);
        }
        return absolute.getParent().toRealPath().resolve(absolute.getFileName());
    }

    static void regularOrAbsent(Path path) throws IOException {
        if (exists(path) && !Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
            throw new IOException("not a regular file (directories and symlinks are refused): " + path);
        }
    }

    static String key(Path path) throws IOException {
        Object key = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS).fileKey();
        return key == null ? "" : key.toString();
    }

    static Path privateDirectory(Path parent, String id) throws IOException {
        Path dir = parent.resolve(PREFIX + id);
        try {
            Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException e) {
            Files.createDirectory(dir);
        }
        forceDirectory(parent);
        return dir;
    }

    static void privateFile(Path path) throws IOException {
        try {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException e) {
            Files.createFile(path);
        }
    }

    static void forceFile(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS)) {
            channel.force(true);
        }
    }

    static void forceDirectory(Path dir) throws IOException {
        // Java's Windows provider cannot open directories for fsync. File contents
        // are still forced there; directory durability across power loss is an OS
        // limitation, not an excuse to skip the process-interruption protocol.
        if (System.getProperty("os.name").startsWith("Windows")) {
            return;
        }
        try (FileChannel channel = FileChannel.open(dir, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    static byte[] readRegular(Path path) throws IOException {
        regularOrAbsent(path);
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return in.readAllBytes();
        }
    }

    static void writeNew(Path path, byte[] bytes) throws IOException {
        String createdKey;
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            createdKey = key(path);
            try {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            } catch (IOException | RuntimeException failure) {
                // Only this CREATE_NEW file is ours, including a partial disk-full
                // write. Never remove a replacement symlink or another inode.
                try {
                    if (sameKey(path, createdKey)) {
                        Files.delete(path);
                    }
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }
    }

    static boolean sameKey(Path path, String expected) throws IOException {
        return exists(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && (expected.isEmpty() || expected.equals(key(path)));
    }

    static String sha256(byte[] bytes) {
        MessageDigest digest = digest();
        return hex(digest.digest(bytes));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >>> 4) & 15, 16));
            out.append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    static final class Identity {
        final String fileKey;
        final String sha256;
        final long size;
        final java.nio.file.attribute.FileTime lastModified;

        Identity(String fileKey, String sha256) {
            this(fileKey, sha256, -1L, null);
        }

        Identity(String fileKey, String sha256, long size, java.nio.file.attribute.FileTime lastModified) {
            this.fileKey = fileKey;
            this.sha256 = sha256;
            this.size = size;
            this.lastModified = lastModified;
        }

        static Identity read(Path path) throws IOException {
            regularOrAbsent(path);
            BasicFileAttributes before = Files.readAttributes(path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            MessageDigest digest = digest();
            try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            }
            BasicFileAttributes after = Files.readAttributes(path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            String key = before.fileKey() == null ? "" : before.fileKey().toString();
            if (!after.isRegularFile() || !key.equals(after.fileKey() == null ? "" : after.fileKey().toString())
                    || before.size() != after.size()
                    || !before.lastModifiedTime().equals(after.lastModifiedTime())) {
                throw new IOException("file changed while checking transaction integrity: " + path);
            }
            return new Identity(key, hex(digest.digest()), after.size(), after.lastModifiedTime());
        }

        boolean matches(Path path) throws IOException {
            if (!sameKey(path, fileKey)) {
                return false;
            }
            Identity actual = read(path);
            return sha256.equals(actual.sha256);
        }

        void require(Path path) throws IOException {
            if (!matches(path)) {
                throw new IOException("transaction file changed; preserving it for manual recovery: " + path);
            }
        }

        /** Fast inode+size+mtime re-check used only inside the same exclusive-lock commit after Pass-1 SHA-256. */
        void requireInLock(Path path, boolean verifyContent) throws IOException {
            if (verifyContent || lastModified == null || size < 0) {
                require(path);
                return;
            }
            if (!exists(path)) {
                throw new IOException("transaction file changed; preserving it for manual recovery: " + path);
            }
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            String actualKey = attrs.fileKey() == null ? "" : attrs.fileKey().toString();
            if (!attrs.isRegularFile()
                    || (!fileKey.isEmpty() && !fileKey.equals(actualKey))
                    || attrs.size() != size
                    || !lastModified.equals(attrs.lastModifiedTime())) {
                throw new IOException("transaction file changed; preserving it for manual recovery: " + path);
            }
        }
    }

    /** A JVM mutex avoids overlapping Java locks; sorted OS locks protect other processes. */
    static final class Locks implements AutoCloseable {
        private final List<FileChannel> channels = new ArrayList<>();
        private final List<FileLock> locks = new ArrayList<>();

        private Locks() { }

        static Locks acquire(Collection<Path> parents, boolean shared) throws IOException {
            JVM_LOCK.lock();
            Locks result = new Locks();
            try {
                for (Path parent : new TreeSet<>(parents)) {
                    Path path = parent.resolve(LOCK);
                    regularOrAbsent(path);
                    FileChannel channel = shared
                            ? FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)
                            : FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                                    LinkOption.NOFOLLOW_LINKS);
                    result.channels.add(channel);
                    result.locks.add(channel.lock(0, Long.MAX_VALUE, shared));
                    if (!shared) {
                        forceDirectory(parent);
                    }
                }
                return result;
            } catch (IOException | RuntimeException failure) {
                try {
                    result.close();
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        @Override
        public void close() throws IOException {
            IOException failure = null;
            try {
                for (int i = locks.size() - 1; i >= 0; i--) {
                    try {
                        locks.get(i).release();
                    } catch (IOException e) {
                        if (failure == null) { failure = e; } else { failure.addSuppressed(e); }
                    }
                }
                for (int i = channels.size() - 1; i >= 0; i--) {
                    try {
                        channels.get(i).close();
                    } catch (IOException e) {
                        if (failure == null) { failure = e; } else { failure.addSuppressed(e); }
                    }
                }
            } finally {
                JVM_LOCK.unlock();
            }
            if (failure != null) {
                throw failure;
            }
        }
    }
}
