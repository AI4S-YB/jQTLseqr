# Independent vignette pipeline. Only the original GATK table and case parameters are shared.
.libPaths(c("/usr/lib/R/site-library", .libPaths()))
suppressMessages(library(QTLseqr))
stopifnot(getRversion() == "4.1.2", packageVersion("QTLseqr") == "0.7.5.2")
args <- commandArgs(trailingOnly = TRUE)
options(readr.num_threads = 1L)
RNGkind("Mersenne-Twister", "Inversion", "Rejection")
print(sessionInfo())
x <- importFromGATK(args[1], highBulk = "SRR834931", lowBulk = "SRR834927",
                    chromList = paste0("Chr", 1:12))
write.csv(x, "import.csv", row.names = FALSE)
x <- filterSNPs(x, refAlleleFreq = 0.20, minTotalDepth = 100, maxTotalDepth = 400,
                depthDifference = 100, minSampleDepth = 40, minGQ = 99)
write.csv(x, "filter.csv", row.names = FALSE)
set.seed(as.integer(args[3]))
x <- runQTLseqAnalysis(x, windowSize = 1e6, popStruc = args[2], bulkSize = as.numeric(args[4:5]),
                       replications = 10000, intervals = c(95, 99))
write.csv(x, "qtlseq.csv", row.names = FALSE)
stopifnot(all(is.finite(x$CI_95)), all(is.finite(x$CI_99)), all(x$CI_99 <= x$CI_95), all(x$CI_95 < 0))
writeBin(c(x$CI_95, x$CI_99), "ci.bin", endian = "big")
x <- runGprimeAnalysis(x, windowSize = 1e6, outlierFilter = "deltaSNP", filterThreshold = 0.1)
write.csv(x, "gprime.csv", row.names = FALSE)
fdr <- getFDRThreshold(x$pvalue, alpha = 0.01)
stopifnot(is.finite(fdr), fdr >= 0, fdr <= 0.01)
writeBin(fdr, "fdr.bin", endian = "big")
for (method in c("Gprime", "QTLseq")) {
    tab <- getQTLTable(x, method = method, alpha = 0.01, interval = 99, export = FALSE)
    write.csv(tab, paste0(method, "_table.csv"), row.names = FALSE)
    regions <- getSigRegions(x, method = method, alpha = 0.01, interval = 99)
    # Preserve every significant position and its region membership, not just endpoints.
    members <- do.call(rbind, lapply(regions, function(r) r[c("CHROM", "qtl", "POS")]))
    write.csv(members, paste0(method, "_regions.csv"), row.names = FALSE, quote = FALSE)
}
