package org.commonmark.ext.gfm.tables.internal;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.commonmark.ext.gfm.tables.*;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.renderer.markdown.MarkdownNodeRendererContext;
import org.commonmark.renderer.markdown.MarkdownWriter;
import org.commonmark.text.AsciiMatcher;
import org.commonmark.text.Characters;

/**
 * The Table node renderer that is needed for rendering GFM tables (GitHub Flavored Markdown) to
 * Markdown.
 */
public class TableMarkdownNodeRenderer extends TableNodeRenderer {
    private final MarkdownWriter writer;
    private final MarkdownNodeRendererContext context;
    private final boolean alignColumns;
    private final Function<String, Integer> columnWidthCalculator;

    private final AsciiMatcher pipe = AsciiMatcher.builder().c('|').build();

    private final List<TableCell.Alignment> columns = new ArrayList<>();

    public TableMarkdownNodeRenderer(MarkdownNodeRendererContext context) {
        this(context, false, null);
    }

    public TableMarkdownNodeRenderer(
            MarkdownNodeRendererContext context,
            boolean alignColumns,
            Function<String, Integer> columnWidthCalculator) {
        this.writer = context.getWriter();
        this.context = context;
        this.alignColumns = alignColumns;
        this.columnWidthCalculator =
                columnWidthCalculator != null
                        ? columnWidthCalculator
                        : TableMarkdownNodeRenderer::defaultColumnWidth;
    }

    @Override
    protected void renderBlock(TableBlock node) {
        if (!alignColumns) {
            columns.clear();
            writer.pushTight(true);
            renderChildren(node);
            writer.popTight();
            writer.block();
            return;
        }
        renderAlignedBlock(node);
    }

    private void renderAlignedBlock(TableBlock tableBlock) {
        List<TableCell.Alignment> alignments = new ArrayList<>();
        List<Integer> colWidths = new ArrayList<>();
        List<List<RenderedCell>> headRows = new ArrayList<>();
        List<List<RenderedCell>> bodyRows = new ArrayList<>();

        for (Node section = tableBlock.getFirstChild();
                section != null;
                section = section.getNext()) {
            if (section instanceof TableHead) {
                collectRows(section, headRows, alignments, colWidths, true);
            } else if (section instanceof TableBody) {
                collectRows(section, bodyRows, alignments, colWidths, false);
            }
        }

        if (colWidths.isEmpty()) {
            writer.block();
            return;
        }

        writer.pushTight(true);
        for (List<RenderedCell> row : headRows) {
            writeAlignedRow(row, alignments, colWidths);
        }
        writeDelimiterRow(alignments, colWidths);
        for (List<RenderedCell> row : bodyRows) {
            writeAlignedRow(row, alignments, colWidths);
        }
        writer.popTight();
        writer.block();
    }

    private void collectRows(
            Node section,
            List<List<RenderedCell>> targetRows,
            List<TableCell.Alignment> alignments,
            List<Integer> colWidths,
            boolean isHead) {
        for (Node rowNode = section.getFirstChild(); rowNode != null; rowNode = rowNode.getNext()) {
            if (!(rowNode instanceof TableRow)) {
                continue;
            }
            List<RenderedCell> cells = new ArrayList<>();
            int c = 0;
            for (Node cellNode = rowNode.getFirstChild();
                    cellNode != null;
                    cellNode = cellNode.getNext()) {
                if (!(cellNode instanceof TableCell)) {
                    continue;
                }
                TableCell cell = (TableCell) cellNode;
                if (colWidths.size() <= c) {
                    colWidths.add(minDelimiterWidth(null));
                }
                if (isHead && targetRows.isEmpty()) {
                    TableCell.Alignment alignment = cell.getAlignment();
                    alignments.add(alignment);
                    colWidths.set(c, Math.max(colWidths.get(c), minDelimiterWidth(alignment)));
                }
                String rawText = renderCellText(cell);
                int width = Math.max(0, columnWidthCalculator.apply(rawText));
                colWidths.set(c, Math.max(colWidths.get(c), width));
                cells.add(new RenderedCell(rawText, width));
                c++;
            }
            targetRows.add(cells);
        }
    }

    private void writeAlignedRow(
            List<RenderedCell> row, List<TableCell.Alignment> alignments, List<Integer> colWidths) {
        for (int c = 0; c < colWidths.size(); c++) {
            RenderedCell cell = c < row.size() ? row.get(c) : new RenderedCell("", 0);
            TableCell.Alignment alignment = c < alignments.size() ? alignments.get(c) : null;
            int pad = Math.max(0, colWidths.get(c) - cell.width);
            writer.raw("| ");
            writePaddedCell(cell.rawText, alignment, pad);
            writer.raw(" ");
        }
        writer.raw("|");
        writer.block();
    }

