package qtlseq.io;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite.
 */

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Result files of one command, with a recoverable generation boundary.
 *
 * Targets must be regular files or absent, never directories or symlinks.
 * Canonical parents and existing-file identities reject physical aliases and
 * hardlinked duplicate outputs. An input may also be an output: callers read
 * the input completely before staging its replacement.
 *
 * Each target parent holds a private .qtlseq-txn-UUID directory. Before any
 * target rename, every directory receives the same forced PREPARED manifest
 * (old/new identities and SHA-256). A forced, atomically renamed COMPLETED
 * record in the first directory is the commit point. It binds and embeds the
 * manifest. Until then, guarded TSV readers reject the entire generation.
 *
 * Failed restoration retains the journal and backups. recover(target), also
 * called by the next transaction staging that target, restores an incomplete
 * generation or finishes a committed generation's cleanup. Cleanup failures
 * after the commit point NEVER roll back committed outputs. Normal cleanup
 * removes journals only after data cleanup, leaving just a directory lock file.
 */
public final class OutputTransaction implements AutoCloseable {
    interface Mover { void move(Path from, Path to) throws IOException; }
    interface Deleter { void delete(Path path) throws IOException; }
    interface Checkpoint { void at(String name) throws IOException; }
    private static final Checkpoint NO_CHECKPOINT = name -> { };

    /** The new generation is committed; only garbage collection failed. */
    public static final class CommittedCleanupException extends IOException {
        private static final long serialVersionUID = 1L;

        CommittedCleanupException(String id, Throwable cause) {
            super("output transaction " + id + " committed; cleanup incomplete (recover remaining transaction files)", cause);
        }
    }

    private enum State { OPEN, COMMITTED, ABORTED }
    private final String id = UUID.randomUUID().toString();
    private final List<TransactionJournal.Entry> entries = new ArrayList<>();
    private final Map<Path, TransactionJournal.Directory> directories = new LinkedHashMap<>();
    private final Mover mover;
    private final Deleter deleter;
    private final Checkpoint checkpoint;
    private State state = State.OPEN;
    private boolean failed;

    OutputTransaction(Mover mover) {
        this(mover, Files::delete, NO_CHECKPOINT);
    }

    OutputTransaction(Mover mover, Deleter deleter, Checkpoint checkpoint) {
        this.mover = mover;
        this.deleter = deleter;
        this.checkpoint = checkpoint;
    }

    public static OutputTransaction open() {
        return new OutputTransaction(OutputTransaction::atomicMove);
    }

    public OutputTransaction csv(DataFrame df, Path target) throws IOException {
        Path temp = stage(target);
        try {
            CsvWriter.writeCsv(df, temp);
        } catch (IOException e) {
            failed = true;
            throw cannotWrite(target, e);
        } catch (RuntimeException | Error e) {
            failed = true;
            throw e;
        }
        return this;
    }

    public OutputTransaction tsv(DataFrame df, Path target) throws IOException {
        Path temp = stage(target);
        try {
            CsvWriter.writeInternalTsv(df, temp);
        } catch (IOException e) {
            failed = true;
            throw cannotWrite(target, e);
        } catch (RuntimeException | Error e) {
            failed = true;
            throw e;
        }
        return this;
    }

