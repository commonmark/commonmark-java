package org.commonmark.ext.heading.anchor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Set;
import org.commonmark.Extension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.testutil.RenderingTestCase;
import org.junit.jupiter.api.Test;

public class HeadingAnchorTest extends RenderingTestCase {

    private static final Set<Extension> EXTENSIONS = Set.of(HeadingAnchorExtension.create());
    private static final Parser PARSER = Parser.builder().build();
    private static final HtmlRenderer RENDERER =
            HtmlRenderer.builder().extensions(EXTENSIONS).build();

    @Test
    public void baseCaseSingleHeader() {
        assertRendering(
                """
                # Heading here
                """,
                """
                <h1 id="heading-here">Heading here</h1>
                """);
    }

    @Test
    public void singleHeaderWithCodeBlock() {
        assertRendering(
                """
                Hi there
                # Heading `here`
                """,
                """
                <p>Hi there</p>
                <h1 id="heading-here">Heading <code>here</code></h1>
                """);
    }

    @Test
    public void duplicateHeadersMakeUniqueIds() {
        assertRendering(
                """
                # Heading here
                # Heading here
                """,
                """
                <h1 id="heading-here">Heading here</h1>
                <h1 id="heading-here-1">Heading here</h1>
                """);
    }

    @Test
    public void testSupplementalDiacriticalMarks() {
        assertRendering(
                "# a\u1DC0",
                """
                <h1 id="a\u1DC0">a\u1DC0</h1>
                """);
    }

    @Test
    public void testUndertieUnicodeDisplayed() {
        assertRendering(
                "# undertie \u203F",
                """
                <h1 id="undertie-\u203F">undertie \u203F</h1>
                """);
    }

    @Test
    public void testExplicitHeaderCollision() {
        assertRendering(
                """
                # Header
                # Header
                # Header-1
                """,
                """
                <h1 id="header">Header</h1>
                <h1 id="header-1">Header</h1>
                <h1 id="header-1">Header-1</h1>
                """);
    }

    @Test
    public void testCaseIsIgnoredWhenComparingIds() {
        assertRendering(
                """
                # HEADING here
                # heading here
                """,
                """
                <h1 id="heading-here">HEADING here</h1>
                <h1 id="heading-here-1">heading here</h1>
                """);
    }

    @Test
    public void testNestedBlocks() {
        assertRendering(
                """
                ## `h` `e` **l** *l* o
                """,
                """
                <h2 id="h-e-l-l-o"><code>h</code> <code>e</code> <strong>l</strong> <em>l</em> o</h2>
                """);
    }

    @Test
    public void boldEmphasisCharacters() {
        assertRendering(
                "# _hello_ **there**",
                "<h1 id=\"hello-there\"><em>hello</em> <strong>there</strong></h1>\n");
    }

    @Test
    public void testStrongEmphasis() {
        assertRendering(
                """
                # _**Hi there**_
                """,
                """
                <h1 id="hi-there"><em><strong>Hi there</strong></em></h1>
                """);
    }

    @Test
    public void testMultipleSpacesKept() {
        assertRendering(
                """
                # Hi  There
                """,
                """
                <h1 id="hi--there">Hi  There</h1>
                """);
    }

    @Test
    public void testNonAsciiCharacterHeading() {
        assertRendering(
                """
                # bär
                """,
                """
                <h1 id="bär">bär</h1>
                """);
    }

    @Test
    public void testCombiningDiaeresis() {
        assertRendering(
                """
                # Product\u036D\u036B
                """,
                """
                <h1 id="product\u036D\u036B">Product\u036D\u036B</h1>
                """);
    }

    @Test
    public void testTurkishLocale() {
        var defaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertRendering(
                    """
                    # TITLE
                    """,
                    """
                    <h1 id="title">TITLE</h1>
                    """);
            assertThat(IdGenerator.builder().build().generateId("TITLE")).isEqualTo("title");
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @Override
    protected String render(String source) {
        return RENDERER.render(PARSER.parse(source));
    }
}
