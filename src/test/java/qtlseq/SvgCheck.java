package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Post-render structural gate for the SVG dialect emitted by Plots: finite
 * coordinates, positive canvas, nonnegative sizes, bounded geometry and text,
 * valid M/L paths and per-panel clipping. Text bounds are estimated (0.6 em
 * per character), not a substitute for the recorded browser visual review.
 * Layer counts, data values, missing slots and styles are checked against
 * ggplot_build by the independent plot-layer gate, not inferred here.
 */
public final class SvgCheck {
    private static final String NS = "http://www.w3.org/2000/svg";
    private static final String NUMBER = "[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?";
    private static final Pattern TOKEN = Pattern.compile("[ML]|" + NUMBER);
    private static final Pattern TRANSFORM = Pattern.compile("(translate|rotate)\\(([^)]*)\\)");
    private static final double EPS = 0.03; // two-decimal SVG coordinates

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("SvgCheck needs at least one SVG file");
        }
        int defects = 0;
        for (String name : args) {
            for (String error : inspect(Paths.get(name))) {
                System.out.println("SVG_CHECK " + Paths.get(name).getFileName() + ": " + error);
                defects++;
            }
        }
        if (defects != 0) {
            System.out.println("SVG_CHECK_FAILED defects=" + defects);
            System.exit(1);
        }
        System.out.println("SVG_CHECK_OK files=" + args.length);
    }

    static List<String> inspect(Path file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Document document = factory.newDocumentBuilder().parse(file.toFile());
        Element svg = document.getDocumentElement();
        List<String> errors = new ArrayList<>();
        if (!NS.equals(svg.getNamespaceURI()) || !"svg".equals(svg.getLocalName())) {
            errors.add("root is not an SVG element");
            return errors;
        }
        double width = number(svg, "width", Double.NaN);
        double height = number(svg, "height", Double.NaN);
        if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0) {
            errors.add("canvas dimensions must be positive finite numbers");
            return errors;
        }
        Box canvas = new Box(0, 0, width, height);
        Map<String, Box> clips = new LinkedHashMap<>();
        NodeList elements = svg.getElementsByTagNameNS(NS, "*");
        for (int i = 0; i < elements.getLength(); i++) {
            Element e = (Element) elements.item(i);
            if ("clipPath".equals(e.getLocalName())) {
                NodeList rectangles = e.getElementsByTagNameNS(NS, "rect");
                String id = e.getAttribute("id");
                if (id.isEmpty() || clips.containsKey(id) || rectangles.getLength() != 1) {
                    errors.add("clip path needs a unique id and exactly one rectangle");
                    continue;
                }
                try {
                    clips.put(id, rectangle((Element) rectangles.item(0), width, height));
                } catch (IllegalArgumentException ex) {
                    errors.add("invalid clip " + id + ": " + ex.getMessage());
                }
            }
        }
        for (int i = 0; i < elements.getLength(); i++) {
            Element e = (Element) elements.item(i);
            try {
                AffineTransform transform = transform(e);
                Box clip = panel(e, clips);
                String tag = e.getLocalName();
                if ("rect".equals(tag)) {
                    Box r = rectangle(e, width, height);
                    if (r.width <= 0 || r.height <= 0) {
                        throw new IllegalArgumentException("empty rectangle");
                    }
                    checkBounds(r, transform, canvas, "rectangle");
                } else if ("circle".equals(tag)) {
                    double x = number(e, "cx", 0), y = number(e, "cy", 0), radius = number(e, "r", Double.NaN);
                    if (!Double.isFinite(radius) || radius < 0) {
                        throw new IllegalArgumentException("invalid circle radius");
                    }
                    Box b = new Box(x - radius, y - radius, radius * 2, radius * 2);
                    checkBounds(b, transform, canvas, "circle");
                    if (clip != null && !clip.contains(x, y)) {
                        throw new IllegalArgumentException("circle centre outside its panel");
                    }
                } else if ("line".equals(tag)) {
                    double x1 = number(e, "x1", 0), x2 = number(e, "x2", 0);
                    double y1 = number(e, "y1", 0), y2 = number(e, "y2", 0);
                    point(x1, y1, transform, canvas, "line");
                    point(x2, y2, transform, canvas, "line");
                    if (clip != null && (!clip.contains(x1, y1) || !clip.contains(x2, y2))) {
                        throw new IllegalArgumentException("line outside its panel");
                    }
                } else if ("text".equals(tag)) {
                    double size = number(e, "font-size", 12);
                    if (!Double.isFinite(size) || size <= 0) {
                        throw new IllegalArgumentException("invalid text size");
                    }
                    double x = number(e, "x", 0), y = number(e, "y", 0);
                    double extent = size * 0.6 * e.getTextContent().codePointCount(0, e.getTextContent().length());
                    String anchor = e.getAttribute("text-anchor");
                    double left = "middle".equals(anchor) ? x - extent / 2 : "end".equals(anchor) ? x - extent : x;
                    checkBounds(new Box(left, y - size, extent, size * 1.25), transform, canvas,
                            "text '" + e.getTextContent() + "'");
                } else if ("path".equals(tag)) {
                    path(e, transform, canvas, clip);
                }
                if (e.hasAttribute("stroke-width") && number(e, "stroke-width", 0) < 0) {
                    throw new IllegalArgumentException("negative stroke width");
                }
                for (String opacity : new String[] {"opacity", "fill-opacity", "stroke-opacity"}) {
                    if (e.hasAttribute(opacity)) {
                        double value = number(e, opacity, 1);
                        if (!Double.isFinite(value) || value < 0 || value > 1) {
                            throw new IllegalArgumentException("invalid " + opacity);
                        }
                    }
                }
            } catch (IllegalArgumentException ex) {
                errors.add(e.getLocalName() + ": " + ex.getMessage());
            }
        }
        return errors;
    }

    private static Box rectangle(Element e, double width, double height) {
        double w = "100%".equals(e.getAttribute("width")) ? width : number(e, "width", Double.NaN);
        double h = "100%".equals(e.getAttribute("height")) ? height : number(e, "height", Double.NaN);
        return new Box(number(e, "x", 0), number(e, "y", 0), w, h);
    }

    private static void path(Element element, AffineTransform transform, Box canvas, Box clip) {
        String d = element.getAttribute("d");
        Matcher tokens = TOKEN.matcher(d);
        List<String> values = new ArrayList<>();
        int end = 0;
        while (tokens.find()) {
            if (!d.substring(end, tokens.start()).matches("[\\s,]*")) {
                throw new IllegalArgumentException("unparsable or non-finite path coordinate");
            }
            values.add(tokens.group());
            end = tokens.end();
        }
        if (!d.substring(end).matches("[\\s,]*") || values.isEmpty() || !"M".equals(values.get(0))) {
            throw new IllegalArgumentException("empty or unsupported path");
        }
        int points = 0, segmentPoints = 0;
        double previous = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < values.size();) {
            String token = values.get(i);
            if (token.equals("M") || token.equals("L")) {
                if (token.equals("M")) {
                    if (segmentPoints == 1) {
                        throw new IllegalArgumentException("single-point line segment");
                    }
                    previous = Double.NEGATIVE_INFINITY;
                    segmentPoints = 0;
                }
                i++;
            }
            if (i + 1 >= values.size()) {
                throw new IllegalArgumentException("path command without a coordinate pair");
            }
            double x = Double.parseDouble(values.get(i++)), y = Double.parseDouble(values.get(i++));
            point(x, y, transform, canvas, "path");
            if (clip != null) {
                if (!clip.contains(x, y)) {
                    throw new IllegalArgumentException("path point outside its own panel");
                }
                if (x < previous - EPS) {
                    throw new IllegalArgumentException("path runs backwards in its panel");
                }
            }
            previous = x;
            points++;
            segmentPoints++;
        }
        if (points < 2 || segmentPoints < 2) {
            throw new IllegalArgumentException("single-point line segment");
        }
    }

    private static Box panel(Element element, Map<String, Box> clips) {
        for (Node n = element; n instanceof Element; n = n.getParentNode()) {
            String ref = ((Element) n).getAttribute("clip-path");
            if (!ref.isEmpty()) {
                Matcher m = Pattern.compile("url\\(#([^)]*)\\)").matcher(ref);
                if (!m.matches() || !clips.containsKey(m.group(1))) {
                    throw new IllegalArgumentException("unresolved panel clip");
                }
                return clips.get(m.group(1));
            }
        }
        return null;
    }

    private static AffineTransform transform(Element e) {
        List<Element> parents = new ArrayList<>();
        for (Node n = e; n instanceof Element; n = n.getParentNode()) {
            parents.add(0, (Element) n);
        }
        AffineTransform result = new AffineTransform();
        for (Element parent : parents) {
            String value = parent.getAttribute("transform").trim();
            Matcher m = TRANSFORM.matcher(value);
            int end = 0;
            while (m.find()) {
                if (!value.substring(end, m.start()).trim().isEmpty()) {
                    throw new IllegalArgumentException("unsupported transform");
                }
                String[] parts = m.group(2).trim().split("[\\s,]+");
                double a = finite(Double.parseDouble(parts[0]));
                if (m.group(1).equals("translate") && (parts.length == 1 || parts.length == 2)) {
                    result.translate(a, parts.length == 2 ? finite(Double.parseDouble(parts[1])) : 0);
                } else if (m.group(1).equals("rotate") && (parts.length == 1 || parts.length == 3)) {
                    if (parts.length == 3) {
                        result.rotate(Math.toRadians(a), finite(Double.parseDouble(parts[1])),
                                finite(Double.parseDouble(parts[2])));
                    } else {
                        result.rotate(Math.toRadians(a));
                    }
                } else {
                    throw new IllegalArgumentException("unsupported transform");
                }
                end = m.end();
            }
            if (!value.substring(end).trim().isEmpty()) {
                throw new IllegalArgumentException("unsupported or non-finite transform");
            }
        }
        return result;
    }

    private static void checkBounds(Box box, AffineTransform transform, Box bounds, String label) {
        point(box.x, box.y, transform, bounds, label);
        point(box.x + box.width, box.y, transform, bounds, label);
        point(box.x, box.y + box.height, transform, bounds, label);
        point(box.x + box.width, box.y + box.height, transform, bounds, label);
    }

    private static void point(double x, double y, AffineTransform transform, Box bounds, String label) {
        Point2D point = transform.transform(new Point2D.Double(finite(x), finite(y)), null);
        if (!bounds.contains(point.getX(), point.getY())) {
            throw new IllegalArgumentException(label + " outside the canvas");
        }
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("non-finite coordinate or size");
        }
        return value;
    }

    private static double number(Element element, String name, double fallback) {
        String value = element.getAttribute(name);
        return value.isEmpty() ? fallback : finite(Double.parseDouble(value));
    }

    private static final class Box {
        final double x, y, width, height;

        Box(double x, double y, double width, double height) {
            this.x = finite(x);
            this.y = finite(y);
            this.width = finite(width);
            this.height = finite(height);
            if (width < 0 || height < 0) {
                throw new IllegalArgumentException("negative size");
            }
        }

        boolean contains(double px, double py) {
            return Double.isFinite(px) && Double.isFinite(py) && px >= x - EPS && px <= x + width + EPS
                    && py >= y - EPS && py <= y + height + EPS;
        }
    }

    private SvgCheck() {
    }
}
