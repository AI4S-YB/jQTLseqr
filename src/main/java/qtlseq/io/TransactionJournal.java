package qtlseq.io;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/** Immutable PREPARED records, completion publication, and idempotent recovery. */
final class TransactionJournal {
    static final String PREPARED = "PREPARED";
    static final String COMPLETED = "COMPLETED";
    private static final String COMPLETE_HEADER = "QTLSEQ-COMPLETED-1\n";
    private static final int MAX_METADATA = 16 * 1024 * 1024;

    static final class Directory {
        final Path path;
        final String fileKey;

        Directory(Path path, String fileKey) {
            this.path = path;
            this.fileKey = fileKey;
        }
    }

    static final class Entry {
        final Path target;
        final Path staged;
        final Path backup;
        String stagedKey;
        TransactionFiles.Identity previous;
        TransactionFiles.Identity next;

        Entry(Path target, Path dir, String id, int index) {
            this.target = target;
            staged = dir.resolve(index + ".new");
            backup = dir.resolve(index + ".previous-" + id + ".tmp");
        }
    }

    final String id;
    final List<Directory> directories;
    final List<Entry> entries;
    final byte[] prepared;
    final byte[] completed;

    TransactionJournal(String id, Collection<Directory> directories, List<Entry> entries) throws IOException {
        this(id, new ArrayList<>(directories), new ArrayList<>(entries), null);
    }

    private TransactionJournal(String id, List<Directory> directories, List<Entry> entries,
            byte[] serialized) throws IOException {
        this.id = id;
        this.directories = directories;
        this.entries = entries;
        prepared = serialized == null ? serialize() : serialized;
        byte[] header = (COMPLETE_HEADER + TransactionFiles.sha256(prepared) + "\n")
                .getBytes(StandardCharsets.UTF_8);
        completed = Arrays.copyOf(header, header.length + prepared.length);
        System.arraycopy(prepared, 0, completed, header.length, prepared.length);
    }

    List<Path> parents() {
        List<Path> parents = new ArrayList<>();
        for (Directory dir : directories) {
            parents.add(dir.path.getParent());
        }
        return parents;
    }

    private Path completion() {
        return directories.get(0).path.resolve(COMPLETED);
    }

    void prepare(OutputTransaction.Checkpoint checkpoint) throws IOException {
        for (int i = 0; i < directories.size(); i++) {
            Directory dir = directories.get(i);
            Path temp = dir.path.resolve(PREPARED + ".tmp");
            TransactionFiles.writeNew(temp, prepared);
            checkpoint.at("before-prepared-" + i);
            publish(temp, dir.path.resolve(PREPARED));
            TransactionFiles.forceDirectory(dir.path);
            checkpoint.at("after-prepared-" + i);
        }
    }

    void complete(OutputTransaction.Checkpoint checkpoint) throws IOException {
        complete(checkpoint, true);
    }

    void complete(OutputTransaction.Checkpoint checkpoint, boolean verifyContent) throws IOException {
        validateInstalled(verifyContent);
        Path temp = completion().resolveSibling(COMPLETED + ".tmp");
        TransactionFiles.writeNew(temp, completed);
        checkpoint.at("before-complete");
        publish(temp, completion());
        // This rename is the commit point. Recovery recognizes it even if the
        // process stops before the in-memory flag or directory force below.
        checkpoint.at("after-complete");
        TransactionFiles.forceDirectory(completion().getParent());
    }

    private static void publish(Path from, Path to) throws IOException {
        if (TransactionFiles.exists(to)) {
            throw new IOException("transaction metadata already exists; preserving it: " + to);
        }
        // In particular, do not emulate an atomic completion marker by copying.
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
    }

    boolean isCommitted() throws IOException {
        if (!TransactionFiles.exists(completion())) {
            return false;
        }
        requireBytes(completion(), completed);
        return true;
    }

