# jQTLseqr 中文使用指南

jQTLseqr 是 [QTLseqr 0.7.5.2](https://github.com/bmansfeld/QTLseqr) 的 Java 实现，支持 G′ 与 QTL-seq 两种混池定位方法。构建需要 JDK 11 和 Maven，运行分析不需要安装 R。

## 先验证安装

在仓库根目录运行 `mvn package`，得到 `target/qtlseq.jar`。Linux、macOS 或 Git Bash 可以执行 `sh examples/run.sh`。每次运行会在 `target/` 下新建一个示例目录，输出两份结果表和一张 SVG 图。示例有 2,400 个模拟位点，两种方法都应检出 Chr3 信号，峰位为 1,949,313 bp。

下列命令也可在 Windows 终端逐行运行。请新建工作目录存放自己的数据及输出，把示例命令中的 JAR 路径换成实际路径。Windows 可用 `qtlseq.cmd`、Linux 可用 `./qtlseq` 代替 `java -jar target/qtlseq.jar`。

## 1. 三种输入方式任选一种

以下命令使用同一个输出名。请把 `S1`、`S2` 替换为实际高池、低池样本名。样本名按完整字符串区分大小写，`S.1` 不会匹配 `S-1`。ΔSNP-index 是高池减低池，交换样本会改变方向。

| 文件 | 主要字段 | 示例命令 |
|---|---|---|
| GATK VariantsToTable | `CHROM POS REF ALT`，每池 `样本.AD`、`样本.DP`，建议包含 `样本.GQ` | `java -jar target/qtlseq.jar import --gatk examples/gatk_qtl.table --high S1 --low S2 --internal raw.tsv` |
| 逗号分隔表 | `CHROM POS REF ALT`，每池 `AD_REF.样本`、`AD_ALT.样本`，可选 `GQ.样本` | `java -jar target/qtlseq.jar import-table --file variants.csv --high S1 --low S2 --internal raw.tsv` |
| VCF 或 VCF.gz | 唯一样本列、`AD`、`DP`，建议包含 `GQ`；仅保留 `FILTER=PASS` | `java -jar target/qtlseq.jar importvcf --vcf variants.vcf.gz --high S1 --low S2 --internal raw.tsv` |

- 每条染色体应连续成块，组内按数值坐标升序排列。程序不会自动重排输入行。位置回退或染色体交错可能改变区域划分和曲线下面积。
- 科研分析建议先筛选双等位 SNP。GATK 与 VCF 路径按 `DP − AD_REF` 推算 ALT 深度，多等位记录不等于逐 ALT 分析。普通表路径按 `AD_REF + AD_ALT` 推算 DP。
- 两种表格要求高低池不同。VCF 允许同一样本双选以兼容上游，但不构成有效对照。使用 `--min-gq` 前先检查两池是否有完整质量值。

## 2. 过滤，然后分别分析

以下命令可接续 GATK 示例。**过滤阈值、窗口、群体类型和池大小都需要按实验设置**，不要直接套用示例数值。`--internal` 是命令间交换用的 TSV，不能用导出的 CSV 代替。

```sh
java -jar target/qtlseq.jar filter --in raw.tsv --ref-allele-freq 0.2 --min-total-depth 20 --max-total-depth 100 --min-sample-depth 10 --min-gq 30 --internal filtered.tsv
java -jar target/qtlseq.jar gprime --in filtered.tsv --window-size 1000000 --outlier-filter deltaSNP --filter-threshold 0.1 --count-policy bounded --strict --out gprime.csv --internal g.tsv
java -jar target/qtlseq.jar table --in g.tsv --method Gprime --alpha 0.05 --strict --out QTL_Gprime.csv
java -jar target/qtlseq.jar qtlseq --in filtered.tsv --window-size 1000000 --bulk-size 30 --pop-struc F2 --replications 10000 --seed 7 --intervals 95,99 --count-policy bounded --strict --out qtlseq.csv --internal q.tsv
java -jar target/qtlseq.jar table --in q.tsv --method QTLseq --interval 99 --strict --out QTL_QTLseq.csv
java -jar target/qtlseq.jar plot-qtl-stats --in q.tsv --var deltaSNP --intervals --equal-chroms --out delta.svg
```

只跑 QTL-seq 时可以跳过 `gprime` 和对应的 `table`。两池大小不等时使用 `--bulk-size 高池个体数,低池个体数`。群体类型为 `F2` 或 `RIL`，离群值过滤为 `deltaSNP` 或 `Hampel`。`--ref-allele-freq X` 保留 `X < REF_FRQ < 1−X`，不含端点。

## 3. 读结果与复现

- 看两份 `QTL_*.csv` 的 `CHROM`、`start`、`end` 和峰位置。最终表的 `nSNPs` 是区间内行数；明细表的同名列是逐位点滑窗计数。区间峰值和绝对峰的位置按上游规则分别选择，混合方向的区间建议回看明细。
- `--count-policy bounded` 计算实际落在 `(x−w/2, x+w/2]` 的位点数。默认 `legacy-tail-extra` 是历史兼容模式，窗口触及染色体末端时可能多计 1 个位点。每个分析命令都要单独指定计数策略。
- 建议在 `gprime`、`qtlseq` 和 `table` 都指定 `--strict`。这样非正基因组坐标、空输入、没有可用于检验的统计量和阈值组合会在写出前报错。**退出码为 0 且有可检验位点，但表中只有表头**，才可解释为所选阈值下未检出显著区间。报错后不要把旧文件当新结果。
- 重新计算置信区间时从同一份过滤结果出发，固定 `--seed`。`qtlseq --depth 10,20` 只模拟两个深度，不表示连续区间；通常应省略该参数。没有匹配深度的位点可能缺少置信区间。
- 保存输入校验值、样本方向、参考基因组版本、完整命令、随机种子和软件版本。没有指定种子时，重复模拟不保证同一结果。输出目录中的 `.qtlseq-output.lock` 是事务锁文件。

[验证方法与已知边界](validation.md) · [R 函数与 Java 接口映射](api-mapping.md) · [引用信息](../CITATION.cff)