    private void writePaddedCell(String rawText, TableCell.Alignment alignment, int pad) {
        if (alignment == TableCell.Alignment.RIGHT) {
            writeRepeated(' ', pad);
            writer.raw(rawText);
        } else if (alignment == TableCell.Alignment.CENTER) {
            int leftPad = pad / 2;
            int rightPad = pad - leftPad;
            writeRepeated(' ', leftPad);
            writer.raw(rawText);
            writeRepeated(' ', rightPad);
        } else {
            writer.raw(rawText);
            writeRepeated(' ', pad);
        }
    }

    private void writeDelimiterRow(List<TableCell.Alignment> alignments, List<Integer> colWidths) {
        for (int c = 0; c < colWidths.size(); c++) {
            TableCell.Alignment alignment = c < alignments.size() ? alignments.get(c) : null;
            int width = colWidths.get(c);
            writer.raw("| ");
            if (alignment == TableCell.Alignment.LEFT) {
                writer.raw(':');
                writeRepeated('-', width - 1);
            } else if (alignment == TableCell.Alignment.RIGHT) {
                writeRepeated('-', width - 1);
                writer.raw(':');
            } else if (alignment == TableCell.Alignment.CENTER) {
                writer.raw(':');
                writeRepeated('-', width - 2);
                writer.raw(':');
            } else {
                writeRepeated('-', width);
            }
            writer.raw(" ");
        }
        writer.raw("|");
        writer.block();
    }

    private void writeRepeated(char c, int count) {
        for (int i = 0; i < count; i++) {
            writer.raw(c);
        }
    }

    private static int minDelimiterWidth(TableCell.Alignment alignment) {
        int defaultWidth = "---".length();
        if (alignment == TableCell.Alignment.CENTER) {
            return defaultWidth + 2;
        } else if (alignment == TableCell.Alignment.LEFT
                || alignment == TableCell.Alignment.RIGHT) {
            return defaultWidth + 1;
        }
        return defaultWidth;
    }

    private static int defaultColumnWidth(String cell) {
        if (cell.isEmpty()) {
            return 0;
        }
        BreakIterator it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(cell);
        int count = 0;
        while (it.next() != BreakIterator.DONE) {
            count++;
        }
        return count;
    }

    private static final class RenderedCell {
        private final String rawText;
        private final int width;

        private RenderedCell(String rawText, int width) {
            this.rawText = rawText;
            this.width = width;
        }
    }

    @Override
    protected void renderHead(TableHead node) {
        renderChildren(node);
        for (TableCell.Alignment columnAlignment : columns) {
            writer.raw('|');
            if (columnAlignment == TableCell.Alignment.LEFT) {
                writer.raw(":---");
            } else if (columnAlignment == TableCell.Alignment.RIGHT) {
                writer.raw("---:");
            } else if (columnAlignment == TableCell.Alignment.CENTER) {
                writer.raw(":---:");
            } else {
                writer.raw("---");
            }
        }
        writer.raw("|");
        writer.block();
    }

    @Override
    protected void renderBody(TableBody node) {
        renderChildren(node);
    }

    @Override
    protected void renderRow(TableRow node) {
        renderChildren(node);
        // Trailing | at the end of the line
        writer.raw("|");
        writer.block();
    }

    @Override
    protected void renderCell(TableCell node) {
        if (node.getParent() != null && node.getParent().getParent() instanceof TableHead) {
            columns.add(node.getAlignment());
        }
        writer.raw("|");
        if (hasEdgeWhitespace(node.getFirstChild(), true)
                || hasEdgeWhitespace(node.getLastChild(), false)) {
            writer.raw(renderCellText(node));
        } else {
            renderCellContents(node);
        }
        // Even a doubled backslash escapes the next pipe when the table is split into cells.
        if (writer.getLastChar() == '\\') {
            writer.raw(' ');
        }
    }

    private static boolean hasEdgeWhitespace(Node node, boolean start) {
        if (!(node instanceof Text)) {
            return false;
        }
        String text = ((Text) node).getLiteral();
        return !text.isEmpty() && Characters.isSpaceOrTab(text, start ? 0 : text.length() - 1);
    }

    private void renderCellContents(TableCell cell) {
        writer.pushRawEscape(pipe);
        try {
            renderChildren(cell);
        } finally {
            writer.popRawEscape();
        }
    }

    private String renderCellText(TableCell cell) {
        String text = writer.capture(() -> renderCellContents(cell));
        // The table parser trims spaces and tabs before parsing inlines. A character reference
        // at each edge keeps any whitespace between them intact.
        if (Characters.isSpaceOrTab(text, 0)) {
            text = (text.charAt(0) == ' ' ? "&#32;" : "&#9;") + text.substring(1);
        }
        int last = text.length() - 1;
        if (last >= 0 && Characters.isSpaceOrTab(text, last)) {
            text = text.substring(0, last) + (text.charAt(last) == ' ' ? "&#32;" : "&#9;");
        }
        return text;
    }

    private void renderChildren(Node parent) {
        Node node = parent.getFirstChild();
        while (node != null) {
            Node next = node.getNext();
            context.render(node);
            node = next;
        }
    }
}
