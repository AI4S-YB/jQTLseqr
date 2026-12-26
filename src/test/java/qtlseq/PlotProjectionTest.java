package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import qtlseq.analysis.PlotSpec;
import qtlseq.analysis.Plots;
import qtlseq.io.DataFrame;

/** Render-stage regressions: ggplot coord projection is not raw scale mapping. */
class PlotProjectionTest {
    private static final double TOP = 22, BOTTOM = 524, MIDDLE = 273;
    private static final double[] ENVELOPE = { 0, Double.POSITIVE_INFINITY, 0,
            PlotSpec.NA, 0, Double.NEGATIVE_INFINITY, 0, PlotSpec.NA, 0 };
    private static final Pattern POINT = Pattern.compile("([ML])\\s*([-+0-9.eE]+),([-+0-9.eE]+)");

    private static DataFrame edgeFrame() {
        int n = ENVELOPE.length;
        DataFrame df = new DataFrame(n);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, n);
        Arrays.fill(chrom.strings, "chr2");
        chrom.levels = new String[] { "unused", "chr2" };
        df.put("CHROM", chrom);
        int[] pos = new int[n];
        for (int i = 0; i < n; i++) { pos[i] = i + 1; }
        df.putInt("POS", pos);
        df.putDouble("Gprime", ENVELOPE.clone());
        df.putDouble("tricubeDeltaSNP", ENVELOPE.clone());
        df.putDouble("CI_95", ENVELOPE.clone());
        double[] p = new double[n];
        Arrays.fill(p, .8);
        p[1] = .000001;
        df.putDouble("pvalue", p);
        return df;
    }

    private static Document parse(String svg) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return f.newDocumentBuilder().parse(new InputSource(new StringReader(svg)));
    }

    private static boolean inPanel(Element e, int panel) {
        for (Node p = e.getParentNode(); p instanceof Element; p = p.getParentNode()) {
            if (("url(#panel" + panel + ")").equals(((Element) p).getAttribute("clip-path"))) { return true; }
        }
        return false;
    }

    private static List<Element> paths(Document svg, String colour, int panel) {
        List<Element> found = new ArrayList<>();
        NodeList nodes = svg.getElementsByTagName("path");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element p = (Element) nodes.item(i);
            if (colour.equals(p.getAttribute("stroke")) && inPanel(p, panel)) { found.add(p); }
        }
        return found;
    }

    private static List<List<double[]>> runs(Element path) {
        List<List<double[]>> out = new ArrayList<>();
        Matcher m = POINT.matcher(path.getAttribute("d"));
        List<double[]> run = null;
        while (m.find()) {
            if ("M".equals(m.group(1))) { run = new ArrayList<>(); out.add(run); }
            assertTrue(run != null, "a segment starts with M");
            run.add(new double[] { Double.parseDouble(m.group(2)), Double.parseDouble(m.group(3)) });
        }
        for (List<double[]> r : out) { assertTrue(r.size() >= 2, "never emit isolated M-only runs"); }
        return out;
    }

    private static void assertEdgesAndMissingGap(Element path, double firstEdge, double secondEdge) {
        List<List<double[]>> runs = runs(path);
        assertEquals(2, runs.size(), "NA slots split the path; Inf slots must not split it");
        for (List<double[]> run : runs) { assertEquals(3, run.size()); }
        assertEquals(MIDDLE, runs.get(0).get(0)[1]);
        assertEquals(firstEdge, runs.get(0).get(1)[1]);
        assertEquals(MIDDLE, runs.get(0).get(2)[1]);
        assertEquals(MIDDLE, runs.get(1).get(0)[1]);
        assertEquals(secondEdge, runs.get(1).get(1)[1]);
        assertEquals(MIDDLE, runs.get(1).get(2)[1]);
        assertTrue(runs.get(0).get(2)[0] < runs.get(1).get(0)[0], "the NA gap is not bridged");
    }

    @Test
    void simulatedSignedInfinitiesReachEdgesWhileNaStillBreaksPaths() throws Exception {
        int[] depth = { 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        Document svg = parse(new Plots().simThresholds(depth, new double[][] { ENVELOPE.clone() }, new String[] { "CI_95" }));
        List<Element> paths = paths(svg, "#F8766D", 1);
        assertEquals(2, paths.size(), "both signed envelopes must retain their infinite peaks");
        assertEdgesAndMissingGap(paths.get(0), TOP, BOTTOM);
        assertEdgesAndMissingGap(paths.get(1), BOTTOM, TOP);
    }

    @Test
    void explicitDeltaLimitsKeepInfinityButNotMissingValues() throws Exception {
        Document svg = parse(new Plots().qtlStats(edgeFrame(), null, "deltaSNP", true, true, false, true, .05));
        List<Element> main = paths(svg, "black", 1), ci = paths(svg, "#F8766D", 1);
        assertEquals(1, main.size(), "main delta line must not disappear at Inf");
        assertEquals(2, ci.size(), "mirrored CI line must not disappear at Inf");
        assertEdgesAndMissingGap(main.get(0), TOP, BOTTOM);
        assertEdgesAndMissingGap(ci.get(0), TOP, BOTTOM);
        assertEdgesAndMissingGap(ci.get(1), BOTTOM, TOP);
    }

    @Test
    void pointsAtSignedInfinityAreDrawnAtPanelEdges() throws Exception {
        Document svg = parse(new Plots().qtlStats(edgeFrame(), null, "Gprime", true, false, false, false, .05));
        NodeList points = svg.getElementsByTagName("circle");
        assertEquals(7, points.getLength(), "five finite and two infinite points; only the two NA slots drop");
        assertEquals(TOP, Double.parseDouble(((Element) points.item(1)).getAttribute("cy")));
        assertEquals(BOTTOM, Double.parseDouble(((Element) points.item(4)).getAttribute("cy")));
    }

    @Test
    void infiniteFdrInterceptIsDrawnAtPanelEdge() throws Exception {
        Document svg = parse(new Plots().qtlStats(edgeFrame(), null, "Gprime", true, true, true, false, .05));
        List<Element> thresholds = new ArrayList<>();
        NodeList lines = svg.getElementsByTagName("line");
        for (int i = 0; i < lines.getLength(); i++) {
            Element line = (Element) lines.item(i);
            if ("red".equals(line.getAttribute("stroke")) && inPanel(line, 1)) { thresholds.add(line); }
        }
        assertEquals(1, thresholds.size(), "an Inf FDR intercept is not a missing threshold");
        assertEquals(TOP, Double.parseDouble(thresholds.get(0).getAttribute("y1")));
        assertEquals(TOP, Double.parseDouble(thresholds.get(0).getAttribute("y2")));
    }

    @Test
    void omittedPeakThresholdSubsetStillRetainsInfiniteMainPeak() throws Exception {
        DataFrame df = edgeFrame();
        df.col("CHROM").strings[8] = "chr10";
        df.col("CHROM").levels = new String[] { "chr2", "chr10" };
        df.col("Gprime").doubles[8] = 1000;
        df.col("pvalue").doubles[1] = .8;
        df.col("pvalue").doubles[8] = .000001;
        PlotSpec spec = PlotSpec.qtlStats(df, Arrays.asList("chr2"), "Gprime", true, true, true, false, .05);
        assertTrue(spec.panels.get(0).y.hi > 1000, "the omitted peak still trains the threshold scale");
        List<Element> paths = paths(parse(new Plots().render(spec)), "black", 1);
        assertEquals(1, paths.size());
        List<List<double[]>> runs = runs(paths.get(0));
        assertEquals(2, runs.size());
        assertEquals(TOP, runs.get(0).get(1)[1], "Inf reaches expanded panel edge above the finite FDR line");
        assertEquals(BOTTOM, runs.get(1).get(1)[1]);
    }

    @Test
    void projectionKeepsMissingDistinctAndRescalesBeforeSquishing() {
        PlotSpec.Axis y = PlotSpec.Axis.of(-.55, .55);
        assertEquals(Double.doubleToRawLongBits(1.0), Double.doubleToRawLongBits(y.project(Double.POSITIVE_INFINITY)));
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(y.project(Double.NEGATIVE_INFINITY)));
        assertTrue(PlotSpec.isNA(y.project(PlotSpec.NA)));
        assertTrue(Double.isNaN(y.project(Double.NaN)));
        assertFalse(PlotSpec.isNA(y.project(Double.NaN)), "ordinary NaN is distinct from NA in projection dumps");
        PlotSpec allInf = PlotSpec.simThresholds(new int[] { 1, 2 },
                new double[][] { { Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY } }, new String[] { "CI_95" });
        PlotSpec.Panel p = allInf.panels.get(0);
        PlotSpec.Projection projection = allInf.layers.get(0).rows.get(0).project(p);
        assertTrue(Double.isNaN(projection.value("y")), "Inf minus an all-infinite trained range becomes NaN BEFORE squish");
        assertFalse(PlotSpec.isNA(projection.value("y")));
        double[] copy = projection.values();
        copy[1] = .5;
        assertTrue(Double.isNaN(projection.value("y")), "projection storage is defensive");
        assertFalse(new Plots().render(allInf).contains("<path "));
    }

    @Test
    void isolatedProjectedPointsNeverProduceAnMOnlyPath() {
        String svg = new Plots().simThresholds(new int[] { 1, 2, 3 },
                new double[][] { { Double.POSITIVE_INFINITY, PlotSpec.NA, 0 } }, new String[] { "CI_95" });
        assertFalse(svg.contains("<path "), "each run has only one projected point");
    }
}
