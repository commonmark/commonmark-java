package org.commonmark.ext.gfm.tables;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.function.Function;
import org.commonmark.Extension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;
import org.junit.jupiter.api.Test;

public class TableMarkdownRendererTest {

    private static final Set<Extension> EXTENSIONS = Set.of(TablesExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final MarkdownRenderer RENDERER =
            MarkdownRenderer.builder().extensions(EXTENSIONS).build();

    @Test
    public void testHeadNoBody() {
        assertRoundTrip("|Abc|\n|---|\n");
        assertRoundTrip("|Abc|Def|\n|---|---|\n");
        assertRoundTrip("|Abc||\n|---|---|\n");
    }

    @Test
    public void testHeadAndBody() {
        assertRoundTrip("|Abc|\n|---|\n|1|\n");
        assertRoundTrip("|Abc|Def|\n|---|---|\n|1|2|\n");
    }

    @Test
    public void testBodyHasFewerColumns() {
        // Could try not to write empty trailing cells but this is fine too
        assertRoundTrip("|Abc|Def|\n|---|---|\n|1||\n");
    }

    @Test
    public void testAlignment() {
        assertRoundTrip("|Abc|Def|\n|:---|---|\n|1|2|\n");
        assertRoundTrip("|Abc|Def|\n|---|---:|\n|1|2|\n");
        assertRoundTrip("|Abc|Def|\n|:---:|:---:|\n|1|2|\n");
    }

    @Test
    public void testInsideBlockQuote() {
        assertRoundTrip("> |Abc|Def|\n> |---|---|\n> |1|2|\n");
    }

    @Test
    public void testMultipleTables() {
        assertRoundTrip("|Abc|Def|\n|---|---|\n\n|One|\n|---|\n|Only|\n");
    }

    @Test
    public void testEscaping() {
        assertRoundTrip("|Abc|Def|\n|---|---|\n|Pipe in|text \\||\n");
        assertRoundTrip("|Abc|Def|\n|---|---|\n|Pipe in|code `\\|`|\n");
        assertRoundTrip("|Abc|Def|\n|---|---|\n|Inline HTML|<span>Foo\\|bar</span>|\n");
    }

    @Test
    public void backslashAtEndOfCell() {
        assertRoundTrip("|A\\\\ |B|\n|---|---|\n|C:\\\\ |12|\n|1|2\\\\ |\n");
    }

    @Test
    public void testEscaped() {
        // `|` in Text nodes needs to be escaped, otherwise the generated Markdown does not get
        // parsed back as a table
        assertRoundTrip("\\|Abc\\|\n\\|---\\|\n");
    }

    @Test
    public void testWhitespaceAtCellEdges() {
        String input = "|&#32;Key|Value&#9;|\n|---|---|\n|&#32;|&#9;|\n|&#9; a &#32;|b c|\n";
        assertRoundTrip(input);
        assertThat(render(renderAligned(input, null))).isEqualTo(input);
    }

    @Test
    public void testAlignedBasicTable() {
        String input = "| A |B|\n|---|---|\n| 1 |200|\n| longer | x |\n";
        String expected =
                "| A      | B   |\n"
                        + "| ------ | --- |\n"
                        + "| 1      | 200 |\n"
                        + "| longer | x   |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
        // Re-parsing the aligned table should remain identical (idempotent)
        assertThat(renderAligned(expected, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedColumnAlignments() {
        String input =
                "| L | C | R | N |\n"
                        + "|:---|:---:|---:|---|\n"
                        + "| a | bb | 1 | x |\n"
                        + "| long | center | 12345 | y |\n";
        String expected =
                "| L    |   C    |     R | N   |\n"
                        + "| :--- | :----: | ----: | --- |\n"
                        + "| a    |   bb   |     1 | x   |\n"
                        + "| long | center | 12345 | y   |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedShortColumnsUseMinimumDelimiterWidth() {
        String input = "|A|B|C|D|\n|:---|:---:|---:|---|\n|1|2|3|4|\n";
        String expected =
                "| A    |   B   |    C | D   |\n"
                        + "| :--- | :---: | ---: | --- |\n"
                        + "| 1    |   2   |    3 | 4   |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedInsideBlockQuoteAndAfterParagraph() {
        String input = "Intro paragraph.\n\n> | A | B |\n> | --- | --- |\n> | 1 | longer |\n";
        String expected =
                "Intro paragraph.\n\n"
                        + "> | A   | B      |\n"
                        + "> | --- | ------ |\n"
                        + "> | 1   | longer |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedWithFormattingEscapingAndDash() {
        String input =
                "| Col1 | Col2 |\n"
                        + "| --- | --- |\n"
                        + "| - item | `a\\|b` |\n"
                        + "| *em* | [link](https://example.com) |\n";
        String expected =
                "| Col1   | Col2                        |\n"
                        + "| ------ | --------------------------- |\n"
                        + "| - item | `a\\|b`                      |\n"
                        + "| *em*   | [link](https://example.com) |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedEmptyAndFewerBodyCells() {
        String input = "| Abc | Def |\n| --- | --- |\n| 1 |\n";
        String expected = "| Abc | Def |\n| --- | --- |\n| 1   |     |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedUnicodeGraphemeClustersWithBreakIterator() {
        // "e\u0301" (2 UTF-16 chars) and "a\u0300\u0323" (3 UTF-16 chars) are each 1 grapheme
        // cluster
        String acute = "e\u0301";
        String stacked = "a\u0300\u0323";
        String input =
                "| Name | Note |\n"
                        + "| --- | --- |\n"
                        + "| "
                        + acute
                        + " | "
                        + stacked
                        + " |\n"
                        + "| abc | xyz |\n";
        String expected =
                "| Name | Note |\n"
                        + "| ---- | ---- |\n"
                        + "| "
                        + acute
                        + "    | "
                        + stacked
                        + "    |\n"
                        + "| abc  | xyz  |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedWithCustomColumnWidthCalculator() {
        Function<String, Integer> cjkWidth =
                s -> s.codePoints().map(cp -> cp >= 0x4E00 && cp <= 0x9FFF ? 2 : 1).sum();
        String input = "| Key | Label |\n| --- | --- |\n| a | 你好 |\n| b | hi |\n";
        String expected =
                "| Key | Label |\n" + "| --- | ----- |\n" + "| a   | 你好  |\n" + "| b   | hi    |\n";
        assertThat(renderAligned(input, cjkWidth)).isEqualTo(expected);
    }

    @Test
    public void testAlignedHeaderOnlyAndMultipleTables() {
        String input =
                "| A | Header |\n|---|---|\n\nBetween tables.\n\n| X | Y |\n|---|---|\n| 1 | 2222 |\n";
        String expected =
                "| A   | Header |\n"
                        + "| --- | ------ |\n\n"
                        + "Between tables.\n\n"
                        + "| X   | Y    |\n"
                        + "| --- | ---- |\n"
                        + "| 1   | 2222 |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedInsideListItem() {
        String input = "- item\n\n  | A | B |\n  | --- | --- |\n  | 1 | longer |\n";
        String expected =
                "- item\n  \n"
                        + "  | A   | B      |\n"
                        + "  | --- | ------ |\n"
                        + "  | 1   | longer |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedSurrogatePairEmojiGraphemeCluster() {
        // "\uD83D\uDE00" is 2 UTF-16 chars (1 code point, 1 grapheme cluster)
        String emoji = "\uD83D\uDE00";
        String input = "| Icon | Text |\n| --- | --- |\n| " + emoji + " | a |\n| abcd | b |\n";
        String expected =
                "| Icon | Text |\n"
                        + "| ---- | ---- |\n"
                        + "| "
                        + emoji
                        + "    | a    |\n"
                        + "| abcd | b    |\n";
        assertThat(renderAligned(input, null)).isEqualTo(expected);
    }

    @Test
    public void testAlignedClampsNegativeWidthCalculatorAndAlignColumnsFalse() {
        String input = "| A | B |\n|---|---|\n| 1 | long |\n";
        // Negative widths from custom calculator clamp to 0; min delimiter width (3) still applies
        assertThat(renderAligned(input, s -> -5))
                .isEqualTo("| A    | B    |\n| --- | --- |\n| 1    | long    |\n");

        Set<Extension> unalignedExtensions =
                Set.of(TablesExtension.builder().alignColumns(false).build());
        Parser parser = Parser.builder().extensions(unalignedExtensions).build();
        MarkdownRenderer renderer =
                MarkdownRenderer.builder().extensions(unalignedExtensions).build();
        assertThat(renderer.render(parser.parse(input))).isEqualTo("|A|B|\n|---|---|\n|1|long|\n");
    }

    @Test
    public void testAlignedManuallyConstructedShortBodyRow() {
        org.commonmark.node.Document doc = new org.commonmark.node.Document();
        TableBlock table = new TableBlock();
        doc.appendChild(table);
        TableHead head = new TableHead();
        TableRow headRow = new TableRow();
        headRow.appendChild(cell("Col1", TableCell.Alignment.LEFT, true));
        headRow.appendChild(cell("Col2", TableCell.Alignment.RIGHT, true));
        head.appendChild(headRow);
        table.appendChild(head);

        TableBody body = new TableBody();
        TableRow shortRow = new TableRow();
        shortRow.appendChild(cell("x", TableCell.Alignment.LEFT, false));
        body.appendChild(shortRow);
        table.appendChild(body);

        Set<Extension> extensions = Set.of(TablesExtension.builder().alignColumns(true).build());
        MarkdownRenderer renderer = MarkdownRenderer.builder().extensions(extensions).build();
        assertThat(renderer.render(doc))
                .isEqualTo("| Col1 | Col2 |\n| :--- | ---: |\n| x    |      |\n");
    }

    private static TableCell cell(String text, TableCell.Alignment alignment, boolean header) {
        TableCell cell = new TableCell();
        cell.setAlignment(alignment);
        cell.setHeader(header);
        cell.appendChild(new org.commonmark.node.Text(text));
        return cell;
    }

    protected String render(String source) {
        return RENDERER.render(PARSER.parse(source));
    }

    private String renderAligned(String source, Function<String, Integer> widthCalculator) {
        Set<Extension> extensions =
                Set.of(
                        TablesExtension.builder()
                                .alignColumns(true)
                                .columnWidthCalculator(widthCalculator)
                                .build());
        Parser parser = Parser.builder().extensions(extensions).build();
        MarkdownRenderer renderer = MarkdownRenderer.builder().extensions(extensions).build();
        return renderer.render(parser.parse(source));
    }

    private void assertRoundTrip(String input) {
        String rendered = render(input);
        assertThat(rendered).isEqualTo(input);
    }
}
