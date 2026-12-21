package org.commonmark.renderer.markdown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.commonmark.testutil.Asserts.assertRendering;

import java.util.Set;
import org.commonmark.node.*;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class MarkdownRendererTest {

    // Leaf blocks

    @Test
    public void testThematicBreaks() {
        assertRoundTrip("___\n");
        assertRoundTrip("___\n\nfoo\n");
        // List item with hr -> hr needs to not use the same as the marker
        assertRoundTrip("* ___\n");
        assertRoundTrip("- ___\n");

        // Preserve the literal
        assertRoundTrip("----\n");
        assertRoundTrip("*****\n");

        // Apply fallback for null literal
        ThematicBreak node = new ThematicBreak();
        assertThat(render(node)).isEqualTo("___");
    }

    @Test
    public void testHeadings() {
        // Type of heading is currently not preserved
        assertRoundTrip("# foo\n");
        assertRoundTrip("## foo\n");
        assertRoundTrip("### foo\n");
        assertRoundTrip("#### foo\n");
        assertRoundTrip("##### foo\n");
        assertRoundTrip("###### foo\n");

        assertRoundTrip("Foo\nbar\n===\n");
        assertRoundTrip("Foo  \nbar\n===\n");
        assertRoundTrip("[foo\nbar](/url)\n===\n");

        assertRoundTrip("# foo\n\nbar\n");
    }

    @Test
    public void testIndentedCodeBlocks() {
        assertRoundTrip("    hi\n");
        assertRoundTrip("    hi\n    code\n");
        assertRoundTrip(">     hi\n>     code\n");
    }

    @Test
    public void testFencedCodeBlocks() {
        assertRoundTrip("```\ntest\n```\n");
        assertRoundTrip("~~~~\ntest\n~~~~\n");
        assertRoundTrip("```info\ntest\n```\n");
        assertRoundTrip(" ```\n test\n ```\n");
        assertRoundTrip("```\n```\n");

        // Preserve the length
        assertRoundTrip("````\ntest\n````\n");
        assertRoundTrip("~~~\ntest\n~~~~~~\n");
    }

    @Test
    public void testFencedCodeBlocksFromAst() {
        var doc = new Document();
        var codeBlock = new FencedCodeBlock();
        codeBlock.setLiteral("hi code");
        doc.appendChild(codeBlock);

        assertRendering("", "```\nhi code\n```\n", render(doc));

        codeBlock.setLiteral("hi`\n```\n``test");
        assertRendering("", "````\nhi`\n```\n``test\n````\n", render(doc));
    }

    @Test
    public void testHtmlBlocks() {
        assertRoundTrip("<div>test</div>\n");
        assertRoundTrip("> <div>\n> test\n> </div>\n");
    }

    @Test
    public void testParagraphs() {
        assertRoundTrip("foo\n");
        assertRoundTrip("foo\n\nbar\n");
    }

    // Container blocks

    @Test
    public void testBlockQuotes() {
        assertRoundTrip("> test\n");
        assertRoundTrip("> foo\n> bar\n");
        assertRoundTrip("> > foo\n> > bar\n");
        assertRoundTrip("> # Foo\n> \n> bar\n> baz\n");
    }

    @Test
    public void testBulletListItems() {
        assertRoundTrip("* foo\n");
        assertRoundTrip("- foo\n");
        assertRoundTrip("+ foo\n");
        assertRoundTrip("* foo\n  bar\n");
        assertRoundTrip("* ```\n  code\n  ```\n");
        assertRoundTrip("* foo\n\n* bar\n");
        // Note that the "  " in the second line is not necessary, but it's not wrong either.
        // We could try to avoid it in a future change, but not sure if necessary.
        assertRoundTrip("* foo\n  \n  bar\n");

        // Tight list
        assertRoundTrip("* foo\n* bar\n");
        // Tight list where the second item contains a loose list
        assertRoundTrip("- Foo\n  - Bar\n  \n  - Baz\n");

        // List item indent. This is a tricky one, but here the amount of space between the list
        // marker and "one" determines whether "two" is part of the list item or an indented code
        // block.
        // In this case, it's an indented code block because it's not indented enough to be part of
        // the list item.
        // If the renderer would just use "- one", then "two" would change from being an indented
        // code block to being a paragraph in the list item! So it is important for the renderer to
        // preserve the content indent of the list item.
        assertRoundTrip(" -    one\n\n     two\n");

        // Empty list
        assertRoundTrip("- \n\nFoo\n");

        // Item with only a link reference definition, which is not rendered. The next item still
        // needs to start on its own line, otherwise it becomes a nested list.
        assertThat(parseAndRender("- a\n- [foo]: /url\n- b\n")).isEqualTo("- a\n- \n- b\n");
    }

    @Test
    public void testBulletListItemsFromAst() {
        var doc = new Document();
        var list = new BulletList();
        var item = new ListItem();
        item.appendChild(new Text("Test"));
        list.appendChild(item);
        doc.appendChild(list);

        assertRendering("", "- Test\n", render(doc));

        list.setMarker("*");
        assertRendering("", "* Test\n", render(doc));
    }

    @Test
    public void testOrderedListItems() {
        assertRoundTrip("1. foo\n");
        assertRoundTrip("2. foo\n\n3. bar\n");

        // Tight list
        assertRoundTrip("1. foo\n2. bar\n");
        // Tight list where the second item contains a loose list
        assertRoundTrip("1. Foo\n   1. Bar\n   \n   2. Baz\n");

        assertRoundTrip(" 1.  one\n\n    two\n");

        // Item with only a link reference definition
        assertThat(parseAndRender("1. a\n2. [foo]: /url\n3. b\n")).isEqualTo("1. a\n2. \n3. b\n");
    }

    @Test
    public void testOrderedListItemsFromAst() {
        var doc = new Document();
        var list = new OrderedList();
        var item = new ListItem();
        item.appendChild(new Text("Test"));
        list.appendChild(item);
        doc.appendChild(list);

        assertRendering("", "1. Test\n", render(doc));

        list.setMarkerStartNumber(2);
        list.setMarkerDelimiter(")");
        assertRendering("", "2) Test\n", render(doc));
    }

    @Test
    public void testOrderedListItemsWithStartNumberLongerThanLaterNumber() {
        var source = "10001.\n20.\n";
        var doc = parse(source);
        assertRendering(source, "10001. \n10002. \n", render(doc));
    }

    // Inlines

    @Test
    public void testTabs() {
        assertRoundTrip("a\tb\n");
    }

    @Test
    public void testEscaping() {
        // These are a bit tricky. We always escape some characters, even though they only need
        // escaping if they would otherwise result in a different parse result (e.g. a link):
        assertRoundTrip("\\[a\\](/uri)\n");
        assertRoundTrip("\\`abc\\`\n");

        // Some characters only need to be escaped at the beginning of the line
        assertRoundTrip("\\- Test\n");
        assertRoundTrip("\\-\n");
        assertRoundTrip("\\+ Test\n");
        assertRoundTrip("\\+\n");
        assertRoundTrip("Test +\n");
        assertRoundTrip("Abc\n\\+ Test\n");
        assertRoundTrip("\\~~~\n");
        assertRoundTrip("~~ Test\n");
        assertRoundTrip("Test -\n");
        assertRoundTrip("Abc\n\n\\- Test\n");
        assertRoundTrip("\\# Test\n");
        assertRoundTrip("\\## Test\n");
        assertRoundTrip("\\#\n");
        assertRoundTrip("Foo\n\\===\n");
        // Only needs to be escaped after some text, not at beginning of paragraph
        assertRoundTrip("===\n");
        assertRoundTrip("a\n\n===\n");
        // The beginning of the line within the block, so disregarding prefixes
        assertRoundTrip("> \\- Test\n");
        assertRoundTrip("- \\- Test\n");
        // That's not the beginning of the line
        assertRoundTrip("`a`- foo\n");

        // This is a bit more tricky as we need to check for a list start
        assertRoundTrip("1\\. Foo\n");
        assertRoundTrip("999\\. Foo\n");
        assertRoundTrip("1\\.\n");
        assertRoundTrip("1\\) Foo\n");

        // Escaped whitespace, wow
        assertRoundTrip("&#9;foo\n");
        assertRoundTrip("&#32;   foo\n");
        // Whitespace at the end of a line is removed when parsing
        assertRoundTrip("foo&#9;\n");
        assertRoundTrip("# foo&#32;\n");
        assertRoundTrip("foo &#32;\nbar\n");
        assertRoundTrip("foo&#32;  \nbar\n");
        assertRoundTrip("foo&#10;&#10;bar\n");
        assertRoundTrip("foo&#13;&#13;bar\n");
    }

    @Test
    public void testCodeSpans() {
        assertRoundTrip("`foo`\n");
        assertRoundTrip("``foo ` bar``\n");
        assertRoundTrip("```foo `` ` bar```\n");

        assertRoundTrip("`` `foo ``\n");
        assertRoundTrip("``  `  ``\n");
        assertRoundTrip("` `\n");
    }

    @Test
    public void testEmphasis() {
        assertRoundTrip("*foo*\n");
        assertRoundTrip("foo*bar*\n");
        // When nesting, a different delimiter needs to be used
        assertRoundTrip("*_foo_*\n");
        assertRoundTrip("*_*foo*_*\n");
        assertRoundTrip("_*foo*_\n");

        // Not emphasis (needs * inside words)
        assertRoundTrip("foo\\_bar\\_\n");

        // Even when rendering a manually constructed tree, the emphasis delimiter needs to be
        // chosen correctly.
        Document doc = new Document();
        Paragraph p = new Paragraph();
        doc.appendChild(p);
        Emphasis e1 = new Emphasis();
        p.appendChild(e1);
        Emphasis e2 = new Emphasis();
        e1.appendChild(e2);
        e2.appendChild(new Text("hi"));
        assertThat(render(doc)).isEqualTo("*_hi_*\n");
    }

    @Test
    public void testStrongEmphasis() {
        assertRoundTrip("**foo**\n");
        assertRoundTrip("foo**bar**\n");
    }

    @Test
    public void testEmphasisWithUnescapedDelimiterCharacters() {
        // The leading "**" is not part of the emphasis, but escaping it would change the length of
        // the delimiter run and with that the nesting of the emphasis.
        assertRoundTrip("*****Hello*world****\n");
        // Escaped delimiter characters need to stay escaped.
        assertRoundTrip("\\**foo*bar\n");
        assertRoundTrip("\\*\\**a*b*foo*\n");
        assertRoundTrip("foo_bar_baz \\_foo\\_\n");
        assertRoundTrip("foo __*__\n");
        assertRoundTrip("*foo __bar *baz bim__ bam*\n");
        // At the start of a line, they could start a list item or thematic break
        assertThat(parseAndRender("Foo\n    ***\n")).isEqualTo("Foo\n\\*\\*\\*\n");
        assertThat(parseAndRender("Foo\n    * bar\n")).isEqualTo("Foo\n\\* bar\n");
        assertThat(parseAndRender("Foo\n    *\n")).isEqualTo("Foo\n\\*\n");
    }

    @Test
    public void testConstructedTextEscapesDelimiterCharacters() {
        Paragraph paragraph = new Paragraph();
        paragraph.appendChild(new Text("**"));
        Emphasis emphasis = new Emphasis("*");
        emphasis.appendChild(new Text("foo"));
        paragraph.appendChild(emphasis);
        Document document = new Document();
        document.appendChild(paragraph);
        assertThat(render(document)).isEqualTo("\\*\\**foo*\n");

        // Changing the literal of a parsed text node drops the information about unescaped
        // delimiters, as it doesn't match the new literal anymore.
        Node parsed = parse("foo*bar\n");
        Text text = (Text) parsed.getFirstChild().getFirstChild();
        assertThat(render(parsed)).isEqualTo("foo*bar\n");
        text.setLiteral("foo*baz");
        assertThat(render(parsed)).isEqualTo("foo\\*baz\n");
    }

    @Test
    public void testLinks() {
        assertRoundTrip("[link](/uri)\n");
        assertRoundTrip("[link](/uri \"title\")\n");
        assertRoundTrip("[link](<> \"title\")\n");
        assertRoundTrip("[link](</a\tb>)\n");
        assertRoundTrip("[link](</a\u007fb>)\n");
        assertRoundTrip("[link](</a\u0085b>)\n");
        assertRoundTrip("[link](</my uri>)\n");
        assertRoundTrip("[a](<b)c>)\n");
        assertRoundTrip("[a](<b(c>)\n");
        assertRoundTrip("[a](<b\\>c>)\n");
        assertRoundTrip("[a](<b\\\\\\>c>)\n");
        assertRoundTrip("[a](/uri \"foo \\\" bar\")\n");
        assertRoundTrip("[link](/uri \"tes\\\\\")\n");
        assertRoundTrip("[link](/url \"test&#10;&#10;\")\n");
        assertRoundTrip("[link](</url&#10;&#10;>)\n");
        assertRoundTrip("[link](/url \"test&#13;&#13;\")\n");
        assertRoundTrip("[link](</url&#13;&#13;>)\n");
    }

    @Test
    public void testImages() {
        assertRoundTrip("![link](/uri)\n");
        assertRoundTrip("![link](/uri \"title\")\n");
        assertRoundTrip("![link](<> \"title\")\n");
        assertRoundTrip("![link](</a\tb>)\n");
        assertRoundTrip("![link](</my uri>)\n");
        assertRoundTrip("![a](<b)c>)\n");
        assertRoundTrip("![a](<b(c>)\n");
        assertRoundTrip("![a](<b\\>c>)\n");
        assertRoundTrip("![a](<b\\\\\\>c>)\n");
        assertRoundTrip("![a](/uri \"foo \\\" bar\")\n");
        assertRoundTrip("![link](/url \"test&#13;&#13;\")\n");
        assertRoundTrip("![link](</url&#13;&#13;>)\n");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/url?value=&copy;",
                "/my uri?value=&copy;",
                "/url?value=&#65;",
                "/url?value=&#x41;",
                "/url?a=1&b=2"
            })
    public void testLinkDestinationPreservesLiteralAmpersands(String destination) {
        Link link = new Link(destination, null);
        link.appendChild(new Text("link"));

        Link reparsed = (Link) parse(render(link)).getFirstChild().getFirstChild();
        assertThat(reparsed.getDestination()).isEqualTo(destination);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/url?value=&copy;",
                "/my uri?value=&copy;",
                "/url?value=&#65;",
                "/url?value=&#x41;",
                "/url?a=1&b=2"
            })
    public void testImageDestinationPreservesLiteralAmpersands(String destination) {
        Image image = new Image(destination, null);
        image.appendChild(new Text("image"));

        Image reparsed = (Image) parse(render(image)).getFirstChild().getFirstChild();
        assertThat(reparsed.getDestination()).isEqualTo(destination);
    }

    @ParameterizedTest
    @ValueSource(strings = {"literal &copy;", "literal &#65;", "literal &#x41;", "bread & butter"})
    public void testLinkTitlePreservesLiteralAmpersands(String title) {
        Link link = new Link("/url", title);
        link.appendChild(new Text("link"));

        Link reparsed = (Link) parse(render(link)).getFirstChild().getFirstChild();
        assertThat(reparsed.getTitle()).isEqualTo(title);
    }

    @ParameterizedTest
    @ValueSource(strings = {"literal &copy;", "literal &#65;", "literal &#x41;", "bread & butter"})
    public void testImageTitlePreservesLiteralAmpersands(String title) {
        Image image = new Image("/url", title);
        image.appendChild(new Text("image"));

        Image reparsed = (Image) parse(render(image)).getFirstChild().getFirstChild();
        assertThat(reparsed.getTitle()).isEqualTo(title);
    }

    @Test
    public void testHtmlInline() {
        assertRoundTrip("<del>*foo*</del>\n");
    }

    @Test
    public void testHardLineBreaks() {
        assertRoundTrip("foo  \nbar\n");
        assertRoundTrip("foo  \n\\\nbar\n");
        assertRoundTrip("\\\nfoo\n");
        assertRoundTrip("- foo  \n  \\\n  bar\n");
    }

    @Test
    public void testSoftLineBreaks() {
        assertRoundTrip("foo\nbar\n");
    }

    @Test
    public void testCustomLineSeparator() {
        var renderer = MarkdownRenderer.builder().lineSeparator("\r\n").build();
        assertThat(renderer.render(parse("# Heading\n\nBody\n")))
                .isEqualTo("# Heading\r\n\r\nBody\r\n");
    }

    @Test
    public void overrideNodeRender() {
        var nodeRendererFactory =
                new MarkdownNodeRendererFactory() {
                    @Override
                    public NodeRenderer create(MarkdownNodeRendererContext context) {
                        return new NodeRenderer() {
                            @Override
                            public Set<Class<? extends Node>> getNodeTypes() {
                                return Set.of(Heading.class);
                            }

                            @Override
                            public void render(Node node) {
                                context.getWriter().raw("# Custom heading");
                            }
                        };
                    }

                    @Override
                    public Set<Character> getSpecialCharacters() {
                        return Set.of();
                    }
                };

        MarkdownRenderer renderer =
                MarkdownRenderer.builder().nodeRendererFactory(nodeRendererFactory).build();
        String rendered = renderer.render(parse("# Hello"));
        assertThat(rendered).isEqualTo("# Custom heading\n");
    }

    private void assertRoundTrip(String input) {
        String rendered = parseAndRender(input);
        assertThat(rendered).isEqualTo(input);
    }

    private String parseAndRender(String source) {
        Node parsed = parse(source);
        return render(parsed);
    }

    private Node parse(String source) {
        return Parser.builder().build().parse(source);
    }

    private String render(Node node) {
        return MarkdownRenderer.builder().build().render(node);
    }
}
