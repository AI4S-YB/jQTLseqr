#!/usr/bin/env python3
"""WSL: python3 -I -B verify/sh/scientific_validation.py --jar JAR --test-classes DIR --data YANG.table"""
import argparse
from collections import Counter
import csv
import hashlib
import os
from pathlib import Path
import random
import struct
import subprocess
import tempfile

REFERENCE = Path(__file__).resolve().parents[1] / 'r/scientific_reference.R'
YANG_SHA256 = 'bcd7b64d777e529f12e4d4c554157e19f303c3a1cae95e5fdc43b3afb0149d23'
# Each contrast changes one parameter from the first positive control.
CONTROLS = [('positive', 'F2', 7, 30, 30), ('ril', 'RIL', 7, 30, 30),
            ('second_seed', 'F2', 42, 30, 30), ('unequal', 'F2', 7, 25, 45)]
STAGES = ('import', 'filter', 'qtlseq', 'gprime', 'Gprime_table', 'Gprime_regions',
          'QTLseq_table', 'QTLseq_regions')

# Use the packaged API in memory: no round-trip through R CSVs or large TSVs.
PROBE = r'''
import java.io.*;
import java.nio.file.*;
import java.util.*;
import qtlseq.analysis.*;
import qtlseq.io.*;

public class ScientificProbe {
    public static void main(String[] a) throws Exception {
        List<String> chroms = new ArrayList<>();
        for (int i = 1; i <= 12; i++) chroms.add("Chr" + i);
        DataFrame x = ImportFilter.importFromGatk(Path.of(a[0]), "SRR834931", "SRR834927", chroms);
        CsvWriter.writeCsv(x, Path.of("import.csv"));
        ImportFilter.FilterParams p = new ImportFilter.FilterParams();
        p.refAlleleFreq = .2; p.minTotalDepth = 100.; p.maxTotalDepth = 400.;
        p.depthDifference = 100.; p.minSampleDepth = 40.; p.minGQ = 99.;
        x = ImportFilter.filterSnps(x, p);
        CsvWriter.writeCsv(x, Path.of("filter.csv"));
        int[] bulk = {Integer.parseInt(a[3]), Integer.parseInt(a[4])};
        x = new TakagiSim(Integer.parseInt(a[2])).runQtlseqAnalysis(x, 1e6, a[1], bulk,
                null, 10000, .3, new double[]{95, 99});
        CsvWriter.writeCsv(x, Path.of("qtlseq.csv"));
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of("ci.bin"))))) {
            for (String key : List.of("CI_95", "CI_99"))
                for (double value : x.col(key).doubles) out.writeLong(Double.doubleToRawLongBits(value));
        }
        x = GFunctions.runGprimeAnalysis(x, 1e6, "deltaSNP", .1);
        CsvWriter.writeCsv(x, Path.of("gprime.csv"));
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(Path.of("fdr.bin")))) {
            out.writeDouble(GFunctions.getFDRThreshold(x.col("pvalue").doubles, .01));
        }
        for (String method : List.of("Gprime", "QTLseq")) {
            CsvWriter.writeCsv(QtlTable.qtlTable(x, method, .01, 99), Path.of(method + "_table.csv"));
            try (BufferedWriter out = Files.newBufferedWriter(Path.of(method + "_regions.csv"))) {
                out.write("CHROM,qtl,POS\n");
                for (QtlTable.Region region : QtlTable.sigRegions(x, method, .01, 99))
                    for (int i : region.rows)
                        out.write(region.chrom + "," + region.qtl + "," + x.col("POS").ints[i] + "\n");
            }
        }
    }
}
'''


def controls(path):
    rng = random.Random(2013)
    with path.open('w') as f:
        f.write('CHROM\tPOS\tREF\tALT\tSRR834927.AD\tSRR834927.DP\tSRR834927.GQ\t'
                'SRR834931.AD\tSRR834931.DP\tSRR834931.GQ\n')
        for chrom in (1, 2):
            for i in range(900):
                f.write(f'Chr{chrom}\t{10001 + i * 15000}\tA\tG')
                for high in (False, True):
                    depth = rng.randint(60, 96)
                    if 340 <= i < 490:  # Opposite effects on the two chromosomes.
                        alt = round(depth * (.82 if high == (chrom == 1) else .18))
                    else:
                        alt = rng.getrandbits(depth).bit_count()
                    f.write(f'\t{depth-alt},{alt}\t{depth}\t99')
                f.write('\n')


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def compare(case, classes):
    rows = {}
    errors = []
    with (case / 'comparison.tsv').open('w') as report:
        print('stage\trows\tR_sha256\tJava_sha256\tstatus', file=report)
        for stage in STAGES + ('ci', 'fdr'):
            name = stage + ('.csv' if stage in STAGES else '.bin')
            r, j = (case / side / name for side in ('r', 'java'))
            rh, jh = digest(r), digest(j)
            status = 'BYTE_PASS' if rh == jh else 'FAIL'
            if status == 'FAIL' and stage in ('qtlseq', 'gprime'):
                # PL contains quoted commas in Yang: use the CSV-aware classifier on complete files.
                result = subprocess.run(['java', '-Xmx5g', '-cp', classes, 'qtlseq.CheckUbDiff', r, j],
                                        cwd=case, capture_output=True, text=True, check=False)
                print(stage, result.returncode, result.stdout.strip(), result.stderr.strip(), flush=True)
                if result.returncode == 0 and result.stdout.strip() == 'UB' and not result.stderr.strip():
                    status = 'KNOWN_DIVERGENCE'
            if stage in STAGES:
                with r.open(newline='') as f:
                    reader = csv.reader(f, strict=True)
                    header = next(reader)
                    rows[stage] = sum(1 for _ in reader)
                if not header or not rows[stage]:
                    status = 'FAIL'
            elif stage == 'ci':
                if r.stat().st_size != 16 * rows['qtlseq']:
                    status = 'FAIL'
            else:
                print('FDR', struct.unpack('>d', r.read_bytes())[0], flush=True)
            print(stage, rows.get(stage, '-'), rh, jh, status, sep='\t', file=report, flush=True)
            if status == 'FAIL':
                errors.append(stage)
                print('FAIL', stage, rh, jh, flush=True)
            elif status != 'BYTE_PASS':
                print(stage, status, flush=True)
    if not rows['filter'] == rows['qtlseq'] == rows['gprime'] <= rows['import']:
        errors.append('stage row counts')
    print(case.name, rows, 'FAILED ' + str(errors) if errors else 'OK', flush=True)
    if errors:
        raise ValueError(errors)
    return digest(case / 'r/ci.bin')


