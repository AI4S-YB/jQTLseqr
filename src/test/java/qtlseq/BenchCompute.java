package qtlseq;

// SPDX-License-Identifier: GPL-3.0-only
// Standalone benchmark worker; compile with javac, no JUnit or production dependency changes.
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import java.io.BufferedReader;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import qtlseq.analysis.GFunctions;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** Persistent, preloaded, reset-per-call gprime worker. READY/RUN/DONE protocol. */
public final class BenchCompute {
    private static DataFrame copy(DataFrame source) {
        int[] indices = new int[source.nrow()];
        for (int i = 0; i < indices.length; i++) indices[i] = i;
        DataFrame frame = source.subsetRows(indices);
        for (String name : frame.names()) {
            DataFrame.Column col = frame.col(name);
            if (col.levels != null) col.levels = col.levels.clone();
        }
        return frame;
    }

    private static long[] gc() {
        long count = 0, ms = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (bean.getCollectionCount() < 0 || bean.getCollectionTime() < 0)
                throw new IllegalStateException("GC counters unavailable");
            count += bean.getCollectionCount();
            ms += bean.getCollectionTime();
        }
        return new long[]{count, ms};
    }

    private static long rss() throws Exception {
        for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
            if (line.startsWith("VmHWM:")) return Long.parseLong(line.trim().split("\\s+")[1]);
        }
        throw new IllegalStateException("Linux process VmHWM unavailable");
    }

    /** Lossless numeric bits and original strings; nSNPs is checked separately by narrow CSV UB classification.
     * Each implementation is compared to its own untimed preflight bits, and every CSV to R.
     * This is deliberately not a relaxed floating-point comparison across implementations. */
    private static void bits(DataFrame frame, Path path) throws Exception {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
            out.write((frame.nrow() + "\n").getBytes(StandardCharsets.UTF_8));
            for (String name : frame.names()) {
                if (name.equals("nSNPs")) continue;
                DataFrame.Column c = frame.col(name);
                out.write((name + "\n").getBytes(StandardCharsets.UTF_8));
                if (c.type == DataFrame.Type.STRING) {
                    for (int r = 0; r < frame.nrow(); r++) {
                        String s = c.na[r] ? "<NA>" : c.strings[r];
                        out.write((s + "\n").getBytes(StandardCharsets.UTF_8));
                    }
                } else {
                    for (int r = 0; r < frame.nrow(); r++) {
                        double v = c.na[r] ? Double.NaN : c.type == DataFrame.Type.INT ? c.ints[r] : c.doubles[r];
                        out.writeLong(Long.reverseBytes(Double.doubleToLongBits(v)));
                    }
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("usage: BenchCompute FILTER.tsv");
        DataFrame base = CsvWriter.readInternalTsv(Path.of(args[0])); // exactly once, outside every timer
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!threads.isThreadAllocatedMemorySupported() || !threads.isCurrentThreadCpuTimeSupported())
            throw new IllegalStateException("ThreadMXBean counters unavailable");
        threads.setThreadAllocatedMemoryEnabled(true);
        threads.setThreadCpuTimeEnabled(true);
        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        PrintStream control = System.out;
        PrintStream errors = System.err;
        BufferedReader commands = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        control.println("READY");
        control.flush();
        String command;
        while ((command = commands.readLine()) != null) {
            if (command.equals("STOP")) break;
            if (!command.startsWith("RUN\t")) throw new IllegalArgumentException("invalid command");
            Path dir = Path.of(command.substring(4));
            if (!Files.isDirectory(dir)) throw new IllegalArgumentException("sample directory must already exist");
            DataFrame work = copy(base); // restore all mutable arrays before the timing boundary
            ByteArrayOutputStream messages = new ByteArrayOutputStream();
            try (PrintStream log = new PrintStream(messages, false, "UTF-8")) {
                System.setOut(log);
                System.setErr(log);
                long[] beforeGc = gc();
                long allocation0 = threads.getThreadAllocatedBytes(Thread.currentThread().getId());
                long threadCpu0 = threads.getCurrentThreadCpuTime();
                long cpu0 = os.getProcessCpuTime();
                long start = System.nanoTime();
                DataFrame result = GFunctions.runGprimeAnalysis(work, 1e6, "deltaSNP", 0.1);
                long nanos = System.nanoTime() - start; // method only; no clone/read/validation/write
                long cpu = os.getProcessCpuTime() - cpu0;
                long threadCpu = threads.getCurrentThreadCpuTime() - threadCpu0;
                long allocated = threads.getThreadAllocatedBytes(Thread.currentThread().getId()) - allocation0;
                long[] afterGc = gc();
                if (allocated < 0 || cpu < 0 || threadCpu < 0) throw new IllegalStateException("invalid management counter");
                CsvWriter.writeCsv(result, dir.resolve("gprime.csv"));
                CsvWriter.writeInternalTsv(result, dir.resolve("gprime.tsv"));
                bits(result, dir.resolve("result.bits"));
                long peak = rss();
                String metrics = String.format(java.util.Locale.ROOT,
                    "{\"wall_ms\":%.9f,\"cpu_ms\":%.9f,\"peak_rss_kib\":%d,\"gc_count\":%d,\"gc_ms\":%d," +
                    "\"allocated_bytes\":%d,\"current_thread_cpu_ms\":%.9f,\"allocation_scope\":\"current-thread-only-workers-excluded\"," +
                    "\"rss_scope\":\"worker-lifetime-VmHWM\",\"timer\":\"method-only\"}\n",
                    nanos / 1e6, cpu / 1e6, peak, afterGc[0] - beforeGc[0], afterGc[1] - beforeGc[1], allocated, threadCpu / 1e6);
                Files.writeString(dir.resolve("metrics.json"), metrics, StandardCharsets.UTF_8);
            } finally {
                System.setOut(control);
                System.setErr(errors);
                Files.write(dir.resolve("method.log"), messages.toByteArray()); // diagnostic IO outside timer
            }
            control.println("DONE");
            control.flush();
        }
    }

    private BenchCompute() { }
}