    boolean affects(Path target) throws IOException {
        String key = TransactionFiles.exists(target)
                && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) ? TransactionFiles.key(target) : "";
        for (Entry entry : entries) {
            if (entry.target.equals(target) || (!key.isEmpty() && (key.equals(entry.next.fileKey)
                    || entry.previous != null && key.equals(entry.previous.fileKey)))) {
                return true;
            }
        }
        return false;
    }

    private void validateDirectories(boolean allowMissing) throws IOException {
        for (Directory dir : directories) {
            if (!TransactionFiles.exists(dir.path)) {
                if (allowMissing) { continue; }
                throw new IOException("transaction directory missing; manual recovery required: " + dir.path);
            }
            BasicFileAttributes attrs = Files.readAttributes(dir.path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isDirectory() || !dir.path.getParent().toRealPath().equals(dir.path.getParent())
                    || !dir.fileKey.isEmpty() && !dir.fileKey.equals(TransactionFiles.key(dir.path))) {
                throw new IOException("transaction directory changed; preserving it: " + dir.path);
            }
        }
    }

    private boolean originalsInPlace() throws IOException {
        for (Entry entry : entries) {
            if (entry.previous == null ? TransactionFiles.exists(entry.target)
                    : !entry.previous.matches(entry.target)) {
                return false;
            }
        }
        return true;
    }

    void validateInstalled() throws IOException {
        validateInstalled(true);
    }

    void validateInstalled(boolean verifyContent) throws IOException {
        validateDirectories(true); // completed cleanup may already have removed a replica
        for (Entry entry : entries) {
            entry.next.requireInLock(entry.target, verifyContent);
        }
    }

    /** No target is removed before we know both its identity and how to restore it. */
    void rollback(OutputTransaction.Mover mover, OutputTransaction.Deleter deleter,
            OutputTransaction.Checkpoint checkpoint) throws IOException {
        boolean originals = originalsInPlace();
        validateDirectories(originals);
        for (Directory dir : directories) {
            Path replica = dir.path.resolve(PREPARED);
            if (TransactionFiles.exists(replica)) {
                requireBytes(replica, prepared);
            } else if (!originals) {
                throw new IOException("PREPARED replica missing; manual recovery required: " + replica);
            }
        }
        // Validate the entire rollback before changing even its first target.
        for (Entry entry : entries) {
            if (TransactionFiles.exists(entry.staged)) { entry.next.require(entry.staged); }
            boolean backup = TransactionFiles.exists(entry.backup);
            if (backup) {
                if (entry.previous == null) {
                    throw new IOException("unexpected backup; preserving it: " + entry.backup);
                }
                entry.previous.require(entry.backup);
            }
            if (TransactionFiles.exists(entry.target)) {
                boolean old = entry.previous != null && entry.previous.matches(entry.target);
                if (!old) {
                    entry.next.require(entry.target);
                    if (TransactionFiles.exists(entry.staged) || entry.previous != null && !backup) {
                        throw new IOException("ambiguous transaction files; preserving them: " + entry.target);
                    }
                }
            } else if (entry.previous != null && !backup) {
                throw new IOException("previous output missing; manual recovery required: " + entry.target);
            }
        }
        IOException failure = null;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            try {
                if (TransactionFiles.exists(entry.target)
                        && (entry.previous == null || !entry.previous.matches(entry.target))) {
                    // Keep the new bytes too if restoring the old file then fails.
                    move(mover, checkpoint, "rollback-uninstall-" + i, entry.target, entry.staged);
                }
                if (entry.previous != null && !TransactionFiles.exists(entry.target)) {
                    move(mover, checkpoint, "restore-" + i, entry.backup, entry.target);
                }
            } catch (IOException e) {
                if (failure == null) { failure = e; } else { failure.addSuppressed(e); }
            }
        }
        if (failure != null) {
            throw failure; // no cleanup: the journal and every remaining backup stay recoverable
        }
        if (!originalsInPlace()) {
            throw new IOException("rollback incomplete; transaction retained: " + id);
        }
        cleanup(false, deleter, checkpoint);
    }

    static void move(OutputTransaction.Mover mover, OutputTransaction.Checkpoint checkpoint,
            String name, Path from, Path to) throws IOException {
        checkpoint.at("before-" + name);
        mover.move(from, to);
        TransactionFiles.forceDirectory(from.getParent());
        TransactionFiles.forceDirectory(to.getParent());
        checkpoint.at("after-" + name);
    }

    /** Cleanup is deliberately outside the commit/rollback decision. */
    void cleanup(boolean committed, OutputTransaction.Deleter deleter,
            OutputTransaction.Checkpoint checkpoint) throws IOException {
        cleanup(committed, deleter, checkpoint, true);
    }

    void cleanup(boolean committed, OutputTransaction.Deleter deleter,
            OutputTransaction.Checkpoint checkpoint, boolean verifyContent) throws IOException {
        if (committed) {
            if (!isCommitted()) { throw new IOException("completion marker missing: " + completion()); }
            validateInstalled(verifyContent);
        } else if (!originalsInPlace()) {
            throw new IOException("cannot clean an unrestored transaction: " + id);
        }
        validateDirectories(true);
        refuseUnknownFiles();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            remove(entry.staged, entry.next, deleter);
            if (TransactionFiles.exists(entry.backup)) {
                if (entry.previous == null) { throw new IOException("unexpected backup: " + entry.backup); }
                remove(entry.backup, entry.previous, deleter);
            }
            checkpoint.at("after-cleanup-entry-" + i);
        }
        // Do not remove any PREPARED replica until all data cleanup succeeded.
        for (Directory dir : directories) {
            removeBytes(dir.path.resolve(PREPARED + ".tmp"), prepared, deleter);
        }
        removeBytes(completion().resolveSibling(COMPLETED + ".tmp"), completed, deleter);
        for (int i = directories.size() - 1; i > 0; i--) {
            Directory dir = directories.get(i);
            removeBytes(dir.path.resolve(PREPARED), prepared, deleter);
            removeDirectory(dir, deleter);
        }
        Directory coordinator = directories.get(0);
        removeBytes(coordinator.path.resolve(PREPARED), prepared, deleter);
        // COMPLETED embeds the whole manifest: a crash after removing PREPARED
        // is still recognizably committed. Remove this last, never first.
        if (committed) { removeBytes(completion(), completed, deleter); }
        removeDirectory(coordinator, deleter);
    }

    private void refuseUnknownFiles() throws IOException {
        Set<Path> known = new HashSet<>();
        for (Entry entry : entries) { known.add(entry.staged); known.add(entry.backup); }
        for (Directory dir : directories) {
            known.add(dir.path.resolve(PREPARED));
            known.add(dir.path.resolve(PREPARED + ".tmp"));
        }
        known.add(completion());
        known.add(completion().resolveSibling(COMPLETED + ".tmp"));
        for (Directory dir : directories) {
            if (!TransactionFiles.exists(dir.path)) { continue; }
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir.path)) {
                for (Path path : files) {
                    if (!known.contains(path)) {
                        throw new IOException("unrecognized file in transaction directory; preserving it: " + path);
                    }
                }
            }
        }
    }

    private static void remove(Path path, TransactionFiles.Identity identity,
            OutputTransaction.Deleter deleter) throws IOException {
        if (TransactionFiles.exists(path)) {
            identity.require(path);
            deleter.delete(path);
            TransactionFiles.forceDirectory(path.getParent());
        }
    }

    private static void requireBytes(Path path, byte[] expected) throws IOException {
        if (!Arrays.equals(metadata(path), expected)) {
            throw new IOException("invalid transaction metadata; preserving it: " + path);
        }
    }

    private static void removeBytes(Path path, byte[] expected, OutputTransaction.Deleter deleter)
            throws IOException {
        if (TransactionFiles.exists(path)) {
            requireBytes(path, expected);
            deleter.delete(path);
            TransactionFiles.forceDirectory(path.getParent());
        }
    }

    private static void removeDirectory(Directory dir, OutputTransaction.Deleter deleter) throws IOException {
        if (TransactionFiles.exists(dir.path)) {
            // Nonrecursive: never delete an unexpected user file or directory.
            deleter.delete(dir.path);
            TransactionFiles.forceDirectory(dir.path.getParent());
        }
    }

    static List<TransactionJournal> find(Path parent) throws IOException {
        List<TransactionJournal> journals = new ArrayList<>();
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(parent, TransactionFiles.PREFIX + "*")) {
            for (Path dir : dirs) {
                String suffix = dir.getFileName().toString().substring(TransactionFiles.PREFIX.length());
                try {
                    if (!UUID.fromString(suffix).toString().equals(suffix)) { continue; }
                } catch (IllegalArgumentException notOurs) { continue; }
                TransactionJournal journal = load(dir);
                if (journal != null) { journals.add(journal); }
            }
        }
        return journals;
    }

    static TransactionJournal load(Path dir) throws IOException {
        if (!TransactionFiles.exists(dir)) { return null; }
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("not a transaction directory (symlinks refused): " + dir);
        }
        Path preparedPath = dir.resolve(PREPARED);
        byte[] bytes;
        if (TransactionFiles.exists(preparedPath)) {
            bytes = metadata(preparedPath);
        } else if (TransactionFiles.exists(dir.resolve(COMPLETED))) {
            byte[] marker = metadata(dir.resolve(COMPLETED));
            byte[] header = COMPLETE_HEADER.getBytes(StandardCharsets.UTF_8);
            int offset = header.length + 65;
            if (marker.length < offset || !Arrays.equals(header, Arrays.copyOf(marker, header.length))
                    || marker[offset - 1] != '\n') {
                throw new IOException("invalid completion marker: " + dir);
            }
            bytes = Arrays.copyOfRange(marker, offset, marker.length);
            String sha = new String(marker, header.length, 64, StandardCharsets.UTF_8);
            if (!sha.equals(TransactionFiles.sha256(bytes))) {
                throw new IOException("completion manifest hash mismatch: " + dir);
            }
        } else if (TransactionFiles.exists(dir.resolve(PREPARED + ".tmp"))) {
            // A fully written candidate can survive a stop just before its
            // publication rename. Originals are still intact, and recovery can
            // safely discard this generation instead of leaking its staging.
            bytes = metadata(dir.resolve(PREPARED + ".tmp"));
        } else {
            return null; // only staged bytes; no target can have been mutated yet
        }
        try {
            Properties p = new Properties();
            p.load(new StringReader(new String(bytes, StandardCharsets.UTF_8)));
            if (!"1".equals(required(p, "format")) || !PREPARED.equals(required(p, "state"))) {
                throw new IllegalArgumentException("unsupported manifest format/state");
            }
            String id = required(p, "id");
            if (!UUID.fromString(id).toString().equals(id)
                    || !dir.getFileName().toString().equals(TransactionFiles.PREFIX + id)) {
                throw new IllegalArgumentException("transaction id mismatch");
            }
            int directoryCount = count(p, "directory.count");
            List<Directory> directories = new ArrayList<>();
            Map<Path, Directory> byParent = new LinkedHashMap<>();
            for (int i = 0; i < directoryCount; i++) {
                Path path = absolute(required(p, "directory." + i + ".path"));
                if (!path.getFileName().toString().equals(TransactionFiles.PREFIX + id)
                        || byParent.containsKey(path.getParent())) {
                    throw new IllegalArgumentException("invalid/duplicate directory");
                }
                Directory d = new Directory(path, required(p, "directory." + i + ".key"));
                directories.add(d);
                byParent.put(path.getParent(), d);
            }
            if (directories.stream().noneMatch(d -> d.path.equals(dir))) {
                throw new IllegalArgumentException("manifest not in a participating directory");
            }
            List<Entry> entries = new ArrayList<>();
            Set<Path> targets = new HashSet<>();
            int entryCount = count(p, "entry.count");
            for (int i = 0; i < entryCount; i++) {
                String prefix = "entry." + i + ".";
                Path target = absolute(required(p, prefix + "target"));
                Directory d = byParent.get(target.getParent());
                if (d == null || !targets.add(target) || target.getFileName().toString().equals(TransactionFiles.LOCK)
                        || target.getFileName().toString().startsWith(TransactionFiles.PREFIX)) {
                    throw new IllegalArgumentException("invalid/duplicate target");
                }
                Entry entry = new Entry(target, d.path, id, i);
                entry.next = identity(p, prefix + "new.");
                String old = required(p, prefix + "old.exists");
                if (!old.equals("true") && !old.equals("false")) {
                    throw new IllegalArgumentException("invalid old.exists");
                }
                entry.previous = old.equals("true") ? identity(p, prefix + "old.") : null;
                entry.stagedKey = entry.next.fileKey;
                entries.add(entry);
            }
            TransactionJournal journal = new TransactionJournal(id, directories, entries, bytes);
            journal.validateDirectories(true);
            if (TransactionFiles.exists(dir.resolve(COMPLETED)) && !dir.equals(directories.get(0).path)) {
                throw new IOException("completion marker outside coordinator: " + dir);
            }
            if (TransactionFiles.exists(journal.completion())) { journal.isCommitted(); }
            return journal;
        } catch (IllegalArgumentException | NullPointerException malformed) {
            throw new IOException("invalid PREPARED transaction manifest: " + dir, malformed);
        }
    }

    private static byte[] metadata(Path path) throws IOException {
        if (Files.size(path) > MAX_METADATA) { throw new IOException("transaction metadata too large: " + path); }
        return TransactionFiles.readRegular(path);
    }

    private static String required(Properties p, String key) {
        String value = p.getProperty(key);
        if (value == null) { throw new IllegalArgumentException("missing " + key); }
        return value;
    }

    private static int count(Properties p, String key) {
        int count = Integer.parseInt(required(p, key));
        if (count < 1 || count > 10000) { throw new IllegalArgumentException("invalid " + key); }
        return count;
    }

    private static Path absolute(String text) {
        Path path = Paths.get(text);
        if (!path.isAbsolute() || !path.normalize().equals(path) || path.getFileName() == null) {
            throw new IllegalArgumentException("not a canonical absolute file path");
        }
        return path;
    }

    private static TransactionFiles.Identity identity(Properties p, String prefix) {
        String sha = required(p, prefix + "sha256");
        if (!sha.matches("[0-9a-f]{64}")) { throw new IllegalArgumentException("invalid SHA-256"); }
        return new TransactionFiles.Identity(required(p, prefix + "key"), sha);
    }

    private byte[] serialize() throws IOException {
        Properties p = new Properties();
        p.setProperty("format", "1");
        p.setProperty("state", PREPARED);
        p.setProperty("id", id);
        p.setProperty("directory.count", Integer.toString(directories.size()));
        for (int i = 0; i < directories.size(); i++) {
            p.setProperty("directory." + i + ".path", directories.get(i).path.toString());
            p.setProperty("directory." + i + ".key", directories.get(i).fileKey);
        }
        p.setProperty("entry.count", Integer.toString(entries.size()));
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            String prefix = "entry." + i + ".";
            p.setProperty(prefix + "target", entry.target.toString());
            putIdentity(p, prefix + "new.", entry.next);
            p.setProperty(prefix + "old.exists", Boolean.toString(entry.previous != null));
            if (entry.previous != null) { putIdentity(p, prefix + "old.", entry.previous); }
        }
        StringWriter out = new StringWriter();
        p.store(out, "qtlseq output transaction; do not edit");
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void putIdentity(Properties p, String prefix, TransactionFiles.Identity identity) {
        p.setProperty(prefix + "key", identity.fileKey);
        p.setProperty(prefix + "sha256", identity.sha256);
    }
}
