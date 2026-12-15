package org.commonmark.ext.gfm.tables.internal;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.commonmark.ext.gfm.tables.*;
import org.commonmark.node.Node;
import org.commonmark.renderer.markdown.MarkdownNodeRendererContext;
import org.commonmark.renderer.markdown.MarkdownWriter;
import org.commonmark.text.AsciiMatcher;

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
        List<List<RenderedCell>> headRows = new ArrayList<>();
        List<List<RenderedCell>> bodyRows = new ArrayList<>();

        for (Node section = tableBlock.getFirstChild();
                section != null;
                section = section.getNext()) {
            if (section instanceof TableHead) {
                collectRows(section, headRows, alignments, true);
            } else if (section instanceof TableBody) {
                collectRows(section, bodyRows, alignments, false);
            }
        }

        int numColumns = alignments.size();
        for (List<RenderedCell> row : headRows) {
            numColumns = Math.max(numColumns, row.size());
        }
        for (List<RenderedCell> row : bodyRows) {
            numColumns = Math.max(numColumns, row.size());
        }
        if (numColumns == 0) {
            writer.block();
            return;
        }

        int[] colWidths = new int[numColumns];
        for (int c = 0; c < alignments.size(); c++) {
            colWidths[c] = minDelimiterWidth(alignments.get(c));
        }
        for (int c = alignments.size(); c < numColumns; c++) {
            colWidths[c] = minDelimiterWidth(null);
        }
        updateMaxWidths(headRows, colWidths);
        updateMaxWidths(bodyRows, colWidths);

        writer.pushTight(true);
        for (List<RenderedCell> row : headRows) {
            writeAlignedRow(row, alignments, colWidths, numColumns);
        }
        if (!alignments.isEmpty()) {
            writeDelimiterRow(alignments, colWidths);
        }
        for (List<RenderedCell> row : bodyRows) {
            writeAlignedRow(row, alignments, colWidths, numColumns);
        }
        writer.popTight();
        writer.block();
    }

    private void collectRows(
            Node section,
            List<List<RenderedCell>> targetRows,
            List<TableCell.Alignment> alignments,
            boolean isHead) {
        for (Node rowNode = section.getFirstChild(); rowNode != null; rowNode = rowNode.getNext()) {
            if (!(rowNode instanceof TableRow)) {
                continue;
            }
            List<RenderedCell> cells = new ArrayList<>();
            for (Node cellNode = rowNode.getFirstChild();
                    cellNode != null;
                    cellNode = cellNode.getNext()) {
                if (!(cellNode instanceof TableCell)) {
                    continue;
                }
                TableCell cell = (TableCell) cellNode;
                if (isHead && targetRows.isEmpty()) {
                    alignments.add(cell.getAlignment());
                }
                writer.pushRawEscape(pipe);
                String text;
                try {
                    text = writer.capture(() -> renderChildren(cell));
                } finally {
                    writer.popRawEscape();
                }
                int width = Math.max(0, columnWidthCalculator.apply(text));
                cells.add(new RenderedCell(text, width));
            }
            targetRows.add(cells);
        }
    }

    private static void updateMaxWidths(List<List<RenderedCell>> rows, int[] colWidths) {
        for (List<RenderedCell> row : rows) {
            for (int c = 0; c < row.size(); c++) {
                colWidths[c] = Math.max(colWidths[c], row.get(c).width);
            }
        }
    }

    private void writeAlignedRow(
            List<RenderedCell> row,
            List<TableCell.Alignment> alignments,
            int[] colWidths,
            int numColumns) {
        for (int c = 0; c < numColumns; c++) {
            RenderedCell cell = c < row.size() ? row.get(c) : new RenderedCell("", 0);
            TableCell.Alignment alignment = c < alignments.size() ? alignments.get(c) : null;
            int pad = Math.max(0, colWidths[c] - cell.width);
            writer.raw("| ");
            writePaddedCell(cell.text, alignment, pad);
            writer.raw(" ");
        }
        writer.raw("|");
        writer.block();
    }

    private void writePaddedCell(String text, TableCell.Alignment alignment, int pad) {
        if (alignment == TableCell.Alignment.RIGHT) {
            writeRepeated(' ', pad);
            writer.raw(text);
        } else if (alignment == TableCell.Alignment.CENTER) {
            int leftPad = pad / 2;
            int rightPad = pad - leftPad;
            writeRepeated(' ', leftPad);
            writer.raw(text);
            writeRepeated(' ', rightPad);
        } else {
            writer.raw(text);
            writeRepeated(' ', pad);
        }
    }

    private void writeDelimiterRow(List<TableCell.Alignment> alignments, int[] colWidths) {
        for (int c = 0; c < alignments.size(); c++) {
            TableCell.Alignment alignment = alignments.get(c);
            int width = colWidths[c];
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
        if (alignment == TableCell.Alignment.CENTER) {
            return 5;
        } else if (alignment == TableCell.Alignment.LEFT
                || alignment == TableCell.Alignment.RIGHT) {
            return 4;
        }
        return 3;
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
        private final String text;
        private final int width;

        private RenderedCell(String text, int width) {
            this.text = text;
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
        writer.pushRawEscape(pipe);
        renderChildren(node);
        writer.popRawEscape();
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
