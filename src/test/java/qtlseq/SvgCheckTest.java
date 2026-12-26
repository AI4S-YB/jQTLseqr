package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Permanent fault injections for the post-render SVG checker. */
class SvgCheckTest {
    @TempDir
    Path tmp;

    private List<String> errors(String body) throws Exception {
        Path file = tmp.resolve("plot.svg");
        Files.writeString(file, "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"900\" height=\"580\">"
                + body + "</svg>", StandardCharsets.UTF_8);
        return SvgCheck.inspect(file);
    }

    @Test
    void validRenderedPrimitivesAndRotatedTextPass() throws Exception {
        assertEquals(List.of(), errors("<rect width=\"100%\" height=\"100%\"/>"
                + "<rect x=\"30\" y=\"20\" width=\"200\" height=\"100\"/>"
                + "<text x=\"50\" y=\"40\" font-size=\"12\">legend</text>"
                + "<text transform=\"translate(14,200) rotate(-90)\" font-size=\"12\" text-anchor=\"middle\">y label</text>"
                + "<circle cx=\"50\" cy=\"50\" r=\"2\"/>"
                + "<line x1=\"40\" y1=\"50\" x2=\"90\" y2=\"100\"/>"
                + "<path d=\"M 30,20 50,30 L 90,40\" fill=\"none\"/>"));
    }

    @Test
    void negativeEmptyAndNonFiniteShapesAreRejected() throws Exception {
        for (String body : new String[] {
            "<rect width=\"-2\" height=\"10\"/>",
            "<rect width=\"2\" height=\"0\"/>",
            "<rect width=\"1e309\" height=\"10\"/>",
            "<rect x=\"NaN\" width=\"10\" height=\"10\"/>",
            "<circle cx=\"20\" cy=\"20\" r=\"-1\"/>",
            "<circle cx=\"Inf\" cy=\"20\" r=\"1\"/>",
            "<line x1=\"20\" y1=\"20\" x2=\"Infinity\" y2=\"30\"/>"
        }) {
            assertFalse(errors(body).isEmpty(), body);
        }
    }

    @Test
    void pathsWithHiddenNanGarbageOrMissingPointsAreRejected() throws Exception {
        for (String d : new String[] {"", "M 10,10", "L 10,10 20,20", "M 10,10 L NaN,20",
                "M 10,10 L 20,Infinity", "M 10,10 L 20,20 garbage", "M 10,10 L 20",
                "M 10,10 M 20,20 L 30,30", "M 10,10 L 20,20 M 30,30"}) {
            assertFalse(errors("<path d=\"" + d + "\" fill=\"none\"/>").isEmpty(), d);
        }
    }

    @Test
    void separateNonemptyPathSegmentsAreAllowed() throws Exception {
        assertEquals(List.of(), errors("<path d=\"M 10,10 L 20,20 M 30,30 L 40,40\" fill=\"none\"/>"));
    }

    @Test
    void aPointInTheNextPanelIsNotExcusedByTheUnionOfPanels() throws Exception {
        String panels = "<defs><clipPath id=\"a\"><rect x=\"10\" y=\"10\" width=\"100\" height=\"200\"/></clipPath>"
                + "<clipPath id=\"b\"><rect x=\"110\" y=\"10\" width=\"100\" height=\"200\"/></clipPath></defs>";
        assertEquals(List.of(), errors(panels + "<g clip-path=\"url(#a)\"><path d=\"M 20,20 L 100,200\"/></g>"));
        List<String> bad = errors(panels + "<g clip-path=\"url(#a)\"><path d=\"M 20,20 L 150,200\"/></g>");
        assertTrue(bad.stream().anyMatch(s -> s.contains("own panel")), bad.toString());
    }

    @Test
    void missingClipAndBackwardsDataCoordinatesAreRejected() throws Exception {
        assertFalse(errors("<g clip-path=\"url(#missing)\"><path d=\"M 10,10 L 20,20\"/></g>").isEmpty());
        assertFalse(errors("<defs><clipPath id=\"a\"><rect x=\"10\" y=\"10\" width=\"100\" height=\"200\"/>"
                + "</clipPath></defs><g clip-path=\"url(#a)\"><path d=\"M 80,20 L 20,30\"/></g>").isEmpty());
    }

    @Test
    void legendsAndRotatedTitlesMustStayInsideTheCanvas() throws Exception {
        for (String body : new String[] {
            "<text x=\"895\" y=\"50\" font-size=\"12\">CI_9900000000</text>",
            "<rect x=\"850\" y=\"30\" width=\"190\" height=\"70\"/>",
            "<text transform=\"translate(-20,200) rotate(-90)\" font-size=\"12\">axis</text>",
            "<text transform=\"translate(NaN,200) rotate(-90)\" font-size=\"12\">axis</text>"
        }) {
            assertFalse(errors(body).isEmpty(), body);
        }
    }

    @Test
    void externalEntitiesAreRefusedWithoutReadingTheirTarget() throws Exception {
        Path file = tmp.resolve("external.svg");
        Files.writeString(file, "<!DOCTYPE svg [<!ENTITY xxe SYSTEM 'file:///not-to-read'>]>"
                + "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"900\" height=\"580\"><text>&xxe;</text></svg>");
        assertThrows(Exception.class, () -> SvgCheck.inspect(file));
    }
}
