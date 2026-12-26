# Dump the signature of every QTLseqr export and internal business helper
# from the installed reference package: one TSV line per formal with its
# default (deparsed; MISSING = no default) and the class of the default.
# The Java side of the mapping (docs/api-mapping.md) is checked against
# this by verify/sh/check_api_mapping.py.
# Usage: Rscript --vanilla verify/r/dump_formals.R OUT.tsv
# Columns: kind, function, dots (0/1), argument, default, class
# A formal without a default reaches the loop as a bare symbol (the
# missing-argument marker in R 4.1.2); indexing a pairlist with [[ would
# turn that into a missing local, so the values are read with vapply.
suppressPackageStartupMessages(library(QTLseqr))
exports <- getNamespaceExports("QTLseqr")
helpers <- c("getG", "tricubeStat", "simulateAlleleFreq", "simulateSNPindex",
             "importFromVCF", "format_genomic")
ns <- asNamespace("QTLseqr")
lines <- character()
for (spec in list(c("export", exports), c("helper", helpers))) {
    kind <- spec[1]
    for (nm in spec[-1]) {
        f <- get(nm, envir = ns)
        fm <- formals(f)
        dots <- if (any(names(fm) == "...")) 1L else 0L
        text <- vapply(fm, function(x) if (is.symbol(x)) "MISSING"
                       else paste(deparse(x, width.cutoff = 500L), collapse = " "), character(1))
        clss <- vapply(fm, function(x) if (is.symbol(x)) "-" else paste(class(x), collapse = "/"),
                       character(1))
        args <- setdiff(names(fm), "...")
        if (length(args) == 0) {
            lines <- c(lines, paste(kind, nm, dots, "<none>", "-", "-", sep = "\t"))
        }
        for (a in args) {
            lines <- c(lines, paste(kind, nm, dots, a, text[[a]], clss[[a]], sep = "\t"))
        }
    }
}
writeLines(lines, commandArgs(trailingOnly = TRUE)[1])
cat("FORMALS", length(exports), "exports +", length(helpers), "helpers,",
    length(lines), "formals\n")