    public OutputTransaction bytes(byte[] data, Path target) throws IOException {
        Path temp = stage(target);
        try {
            Files.write(temp, data, java.nio.file.StandardOpenOption.WRITE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            failed = true;
            throw cannotWrite(target, e);
        } catch (RuntimeException | Error e) {
            failed = true;
            throw e;
        }
        return this;
    }

    public OutputTransaction text(CharSequence text, Path target, Charset charset) throws IOException {
        return bytes(text.toString().getBytes(charset), target);
    }

    /** Commit once. A repeated call is rejected without touching any path. */
    public void commit() throws IOException {
        requireOpen();
        if (failed) { throw new IllegalStateException("cannot commit a failed output transaction"); }
        if (entries.isEmpty()) { state = State.COMMITTED; return; }
        try (TransactionFiles.Locks ignored = TransactionFiles.Locks.acquire(directories.keySet(), false)) {
            TransactionJournal journal = null;
            try {
                validateTargets();
                for (TransactionJournal.Entry entry : entries) {
                    if (!TransactionFiles.sameKey(entry.staged, entry.stagedKey)) {
                        throw new IOException("staged output changed; preserving it: " + entry.staged);
                    }
                    if (TransactionFiles.exists(entry.backup)) {
                        throw new IOException("backup path already exists; preserving it: " + entry.backup);
                    }
                    TransactionFiles.forceFile(entry.staged);
                    entry.next = TransactionFiles.Identity.read(entry.staged);
                    entry.previous = TransactionFiles.exists(entry.target)
                            ? TransactionFiles.Identity.read(entry.target) : null;
                }
                boolean verifyContent = checkpoint != NO_CHECKPOINT;
                journal = new TransactionJournal(id, directories.values(), entries);
                journal.prepare(checkpoint);
                for (int i = 0; i < entries.size(); i++) {
                    TransactionJournal.Entry entry = entries.get(i);
                    if (entry.previous != null) {
                        entry.previous.requireInLock(entry.target, verifyContent);
                        TransactionJournal.move(mover, checkpoint, "backup-" + i, entry.target, entry.backup);
                    } else if (TransactionFiles.exists(entry.target)) {
                        throw new IOException("output appeared during transaction; preserving it: " + entry.target);
                    }
                    entry.next.requireInLock(entry.staged, verifyContent);
                    TransactionJournal.move(mover, checkpoint, "install-" + i, entry.staged, entry.target);
                }
                journal.complete(checkpoint, verifyContent);
                state = State.COMMITTED;
            } catch (IOException | RuntimeException | Error failure) {
                state = State.ABORTED;
                if (journal != null) {
                    try {
                        if (journal.isCommitted()) {
                            state = State.COMMITTED;
                            throw new CommittedCleanupException(id, failure);
                        }
                    } catch (CommittedCleanupException committed) {
                        throw committed;
                    } catch (IOException invalidMarker) {
                        // An existing but invalid marker is not evidence that it
                        // is safe to undo anything. Keep both generations.
                        failure.addSuppressed(invalidMarker);
                        throw failure;
                    }
                    try {
                        journal.rollback(mover, deleter, checkpoint);
                    } catch (IOException | RuntimeException recovery) {
                        failure.addSuppressed(recovery);
                    }
                } else {
                    try { discardStaged(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                }
                throw failure;
            }
            try {
                checkpoint.at("before-cleanup");
                journal.cleanup(true, deleter, checkpoint, checkpoint != NO_CHECKPOINT);
            } catch (IOException | RuntimeException cleanup) {
                throw new CommittedCleanupException(id, cleanup);
            }
        }
    }

    public boolean isCommitted() {
        return state == State.COMMITTED;
    }

    @Override
    public void close() throws IOException {
        if (state == State.OPEN) {
            state = State.ABORTED;
            discardStaged();
        }
    }

    private void requireOpen() {
        if (state != State.OPEN) { throw new IllegalStateException("transaction already finished"); }
    }

    private Path stage(Path target) throws IOException {
        requireOpen();
        try {
            Path key = TransactionFiles.canonicalTarget(target);
            String name = key.getFileName().toString();
            if (name.equals(TransactionFiles.LOCK) || name.startsWith(TransactionFiles.PREFIX)) {
                throw new IOException("reserved transaction path: " + target);
            }
            TransactionFiles.regularOrAbsent(key);
            refuseAlias(key);
            // Recovery holds every participating directory lock, not just this
            // target's lock. Do this before creating any new staged artifact.
            recover(key);
            TransactionFiles.regularOrAbsent(key);
            refuseAlias(key);
            TransactionJournal.Directory dir = directories.get(key.getParent());
            if (dir == null) {
                Path privateDir = TransactionFiles.privateDirectory(key.getParent(), id);
                dir = new TransactionJournal.Directory(privateDir, TransactionFiles.key(privateDir));
                directories.put(key.getParent(), dir);
            }
            TransactionJournal.Entry entry = new TransactionJournal.Entry(key, dir.path, id, entries.size());
            TransactionFiles.privateFile(entry.staged);
            entry.stagedKey = TransactionFiles.key(entry.staged);
            entries.add(entry);
            return entry.staged;
        } catch (IOException e) {
            failed = true;
            throw cannotWrite(target, e);
        } catch (RuntimeException e) {
            failed = true;
            throw e;
        }
    }

    private void refuseAlias(Path target) throws IOException {
        for (TransactionJournal.Entry entry : entries) {
            if (entry.target.equals(target) || TransactionFiles.exists(target)
                    && TransactionFiles.exists(entry.target) && Files.isSameFile(target, entry.target)) {
                throw new IllegalArgumentException("two outputs write the same file: " + target);
            }
        }
    }

    private void validateTargets() throws IOException {
        for (TransactionJournal.Directory dir : directories.values()) {
            if (!Files.isDirectory(dir.path, LinkOption.NOFOLLOW_LINKS)
                    || !dir.fileKey.equals(TransactionFiles.key(dir.path))
                    || !dir.path.getParent().toRealPath().equals(dir.path.getParent())) {
                throw new IOException("staging directory changed; preserving it: " + dir.path);
            }
        }
        for (int i = 0; i < entries.size(); i++) {
            Path target = entries.get(i).target;
            TransactionFiles.regularOrAbsent(target);
            for (int j = 0; j < i; j++) {
                Path other = entries.get(j).target;
                if (target.equals(other) || TransactionFiles.exists(target)
                        && TransactionFiles.exists(other) && Files.isSameFile(target, other)) {
                    throw new IllegalArgumentException("two outputs write the same file: " + target);
                }
            }
            for (TransactionJournal pending : TransactionJournal.find(target.getParent())) {
                if (!pending.id.equals(id) && pending.affects(target)) {
                    throw new IOException("output has a pending transaction; recover and retry: " + target);
                }
            }
        }
    }

    private void discardStaged() throws IOException {
        IOException failure = null;
        for (TransactionJournal.Entry entry : entries) {
            try {
                TransactionJournal.Directory owner = directories.get(entry.target.getParent());
                if (!Files.isDirectory(owner.path, LinkOption.NOFOLLOW_LINKS)
                        || !owner.fileKey.equals(TransactionFiles.key(owner.path))
                        || !owner.path.getParent().toRealPath().equals(owner.path.getParent())) {
                    throw new IOException("staging directory changed; preserving it: " + owner.path);
                }
                if (TransactionFiles.exists(entry.staged)) {
                    if (!TransactionFiles.sameKey(entry.staged, entry.stagedKey)) {
                        throw new IOException("staged path changed; preserving it: " + entry.staged);
                    }
                    deleter.delete(entry.staged);
                }
            } catch (IOException e) {
                if (failure == null) { failure = e; } else { failure.addSuppressed(e); }
            }
        }
        for (TransactionJournal.Directory dir : directories.values()) {
            try {
                if (TransactionFiles.exists(dir.path)) {
                    if (!Files.isDirectory(dir.path, LinkOption.NOFOLLOW_LINKS)
                            || !dir.fileKey.equals(TransactionFiles.key(dir.path))) {
                        throw new IOException("staging directory changed; preserving it: " + dir.path);
                    }
                    deleter.delete(dir.path); // only if empty, never recursive
                }
            } catch (IOException e) {
                if (failure == null) { failure = e; } else { failure.addSuppressed(e); }
            }
        }
        if (failure != null) { throw failure; }
    }

    /** Restore a crashed, uncommitted generation, or finish committed cleanup. */
    public static void recover(Path target) throws IOException {
        recover(target, OutputTransaction::atomicMove, Files::delete, NO_CHECKPOINT);
    }

    static void recover(Path target, Mover mover, Deleter deleter, Checkpoint checkpoint) throws IOException {
        Path key = TransactionFiles.canonicalTarget(target);
        for (TransactionJournal pending : TransactionJournal.find(key.getParent())) {
            if (!pending.affects(key)) { continue; }
            Path replica = key.getParent().resolve(TransactionFiles.PREFIX + pending.id);
            try (TransactionFiles.Locks ignored = TransactionFiles.Locks.acquire(pending.parents(), false)) {
                TransactionJournal current = TransactionJournal.load(replica);
                if (current == null) { continue; } // another process finished while we waited
                if (current.isCommitted()) {
                    current.cleanup(true, deleter, checkpoint);
                } else {
                    current.rollback(mover, deleter, checkpoint);
                }
            }
        }
    }

    /** The only addition to CsvWriter's read path; CSV/TSV serialization is unchanged. */
    static byte[] readVerifiedBytes(Path file) throws IOException {
        Path key = TransactionFiles.canonicalTarget(file);
        if (Files.isSymbolicLink(key)) { key = key.toRealPath(); }
        Path parent = key.getParent();
        if (!TransactionFiles.exists(parent.resolve(TransactionFiles.LOCK))) {
            List<TransactionJournal> before = TransactionJournal.find(parent);
            checkReadable(before, key);
            byte[] bytes = TransactionFiles.readRegular(key);
            // A writer always creates its permanent lock before PREPARED or a
            // target rename. If the lock appeared, repeat under that lock.
            if (!TransactionFiles.exists(parent.resolve(TransactionFiles.LOCK))) {
                checkReadBytes(TransactionJournal.find(parent), key, bytes);
                return bytes;
            }
        }
        try (TransactionFiles.Locks ignored = TransactionFiles.Locks.acquire(Arrays.asList(parent), true)) {
            List<TransactionJournal> journals = TransactionJournal.find(parent);
            checkReadable(journals, key);
            byte[] bytes = TransactionFiles.readRegular(key);
            checkReadBytes(journals, key, bytes);
            return bytes;
        }
    }

    private static void checkReadable(List<TransactionJournal> journals, Path key) throws IOException {
        for (TransactionJournal journal : journals) {
            if (journal.affects(key) && !journal.isCommitted()) {
                throw new IOException("incomplete output transaction " + journal.id + " for " + key
                        + "; recover it before reading or start a new output transaction");
            }
        }
    }

    private static void checkReadBytes(List<TransactionJournal> journals, Path key, byte[] bytes)
            throws IOException {
        checkReadable(journals, key);
        for (TransactionJournal journal : journals) {
            if (!journal.affects(key)) { continue; }
            boolean matches = false;
            for (TransactionJournal.Entry entry : journal.entries) {
                if ((entry.target.equals(key) || !entry.next.fileKey.isEmpty()
                        && entry.next.fileKey.equals(TransactionFiles.key(key)))
                        && entry.next.sha256.equals(TransactionFiles.sha256(bytes))) {
                    matches = true;
                    break;
                }
            }
            if (!matches) { throw new IOException("completed transaction output changed; refusing to read: " + key); }
        }
    }

    private static IOException cannotWrite(Path target, IOException cause) {
        return new IOException("cannot write " + target + " (" + cause.getClass().getSimpleName()
                + (cause.getMessage() == null ? "" : ": " + cause.getMessage()) + ")", cause);
    }

    static void atomicMove(Path from, Path to) throws IOException {
        if (TransactionFiles.exists(to)) {
            throw new IOException("transaction rename destination appeared; preserving it: " + to);
        }
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }
}