def run_case(root, jar, classes, data, name, pop, seed, high, low):
    case = root / name
    print(name, pop, seed, high, low, 'replications=10000', flush=True)
    commands = {'r': ['Rscript', '--vanilla', REFERENCE],
                'java': ['java', '-Xmx4g', '-cp', f'{jar}:{root}', 'ScientificProbe']}
    try:
        for side, cmd in commands.items():
            directory = case / side
            directory.mkdir(parents=True)
            with (directory / 'run.log').open('w') as log:
                subprocess.run(cmd + [data, pop, str(seed), str(high), str(low)], cwd=directory,
                               stdout=log, stderr=subprocess.STDOUT, check=True)
        return compare(case, classes)
    finally:
        # Keep only small tables/logs and the paired hashes for the large real sample.
        for file in case.glob('*/*'):
            if file.is_file() and file.stat().st_size > 1 << 20:
                file.unlink()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--strict", action="store_true", help="require all 50 comparisons to be byte-identical")
    for arg in ('--jar', '--test-classes', '--data'):
        parser.add_argument(arg, type=lambda x: Path(x).resolve(strict=True), required=True)
    args = parser.parse_args()
    classifier = args.test_classes / 'qtlseq/CheckUbDiff.class'
    if not classifier.is_file() or digest(args.data) != YANG_SHA256:
        parser.error('expected CheckUbDiff.class and the unmodified Yang2013data tutorial table')
    root = Path(tempfile.mkdtemp(prefix='qtlseq-scientific-', dir='/tmp'))
    print(root, flush=True)
    for key in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'):
        os.environ.pop(key, None)
    os.environ.update(LC_ALL='C.UTF-8', TMPDIR=str(root), OPENBLAS_NUM_THREADS='1', OMP_NUM_THREADS='1')
    java = subprocess.check_output(['java', '-version'], cwd=root, stderr=subprocess.STDOUT, text=True)
    print(java.splitlines()[0], flush=True)
    if '"11.' not in java:
        parser.error('JDK 11 required')
    source = root / 'ScientificProbe.java'
    source.write_text(PROBE)
    subprocess.run(['javac', '-proc:none', '--release', '11', '-cp', args.jar, source], cwd=root, check=True)
    small = root / 'positive.table'
    controls(small)
    inputs = {p: digest(p) for p in (args.jar, classifier, args.data, small, REFERENCE, Path(__file__).resolve())}
    for path, sha in inputs.items():
        print(path, sha, flush=True)
    failed = []
    fingerprints = set()
    for params in CONTROLS + [('yang', 'F2', 7, 385, 430)]:
        name = params[0]
        try:
            bits = run_case(root, args.jar, args.test_classes, args.data if name == 'yang' else small, *params)
            if bits in fingerprints:
                raise ValueError('case parameters did not change CI bits')
            fingerprints.add(bits)
        except (subprocess.CalledProcessError, ValueError, OSError) as error:
            print('FAILED', name, error, flush=True)
            failed.append(name)
    if any(digest(p) != sha for p, sha in inputs.items()):
        raise SystemExit('Validation inputs or test tools changed during comparison')
    if failed:
        raise SystemExit('Failed cases: ' + ', '.join(failed))
    verdicts = Counter()
    for table in root.glob('*/comparison.tsv'):
        with table.open(newline='') as f:
            verdicts.update(row['status'] for row in csv.DictReader(f, delimiter='\t'))
    print('Comparisons:', dict(verdicts), flush=True)
    if sum(verdicts.values()) != 50 or set(verdicts) - {'BYTE_PASS', 'KNOWN_DIVERGENCE'}:
        raise SystemExit('Incomplete verification record')
    if args.strict and verdicts['KNOWN_DIVERGENCE']:
        raise SystemExit('Strict byte identity not established: known countSNPs difference')
    print('SCIENTIFIC_VALIDATION_OK cases=5 replications=10000 jar=' + inputs[args.jar])


if __name__ == '__main__':
    main()
