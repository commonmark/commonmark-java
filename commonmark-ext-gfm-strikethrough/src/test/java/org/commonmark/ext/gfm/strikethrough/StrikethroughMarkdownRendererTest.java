package org.commonmark.ext.gfm.strikethrough;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.commonmark.Extension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;
import org.junit.jupiter.api.Test;

public class StrikethroughMarkdownRendererTest {

    private static final Set<Extension> EXTENSIONS = Set.of(StrikethroughExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final MarkdownRenderer RENDERER =
            MarkdownRenderer.builder().extensions(EXTENSIONS).build();

    @Test
    public void testStrikethrough() {
        assertRoundTrip("~foo~ ~bar~\n");
        assertRoundTrip("~~foo~~ ~~bar~~\n");
        assertRoundTrip("~~f\\~oo~~ ~~bar~~\n");

        assertRoundTrip("\\~foo\\~\n");

        // Whitespace next to the delimiters
        assertRoundTrip("~&#32;foo~ ~~bar&#32;~~\n");
    }

    protected String render(String source) {
        return RENDERER.render(PARSER.parse(source));
    }

    private void assertRoundTrip(String input) {
        String rendered = render(input);
        assertThat(rendered).isEqualTo(input);
    }
}
