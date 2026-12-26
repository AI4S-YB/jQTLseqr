package qtlseq.io;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Result files of a command are written as a transaction: every file is
 * staged in its final directory and renamed only when all of them are
 * complete; a failure leaves the previous files as they were and no
 * temporary behind (plan section 6.3).
 */
class OutputTransactionTest {

    @TempDir
    Path tmp;

    private static DataFrame frame(int rows) {
        DataFrame df = new DataFrame(rows);
        int[] id = new int[rows];
        double[] v = new double[rows];
        for (int i = 0; i < rows; i++) {
            id[i] = i + 1;
            v[i] = (i + 1) / 8.0;
        }
        df.putInt("id", id);
        df.putDouble("value", v);
        return df;
    }

    private static void assertClean(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                String n = p.getFileName() == null ? "" : p.getFileName().toString();
                assertFalse(n.endsWith(".tmp"), "temporary left behind: " + p);
                assertFalse(n.contains(".previous-"), "backup left behind: " + p);
                assertFalse(n.startsWith(".qtlseq-txn-"), "transaction metadata left behind: " + p);
            }
        }
    }

    @Test
    void commitWritesEveryFileAndLeavesNoTemporary() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = tmp.resolve("b.tsv");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(3), a);
            tx.tsv(frame(3), b);
            assertFalse(Files.exists(a), "nothing is visible before the commit");
            tx.commit();
        }
        assertEquals("\"id\",\"value\"\n1,0.125\n2,0.25\n3,0.375\n", Files.readString(a));
        assertTrue(Files.readString(b).startsWith("#qtlseq-internal\t2\t3\t2\nid\tvalue\ni\td\n~\t~\n"));
        assertClean(tmp);
    }

    @Test
    void aSecondOutputThatCannotBeStagedKeepsTheFirstTargetsEarlierContent() throws IOException {
        Path a = tmp.resolve("a.csv");
        Files.writeString(a, "earlier result");
        IOException e = assertThrows(IOException.class, () -> {
            try (OutputTransaction tx = OutputTransaction.open()) {
                tx.csv(frame(3), a);
                tx.tsv(frame(3), tmp.resolve("no such dir").resolve("b.tsv"));
                tx.commit();
            }
        });
        assertTrue(e.getMessage().startsWith("cannot write "), e.getMessage());
        assertEquals("earlier result", Files.readString(a));
        assertClean(tmp);
    }

    @Test
    void aFailedRenameRollsBackTheOnesAlreadyRenamed() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = tmp.resolve("b.csv");
        Files.writeString(a, "earlier a");
        Files.writeString(b, "earlier b");
        List<Path> moves = new ArrayList<>();
        OutputTransaction tx = new OutputTransaction((from, to) -> {
            moves.add(to);
            boolean restore = from.getFileName().toString().contains(".previous-");
            if (to.equals(b.toAbsolutePath().normalize()) && !restore) {
                throw new IOException("simulated failure renaming " + to);
            }
            Files.move(from, to);
        });
        tx.csv(frame(1), a);
        tx.csv(frame(1), b);
        IOException e = assertThrows(IOException.class, tx::commit);
        assertTrue(e.getMessage().contains("simulated failure"), e.getMessage());
        assertEquals("earlier a", Files.readString(a), "the first target gets its earlier file back");
        assertEquals("earlier b", Files.readString(b), "the second target is untouched");
        assertClean(tmp);
    }

    @Test
    void aRenameOverAnExistingFileReplacesIt() throws IOException {
        Path a = tmp.resolve("a.csv");
        Files.writeString(a, "earlier");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(0), a);
            tx.commit();
        }
        assertEquals("\"id\",\"value\"\n", Files.readString(a));
        assertClean(tmp);
    }

    @Test
    void twoOutputsNamingOneFileAreRefusedBeforeTheSecondIsStaged() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path sameName = tmp.resolve(".").resolve("a.csv");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(2), a);
            assertThrows(IllegalArgumentException.class, () -> tx.tsv(frame(2), sameName));
        }
        assertFalse(Files.exists(a));
        assertClean(tmp);
    }

    @Test
    void theOutputMayBeTheInputOfTheSameStep() throws IOException {
        Path file = tmp.resolve("round trip.tsv");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.tsv(frame(2), file);
            tx.commit();
        }
        DataFrame read = CsvWriter.readInternalTsv(file);
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.tsv(CsvWriter.readInternalTsv(file), file);
            tx.commit();
        }
        assertEquals(2, CsvWriter.readInternalTsv(file).nrow());
        assertEquals(2, read.nrow());
        assertClean(tmp);
    }

    @Test
    void pathsWithSpacesAndNonAsciiCharactersWork() throws IOException {
        Path dir = tmp.resolve("结果 目录 with spaces");
        Files.createDirectories(dir);
        Path out = dir.resolve("表 1.csv");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(1), out);
            tx.commit();
        }
        assertEquals("\"id\",\"value\"\n1,0.125\n", Files.readString(out));
        assertClean(tmp);
    }

    @Test
    void bytesAndTextOutputs() throws IOException {
        Path svg = tmp.resolve("plot.svg");
        Path raw = tmp.resolve("raw.txt");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.text("<svg>中文</svg>", svg, StandardCharsets.UTF_8);
            tx.text("caf\u00e9", raw, StandardCharsets.ISO_8859_1);
            tx.commit();
        }
        assertArrayEquals("<svg>中文</svg>".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(svg));
        assertArrayEquals(new byte[] {'c', 'a', 'f', (byte) 0xe9}, Files.readAllBytes(raw));
    }

    @Test
    void nothingIsLeftWhenTheTransactionIsAbandonedWithoutCommit() throws IOException {
        Path a = tmp.resolve("a.csv");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(2), a);
        }
        assertFalse(Files.exists(a));
        assertClean(tmp);
    }

    @Test
    void directoriesAreRefusedWithoutLosingAnyPreviousOutput() throws IOException {
        for (boolean nonempty : new boolean[] {false, true}) {
            Path root = Files.createDirectory(tmp.resolve("directory-" + nonempty));
            Path a = root.resolve("a.csv");
            Files.writeString(a, "previous a");
            Path b = Files.createDirectory(root.resolve("b.tsv"));
            if (nonempty) { Files.writeString(b.resolve("keep"), "user contents"); }
            assertThrows(IOException.class, () -> {
                try (OutputTransaction tx = OutputTransaction.open()) {
                    tx.csv(frame(1), a);
                    tx.tsv(frame(1), b);
                    tx.commit();
                }
            });
            assertEquals("previous a", Files.readString(a));
            assertTrue(Files.isDirectory(b));
            if (nonempty) { assertEquals("user contents", Files.readString(b.resolve("keep"))); }
            assertClean(root);
        }
    }

    @Test
    void aNonemptySecondDirectoryCannotEraseTheFirstExistingOutput() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = Files.createDirectory(tmp.resolve("b.tsv"));
        Files.writeString(a, "previous a");
        Files.writeString(b.resolve("keep"), "previous directory contents");
        assertThrows(IOException.class, () -> {
            try (OutputTransaction tx = OutputTransaction.open()) {
                tx.csv(frame(1), a);
                tx.tsv(frame(1), b);
                tx.commit();
            }
        });
        assertEquals("previous a", Files.readString(a));
        assertEquals("previous directory contents", Files.readString(b.resolve("keep")));
        assertClean(tmp);
    }

    private static void symlink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException unavailable) {
            Assumptions.assumeTrue(false, "symlinks unavailable: " + unavailable.getMessage());
        }
    }

    @Test
    void existingAndDanglingSymlinkTargetsAreRefused() throws IOException {
        Path original = tmp.resolve("original");
        Files.writeString(original, "outside original");
        for (String name : new String[] {"existing", "dangling", "directory"}) {
            Path root = Files.createDirectory(tmp.resolve(name));
            Path a = root.resolve("a.csv");
            Files.writeString(a, "previous a");
            Path target = name.equals("existing") ? original
                    : name.equals("directory") ? Files.createDirectory(root.resolve("dir")) : root.resolve("absent");
            Path link = root.resolve("b.tsv");
            symlink(link, target);
            assertThrows(IOException.class, () -> {
                try (OutputTransaction tx = OutputTransaction.open()) {
                    tx.csv(frame(1), a);
                    tx.tsv(frame(1), link);
                    tx.commit();
                }
            });
            assertEquals("previous a", Files.readString(a));
            assertTrue(Files.isSymbolicLink(link));
            assertEquals(target, Files.readSymbolicLink(link));
            assertEquals("outside original", Files.readString(original));
            assertClean(root);
        }
    }

    @Test
    void symlinkedParentsAndHardlinkedOutputsArePhysicalDuplicates() throws IOException {
        Path real = Files.createDirectory(tmp.resolve("real"));
        Path alias = tmp.resolve("alias");
        symlink(alias, real);
        Path a = real.resolve("a.csv");
        Files.writeString(a, "previous");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(1), a);
            assertThrows(IllegalArgumentException.class, () -> tx.tsv(frame(1), alias.resolve("a.csv")));
        }
        assertEquals("previous", Files.readString(a));
        Path hard = real.resolve("hard.csv");
        Files.createLink(hard, a);
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(1), a);
            assertThrows(IllegalArgumentException.class, () -> tx.tsv(frame(1), hard));
        }
        assertTrue(Files.isSameFile(a, hard));
        assertEquals("previous", Files.readString(a));
        assertClean(tmp);
    }

    @Test
    void hardlinksIntroducedAfterStagingAreRejectedAtCommit() throws IOException {
        Path a = tmp.resolve("a");
        Path b = tmp.resolve("b");
        Files.writeString(a, "old");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.bytes(new byte[] {1}, a);
            tx.bytes(new byte[] {2}, b);
            Files.createLink(b, a);
            assertThrows(IllegalArgumentException.class, tx::commit);
        }
        assertEquals("old", Files.readString(a));
        assertEquals("old", Files.readString(b));
        assertTrue(Files.isSameFile(a, b));
        assertClean(tmp);
    }

    @Test
    void parentCanonicalizationDoesNotLexicallyCollapseSymlinkDotDot() throws IOException {
        Path physicalParent = Files.createDirectory(tmp.resolve("physical"));
        Path nested = Files.createDirectory(physicalParent.resolve("nested"));
        Path link = tmp.resolve("link");
        symlink(link, nested);
        Path physical = physicalParent.resolve("out");
        Path lexical = tmp.resolve("out");
        Files.writeString(physical, "physical old");
        Files.writeString(lexical, "unrelated lexical path");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.bytes("new".getBytes(StandardCharsets.UTF_8), link.resolve("..").resolve("out"));
            tx.commit();
        }
        assertEquals("new", Files.readString(physical));
        assertEquals("unrelated lexical path", Files.readString(lexical));
        assertClean(tmp);
    }

    @Test
    void replacingOneHardlinkDoesNotModifyTheOtherName() throws IOException {
        Path a = tmp.resolve("a");
        Path outside = tmp.resolve("outside");
        Files.writeString(a, "old");
        Files.createLink(outside, a);
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.bytes("new".getBytes(StandardCharsets.UTF_8), a);
            tx.commit();
        }
        assertEquals("new", Files.readString(a));
        assertEquals("old", Files.readString(outside));
        assertFalse(Files.isSameFile(a, outside));
        assertClean(tmp);
    }

    @Test
    void repeatedCommitAndCloseCannotDeleteACommittedResult() throws IOException {
        Path a = tmp.resolve("a.csv");
        OutputTransaction tx = OutputTransaction.open();
        tx.csv(frame(1), a);
        tx.commit();
        byte[] committed = Files.readAllBytes(a);
        assertThrows(IllegalStateException.class, tx::commit);
        assertThrows(IllegalStateException.class, () -> tx.bytes(new byte[] {0}, a));
        tx.close();
        tx.close();
        assertArrayEquals(committed, Files.readAllBytes(a));
        assertClean(tmp);
    }

    @Test
    void aDirectoryAppearingAfterStagingIsNotMovedOrDeleted() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = tmp.resolve("b.tsv");
        Files.writeString(a, "old a");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.csv(frame(1), a);
            tx.tsv(frame(1), b);
            Files.createDirectory(b);
            Files.writeString(b.resolve("keep"), "unrelated user file");
            assertThrows(IOException.class, tx::commit);
        }
        assertEquals("old a", Files.readString(a));
        assertEquals("unrelated user file", Files.readString(b.resolve("keep")));
        assertClean(tmp);
    }

    @Test
    void postCommitBackupCleanupFailureNeverRollsBack() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = tmp.resolve("b.tsv");
        Files.writeString(a, "old a");
        CsvWriter.writeInternalTsv(frame(1), b);
        OutputTransaction tx = new OutputTransaction(OutputTransaction::atomicMove, path -> {
            if (path.getFileName().toString().startsWith("1.previous-")) {
                throw new IOException("injected backup cleanup failure");
            }
            Files.delete(path);
        }, name -> { });
        tx.csv(frame(2), a);
        tx.tsv(frame(2), b);
        assertThrows(OutputTransaction.CommittedCleanupException.class, tx::commit);
        assertTrue(tx.isCommitted());
        tx.close();
        assertEquals(2, CsvWriter.readInternalTsv(b).nrow());
        assertTrue(Files.readString(a).contains("2,0.25"));
        List<TransactionJournal> journals = TransactionJournal.find(tmp.toRealPath());
        assertEquals(1, journals.size());
        assertTrue(journals.get(0).isCommitted());
        assertTrue(Files.exists(journals.get(0).entries.get(1).backup));
        OutputTransaction.recover(b);
        assertEquals(2, CsvWriter.readInternalTsv(b).nrow());
        assertClean(tmp);
    }

    @Test
    void aCompletionRecordSurvivesRemovalOfItsPreparedReplica() throws IOException {
        Path b = tmp.resolve("b.tsv");
        CsvWriter.writeInternalTsv(frame(1), b);
        try (OutputTransaction tx = new OutputTransaction(OutputTransaction::atomicMove, path -> {
            if (path.getFileName().toString().equals("COMPLETED")) {
                throw new IOException("injected final metadata cleanup failure");
            }
            Files.delete(path);
        }, name -> { })) {
            tx.tsv(frame(2), b);
            assertThrows(OutputTransaction.CommittedCleanupException.class, tx::commit);
        }
        TransactionJournal journal = TransactionJournal.find(tmp.toRealPath()).get(0);
        assertFalse(Files.exists(journal.directories.get(0).path.resolve("PREPARED")));
        assertTrue(journal.isCommitted());
        assertEquals(2, CsvWriter.readInternalTsv(b).nrow());
        OutputTransaction.recover(b);
        assertClean(tmp);
    }

    @Test
    void failedRestorationKeepsBothBytesAndBlocksTheWholeGeneration() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = tmp.resolve("b.tsv");
        Files.writeString(a, "old a");
        CsvWriter.writeInternalTsv(frame(1), b);
        byte[] oldB = Files.readAllBytes(b);
        OutputTransaction tx = new OutputTransaction((from, to) -> {
            boolean restore = from.getFileName().toString().contains(".previous-");
            if (to.equals(b.toAbsolutePath()) && !restore) { throw new IOException("install failed"); }
            if (to.equals(a.toAbsolutePath()) && restore) { throw new IOException("restore failed"); }
            OutputTransaction.atomicMove(from, to);
        });
        tx.csv(frame(2), a);
        tx.tsv(frame(2), b);
        IOException failure = assertThrows(IOException.class, tx::commit);
        assertTrue(failure.getSuppressed().length > 0);
        tx.close();
        TransactionJournal journal = TransactionJournal.find(tmp.toRealPath()).get(0);
        assertEquals("old a", Files.readString(journal.entries.get(0).backup));
        assertTrue(Files.exists(journal.entries.get(0).staged), "new bytes are retained too");
        assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(b));
        OutputTransaction.recover(b);
        assertEquals("old a", Files.readString(a));
        assertArrayEquals(oldB, Files.readAllBytes(b));
        assertClean(tmp);
    }

    @Test
    void anExceptionAfterAnActualRenameStillRestoresOriginals() throws IOException {
        for (boolean afterInstall : new boolean[] {false, true}) {
            Path root = Files.createDirectory(tmp.resolve("moved-" + afterInstall));
            Path a = root.resolve("a");
            Path b = root.resolve("b");
            Files.writeString(a, "old a");
            Files.writeString(b, "old b");
            boolean[] injected = {false};
            try (OutputTransaction tx = new OutputTransaction((from, to) -> {
                OutputTransaction.atomicMove(from, to);
                if (!injected[0] && (afterInstall ? to.equals(a.toAbsolutePath())
                        : to.getFileName().toString().startsWith("0.previous-"))) {
                    injected[0] = true;
                    throw new IOException("rename succeeded before exception");
                }
            })) {
                tx.bytes(new byte[] {1}, a);
                tx.bytes(new byte[] {2}, b);
                assertThrows(IOException.class, tx::commit);
            }
            assertEquals("old a", Files.readString(a));
            assertEquals("old b", Files.readString(b));
            assertClean(root);
        }
    }

    @Test
    void unrelatedReplacementIsNeverDeletedDuringRollback() throws IOException {
        Path a = tmp.resolve("a.csv");
        Path b = tmp.resolve("b.tsv");
        Files.writeString(a, "old a");
        Files.writeString(b, "old b");
        OutputTransaction tx = new OutputTransaction((from, to) -> {
            if (to.equals(b.toAbsolutePath()) && from.getFileName().toString().endsWith(".new")) {
                Files.delete(a);
                Files.writeString(a, "unrelated user replacement");
                throw new IOException("second install failed");
            }
            OutputTransaction.atomicMove(from, to);
        });
        tx.bytes(new byte[] {1}, a);
        tx.bytes(new byte[] {2}, b);
        assertThrows(IOException.class, tx::commit);
        tx.close();
        assertEquals("unrelated user replacement", Files.readString(a));
        TransactionJournal journal = TransactionJournal.find(tmp.toRealPath()).get(0);
        assertEquals("old a", Files.readString(journal.entries.get(0).backup));
        assertEquals("old b", Files.readString(journal.entries.get(1).backup));
        assertThrows(IOException.class, () -> OutputTransaction.recover(a));
        assertEquals("unrelated user replacement", Files.readString(a));
    }

    @Test
    void unexpectedFilesInsidePrivateDirectoryAreNotRecursivelyDeleted() throws IOException {
        Path a = tmp.resolve("a");
        Files.writeString(a, "old");
        Path[] unrelated = {null};
        try (OutputTransaction tx = new OutputTransaction(OutputTransaction::atomicMove, Files::delete, name -> {
            if (name.equals("before-cleanup")) {
                TransactionJournal journal = TransactionJournal.find(tmp.toRealPath()).get(0);
                unrelated[0] = journal.directories.get(0).path.resolve("user-file");
                Files.writeString(unrelated[0], "keep me");
            }
        })) {
            tx.bytes("new".getBytes(StandardCharsets.UTF_8), a);
            assertThrows(OutputTransaction.CommittedCleanupException.class, tx::commit);
        }
        assertEquals("new", Files.readString(a));
        assertEquals("keep me", Files.readString(unrelated[0]));
        assertThrows(IOException.class, () -> OutputTransaction.recover(a));
        assertEquals("keep me", Files.readString(unrelated[0]));
    }

    @Test
    void markerCorruptionCannotTriggerDestructiveRollback() throws IOException {
        Path b = tmp.resolve("b.tsv");
        CsvWriter.writeInternalTsv(frame(1), b);
        try (OutputTransaction tx = new OutputTransaction(OutputTransaction::atomicMove, Files::delete, name -> {
            if (name.equals("after-complete")) {
                TransactionJournal journal = TransactionJournal.find(tmp.toRealPath()).get(0);
                Files.writeString(journal.directories.get(0).path.resolve("COMPLETED"), "corrupt marker");
                throw new IOException("failure after marker publication");
            }
        })) {
            tx.tsv(frame(2), b);
            assertThrows(IOException.class, tx::commit);
        }
        assertTrue(Files.readString(b).contains("2\t0.25"));
        assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(b));
        try (Stream<Path> files = Files.walk(tmp)) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().contains(".previous-")));
        }
    }

    @Test
    void aLegacyTsvNeedsNoMetadataOrWritableParent() throws IOException {
        Path b = tmp.resolve("legacy.tsv");
        CsvWriter.writeInternalTsv(frame(2), b);
        assertEquals(2, CsvWriter.readInternalTsv(b).nrow());
        assertFalse(Files.exists(tmp.resolve(".qtlseq-output.lock")));
        try (Stream<Path> files = Files.list(tmp)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void stagedWriteFailureCannotBeCommitted() throws IOException {
        Path a = tmp.resolve("a");
        Files.writeString(a, "old");
        try (OutputTransaction tx = OutputTransaction.open()) {
            assertThrows(NullPointerException.class, () -> tx.bytes(null, a));
            assertThrows(IllegalStateException.class, tx::commit);
        }
        assertEquals("old", Files.readString(a));
        assertClean(tmp);
    }

    @Test
    void legacyReaderWorksInAnActuallyUnwritableDirectoryWithoutCreatingLocks() throws IOException {
        Assumptions.assumeTrue(Files.getFileStore(tmp).supportsFileAttributeView("posix"));
        Path b = tmp.resolve("readonly.tsv");
        CsvWriter.writeInternalTsv(frame(1), b);
        java.util.Set<java.nio.file.attribute.PosixFilePermission> mode = Files.getPosixFilePermissions(tmp);
        try {
            Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"));
            Assumptions.assumeFalse(Files.isWritable(tmp), "root cannot validate chmod-based write denial");
            assertThrows(IOException.class, () -> Files.createFile(tmp.resolve("negative-control")));
            assertEquals(1, CsvWriter.readInternalTsv(b).nrow());
            assertFalse(Files.exists(tmp.resolve(".qtlseq-output.lock")));
        } finally {
            Files.setPosixFilePermissions(tmp, mode);
        }
    }

    @Test
    void completionPublicationFailureBeforeAndAfterTheCommitPointIsUnambiguous() throws IOException {
        for (boolean after : new boolean[] {false, true}) {
            Path root = Files.createDirectory(tmp.resolve("marker-error-" + after));
            Path a = root.resolve("a");
            Path b = root.resolve("b.tsv");
            Files.writeString(a, "old a");
            CsvWriter.writeInternalTsv(frame(1), b);
            try (OutputTransaction tx = new OutputTransaction(OutputTransaction::atomicMove, Files::delete, name -> {
                if (name.equals(after ? "after-complete" : "before-complete")) {
                    throw new IOException("injected marker boundary failure");
                }
            })) {
                tx.bytes("new a".getBytes(StandardCharsets.UTF_8), a);
                tx.tsv(frame(2), b);
                IOException failure = assertThrows(IOException.class, tx::commit);
                assertEquals(after, tx.isCommitted());
                assertEquals(after, failure instanceof OutputTransaction.CommittedCleanupException);
            }
            assertEquals(after ? "new a" : "old a", Files.readString(a));
            assertEquals(after ? 2 : 1, CsvWriter.readInternalTsv(b).nrow());
            OutputTransaction.recover(b);
            assertClean(root);
        }
    }

    private static final String OLD_TSV = "CHROM\tPOS\nc\ti\nchr1\t1\n";
    private static final String NEW_TSV = "CHROM\tPOS\nc\ti\nchr1\t2\n";

    private static Path csv(Path root) { return root.resolve("a.csv"); }
    private static Path tsv(Path root) { return root.resolve("other").resolve("b.tsv"); }

    private Path crashFixture(String name, boolean existing) throws IOException {
        Path root = Files.createDirectory(tmp.resolve(name));
        Files.createDirectory(root.resolve("other"));
        if (existing) {
            Files.writeString(csv(root), "old csv\n");
            Files.writeString(tsv(root), OLD_TSV);
        }
        return root;
    }

    private static Process startChild(Path root, String mode, String boundary) throws Exception {
        String executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        String separator = java.io.File.pathSeparator;
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"))
                + separator + Path.of(OutputTransactionTest.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                + separator + Path.of(OutputTransaction.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path log = root.resolve("child-" + mode + "-" + boundary + ".log");
        return new ProcessBuilder(executable, "-cp", classpath, CrashProcess.class.getName(),
                root.toString(), mode, boundary).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    }

    private static void child(Path root, String mode, String boundary) throws Exception {
        Process process = startChild(root, mode, boundary);
        Path log = root.resolve("child-" + mode + "-" + boundary + ".log");
        if (!process.waitFor(40, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("crash child timed out: " + boundary);
        }
        assertEquals(79, process.exitValue(), "checkpoint not reached: " + boundary + "\n" + Files.readString(log));
    }

    @Test
    void realProcessHaltsAtEveryPrepareRenameAndCompletionBoundary() throws Exception {
        List<String> boundaries = Arrays.asList("before-prepared-0", "after-prepared-0",
                "before-prepared-1", "after-prepared-1", "before-backup-0", "after-backup-0",
                "before-install-0", "after-install-0", "before-backup-1", "after-backup-1",
                "before-install-1", "after-install-1", "before-complete", "after-complete",
                "before-cleanup", "after-cleanup-entry-0", "after-cleanup-entry-1");
        for (String boundary : boundaries) {
            Path root = crashFixture(boundary, true);
            child(root, "commit", boundary);
            boolean committed = boundary.equals("after-complete") || boundary.equals("before-cleanup")
                    || boundary.startsWith("after-cleanup-");
            if (committed) {
                assertEquals(2, CsvWriter.readInternalTsv(tsv(root)).col("POS").ints[0], boundary);
            } else {
                // Before the second replica exists, no target mutation is yet
                // possible and its untouched old TSV is also a safe read.
                try {
                    assertEquals(1, CsvWriter.readInternalTsv(tsv(root)).col("POS").ints[0], boundary);
                } catch (IOException guarded) {
                    assertTrue(guarded.getMessage().contains("incomplete output transaction"), guarded.getMessage());
                }
            }
            OutputTransaction.recover(csv(root));
            assertEquals(committed ? "new csv\n" : "old csv\n", Files.readString(csv(root)), boundary);
            assertEquals(committed ? NEW_TSV : OLD_TSV, Files.readString(tsv(root)), boundary);
            OutputTransaction.recover(tsv(root)); // idempotent, including cleanup already finished
            assertClean(root);
        }
    }

    @Test
    void realProcessHaltsRecoverOriginallyAbsentTargetsWithoutLeavingNewResults() throws Exception {
        for (String boundary : Arrays.asList("after-install-0", "after-install-1", "before-complete", "after-complete")) {
            Path root = crashFixture("absent-" + boundary, false);
            child(root, "commit", boundary);
            boolean committed = boundary.equals("after-complete");
            OutputTransaction.recover(csv(root));
            assertEquals(committed, Files.exists(csv(root)), boundary);
            assertEquals(committed, Files.exists(tsv(root)), boundary);
            if (committed) { assertEquals(2, CsvWriter.readInternalTsv(tsv(root)).col("POS").ints[0]); }
            assertClean(root);
        }
    }

    @Test
    void realProcessHaltsDuringEveryRollbackRenameAreRecoverable() throws Exception {
        for (String boundary : Arrays.asList("before-rollback-uninstall-1", "after-rollback-uninstall-1",
                "before-restore-1", "after-restore-1", "before-rollback-uninstall-0", "after-rollback-uninstall-0",
                "before-restore-0", "after-restore-0")) {
            Path root = crashFixture("recovery-" + boundary, true);
            child(root, "commit", "after-install-1");
            child(root, "recover", boundary);
            assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(tsv(root)), boundary);
            OutputTransaction.recover(csv(root));
            assertEquals("old csv\n", Files.readString(csv(root)), boundary);
            assertEquals(OLD_TSV, Files.readString(tsv(root)), boundary);
            assertClean(root);
        }
    }

    @Test
    void theNextTransactionAutomaticallyRecoversAnInterruptedGeneration() throws Exception {
        Path root = crashFixture("next-transaction", true);
        child(root, "commit", "after-install-1");
        try (OutputTransaction next = OutputTransaction.open()) {
            next.bytes("next csv\n".getBytes(StandardCharsets.UTF_8), csv(root));
            next.commit();
        }
        assertEquals("next csv\n", Files.readString(csv(root)));
        assertEquals(OLD_TSV, Files.readString(tsv(root)), "the other output was restored before the new transaction");
        assertClean(root);
    }

    @Test
    void cliChainedReadersRejectUncommittedTsvAndAcceptRecovery() throws Exception {
        Path root = crashFixture("cli", true);
        child(root, "commit", "after-install-1");
        Path out = tmp.resolve("count.csv");
        java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        java.io.PrintStream previous = System.err;
        try {
            System.setErr(new java.io.PrintStream(err));
            assertEquals(1, qtlseq.Qtlseq.run(new String[] {"count", "--in", tsv(root).toString(),
                    "--out", out.toString()}));
        } finally {
            System.setErr(previous);
        }
        assertTrue(err.toString().contains("incomplete output transaction"), err.toString());
        assertFalse(Files.exists(out));
        OutputTransaction.recover(csv(root));
        assertEquals(0, qtlseq.Qtlseq.run(new String[] {"count", "--in", tsv(root).toString(), "--out", out.toString()}));
        assertTrue(Files.exists(out));
        assertClean(tmp);
    }

    @Test
    void aReaderWaitsForTheActiveWriterInsteadOfObservingItsMixedFiles() throws Exception {
        Path root = crashFixture("active-writer", true);
        Process writer = startChild(root, "hold", "after-install-0");
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Files.exists(root.resolve("ready")) && writer.isAlive() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(Files.exists(root.resolve("ready")), "writer did not reach mixed on-disk state");
            java.util.concurrent.Future<DataFrame> reading = pool.submit(() -> CsvWriter.readInternalTsv(tsv(root)));
            assertThrows(java.util.concurrent.TimeoutException.class, () -> reading.get(200, TimeUnit.MILLISECONDS));
            Files.writeString(root.resolve("release"), "continue");
            assertEquals(2, reading.get(15, TimeUnit.SECONDS).col("POS").ints[0]);
            assertTrue(writer.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, writer.exitValue(), Files.readString(root.resolve("child-hold-after-install-0.log")));
            assertClean(root);
        } finally {
            writer.destroyForcibly();
            pool.shutdownNow();
        }
    }

    @Test
    void aCommittedButModifiedOutputIsRejectedAndBackupsArePreserved() throws Exception {
        Path root = crashFixture("modified-committed", true);
        child(root, "commit", "before-cleanup");
        Files.writeString(tsv(root), OLD_TSV);
        assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(tsv(root)));
        assertThrows(IOException.class, () -> OutputTransaction.recover(tsv(root)));
        TransactionJournal journal = TransactionJournal.find(root.toRealPath()).get(0);
        assertTrue(journal.isCommitted());
        assertEquals("old csv\n", Files.readString(journal.entries.get(0).backup));
        assertEquals(OLD_TSV, Files.readString(journal.entries.get(1).backup));
    }

    @Test
    void symlinkAndHardlinkInputAliasesCannotBypassAnIncompleteGeneration() throws Exception {
        Path root = crashFixture("input-alias", true);
        child(root, "commit", "after-install-1");
        Path link = tsv(root).resolveSibling("link.tsv");
        symlink(link, tsv(root));
        Path hard = tsv(root).resolveSibling("hard.tsv");
        Files.createLink(hard, tsv(root));
        assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(link));
        assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(hard));
        OutputTransaction.recover(csv(root));
        assertEquals(1, CsvWriter.readInternalTsv(link).col("POS").ints[0]);
        assertEquals(2, CsvWriter.readInternalTsv(hard).col("POS").ints[0], "external hardlink retained its own bytes");
        assertClean(root);
    }

    /** A genuinely separate JVM; Runtime.halt bypasses finally/close/shutdown hooks. */
    public static final class CrashProcess {
        public static void main(String[] args) throws Exception {
            Path root = Path.of(args[0]);
            OutputTransaction.Checkpoint checkpoint = name -> {
                if (!name.equals(args[2])) { return; }
                if (args[1].equals("hold")) {
                    Files.writeString(root.resolve("ready"), "waiting while holding transaction locks");
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    while (!Files.exists(root.resolve("release")) && System.nanoTime() < deadline) {
                        try { Thread.sleep(10); } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                    }
                    if (!Files.exists(root.resolve("release"))) { throw new IOException("writer hold timed out"); }
                } else {
                    Runtime.getRuntime().halt(79);
                }
            };
            if (args[1].equals("recover")) {
                OutputTransaction.recover(csv(root), OutputTransaction::atomicMove, Files::delete, checkpoint);
            } else {
                try (OutputTransaction tx = new OutputTransaction(OutputTransaction::atomicMove, Files::delete, checkpoint)) {
                    tx.bytes("new csv\n".getBytes(StandardCharsets.UTF_8), csv(root));
                    tx.bytes(NEW_TSV.getBytes(StandardCharsets.UTF_8), tsv(root));
                    tx.commit();
                }
            }
            if (!args[1].equals("hold")) { throw new AssertionError("checkpoint was not reached: " + args[2]); }
        }
    }
}
