package org.commonmark.renderer.markdown;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.node.*;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.text.AsciiMatcher;
import org.commonmark.text.CharMatcher;
import org.commonmark.text.Characters;

/**
 * The node renderer that renders all the core nodes (comes last in the order of node renderers).
 *
 * <p>Note that while sometimes it would be easier to record what kind of syntax was used on parsing
 * (e.g. ATX vs Setext heading), this renderer is intended to also work for documents that were
 * created by directly creating {@link Node Nodes} instead. So in order to support that, it
 * sometimes needs to do a bit more work.
 */
public class CoreMarkdownNodeRenderer extends AbstractVisitor implements NodeRenderer {

    private final AsciiMatcher textEscape;
    private final CharMatcher textEscapeInHeading;
    private final CharMatcher linkDestinationNeedsAngleBrackets =
            c -> Character.isISOControl(c) || " ()<>\\".indexOf(c) >= 0;
    private final CharMatcher linkDestinationEscape =
            AsciiMatcher.builder().c('<').c('>').c('\n').c('\r').c('\\').c('&').build();
    private final CharMatcher linkTitleEscapeInQuotes =
            AsciiMatcher.builder().c('"').c('\n').c('\r').c('\\').c('&').build();

    private final Pattern orderedListMarkerPattern = Pattern.compile("^([0-9]{1,9})([.)])");

    protected final MarkdownNodeRendererContext context;
    private final MarkdownWriter writer;

    /**
     * If we're currently within a {@link BulletList} or {@link OrderedList}, this keeps the context
     * of that list. It has a parent field so that it can represent a stack (for nested lists).
     */
    private ListHolder listHolder;

    /**
     * The last list that was rendered, with the marker or delimiter it was rendered with. A list
     * right after a list of the same type with the same marker would be parsed as part of it.
     */
    private Node lastList;

    private String lastListMarker;

    public CoreMarkdownNodeRenderer(MarkdownNodeRendererContext context) {
        this.context = context;
        this.writer = context.getWriter();

        textEscape =
                AsciiMatcher.builder()
                        .anyOf("[]<>`*_&\n\r\\")
                        .anyOf(context.getSpecialCharacters())
                        .build();
        textEscapeInHeading = AsciiMatcher.builder(textEscape).anyOf("#").build();
    }

    @Override
    public Set<Class<? extends Node>> getNodeTypes() {
        return Collections.unmodifiableSet(
                new HashSet<>(
                        Arrays.asList(
                                BlockQuote.class,
                                BulletList.class,
                                Code.class,
                                Document.class,
                                Emphasis.class,
                                FencedCodeBlock.class,
                                HardLineBreak.class,
                                Heading.class,
                                HtmlBlock.class,
                                HtmlInline.class,
                                Image.class,
                                IndentedCodeBlock.class,
                                Link.class,
                                ListItem.class,
                                OrderedList.class,
                                Paragraph.class,
                                SoftLineBreak.class,
                                StrongEmphasis.class,
                                Text.class,
                                ThematicBreak.class)));
    }

    @Override
    public void render(Node node) {
        node.accept(this);
    }

    @Override
    public void visit(Document document) {
        // No rendering itself
        visitChildren(document);
        writer.line();
    }

    @Override
    public void visit(ThematicBreak thematicBreak) {
        String literal = thematicBreak.getLiteral();
        if (literal == null) {
            // Let's use ___ as it doesn't introduce ambiguity with * or - list item markers
            literal = "___";
        }
        writer.raw(literal);
        writer.block();
    }

    @Override
    public void visit(Heading heading) {
        if (heading.getLevel() <= 2) {
            LineBreakVisitor lineBreakVisitor = new LineBreakVisitor();
            heading.accept(lineBreakVisitor);
            boolean isMultipleLines = lineBreakVisitor.hasLineBreak();

            if (isMultipleLines) {
                // Setext headings: Can have multiple lines, but only level 1 or 2
                visitChildren(heading);
                writer.line();
                if (heading.getLevel() == 1) {
                    // Note that it would be nice to match the length of the contents instead of
                    // just using 3, but that's not easy.
                    writer.raw("===");
                } else {
                    writer.raw("---");
                }
                writer.block();
                return;
            }
        }

        // ATX headings: Can't have multiple lines, but up to level 6.
        for (int i = 0; i < heading.getLevel(); i++) {
            writer.raw('#');
        }
        writer.raw(' ');
        visitChildren(heading);

        writer.block();
    }

    @Override
    public void visit(IndentedCodeBlock indentedCodeBlock) {
        String literal = indentedCodeBlock.getLiteral();
        // We need to respect line prefixes which is why we need to write it line by line (e.g. an
        // indented code block within a block quote)
        writer.writePrefix("    ");
        writer.pushPrefix("    ");
        List<String> lines = getLines(literal);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            writer.raw(line);
            if (i != lines.size() - 1) {
                writer.line();
            }
        }
        writer.popPrefix();
        writer.block();
    }

    @Override
    public void visit(FencedCodeBlock codeBlock) {
        String literal = codeBlock.getLiteral();
        String fenceChar =
                codeBlock.getFenceCharacter() != null ? codeBlock.getFenceCharacter() : "`";
        int openingFenceLength;
        if (codeBlock.getOpeningFenceLength() != null) {
            // If we have a known fence length, use it
            openingFenceLength = codeBlock.getOpeningFenceLength();
        } else {
            // Otherwise, calculate the closing fence length pessimistically, e.g. if the code block
            // itself contains a line with ```, we need to use a fence of length 4. If ``` occurs
            // with non-whitespace characters on a
            // line, we technically don't need a longer fence, but it's not incorrect to do so.
            int fenceCharsInLiteral = findMaxRunLength(fenceChar, literal);
            openingFenceLength = Math.max(fenceCharsInLiteral + 1, 3);
        }
        int closingFenceLength =
                codeBlock.getClosingFenceLength() != null
                        ? codeBlock.getClosingFenceLength()
                        : openingFenceLength;

        String openingFence = repeat(fenceChar, openingFenceLength);
        String closingFence = repeat(fenceChar, closingFenceLength);
        int indent = codeBlock.getFenceIndent();

        if (indent > 0) {
            String indentPrefix = repeat(" ", indent);
            writer.writePrefix(indentPrefix);
            writer.pushPrefix(indentPrefix);
        }

        writer.raw(openingFence);
        if (codeBlock.getInfo() != null) {
            writer.raw(codeBlock.getInfo());
        }
        writer.line();
        if (!literal.isEmpty()) {
            List<String> lines = getLines(literal);
            for (String line : lines) {
                writer.raw(line);
                writer.line();
            }
        }
        writer.raw(closingFence);
        if (indent > 0) {
            writer.popPrefix();
        }
        writer.block();
    }

    @Override
    public void visit(HtmlBlock htmlBlock) {
        List<String> lines = getLines(htmlBlock.getLiteral());
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            writer.raw(line);
            if (i != lines.size() - 1) {
                writer.line();
            }
        }
        writer.block();
    }

    @Override
    public void visit(Paragraph paragraph) {
        visitChildren(paragraph);
        writer.block();
    }

    @Override
    public void visit(BlockQuote blockQuote) {
        writer.writePrefix("> ");
        writer.pushPrefix("> ");
        visitChildren(blockQuote);
        writer.popPrefix();
        writer.block();
    }

    @Override
    public void visit(BulletList bulletList) {
        String marker = bulletList.getMarker() != null ? bulletList.getMarker() : "-";
        if (followsListWithMarker(bulletList, marker)) {
            // Changing the bullet starts a new list. Unlike "-" and "*", "+" can't make an item
            // that starts with a thematic break (e.g. "- ***") read as a thematic break itself.
            marker =
                    !marker.equals("+")
                            ? "+"
                            : startsWithThematicBreakUsing(bulletList, '-') ? "*" : "-";
        }
        writer.pushTight(bulletList.isTight());
        listHolder = new BulletListHolder(listHolder, marker);
        visitChildren(bulletList);
        listHolder = listHolder.parent;
        writer.popTight();
        writer.block();
        lastList = bulletList;
        lastListMarker = marker;
    }

    @Override
    public void visit(OrderedList orderedList) {
        String delimiter =
                orderedList.getMarkerDelimiter() != null ? orderedList.getMarkerDelimiter() : ".";
        if (followsListWithMarker(orderedList, delimiter)) {
            // Changing the delimiter starts a new list
            delimiter = delimiter.equals(".") ? ")" : ".";
        }
        writer.pushTight(orderedList.isTight());
        listHolder = new OrderedListHolder(listHolder, orderedList, delimiter);
        visitChildren(orderedList);
        listHolder = listHolder.parent;
        writer.popTight();
        writer.block();
        lastList = orderedList;
        lastListMarker = delimiter;
    }

    @Override
    public void visit(ListItem listItem) {
        int markerIndent = listItem.getMarkerIndent() != null ? listItem.getMarkerIndent() : 0;
        String marker;
        if (listHolder instanceof BulletListHolder) {
            BulletListHolder bulletListHolder = (BulletListHolder) listHolder;
            marker = repeat(" ", markerIndent) + bulletListHolder.marker;
        } else if (listHolder instanceof OrderedListHolder) {
            OrderedListHolder orderedListHolder = (OrderedListHolder) listHolder;
            marker =
                    repeat(" ", markerIndent)
                            + orderedListHolder.number
                            + orderedListHolder.delimiter;
            orderedListHolder.number++;
        } else {
            throw new IllegalStateException("Unknown list holder type: " + listHolder);
        }
        Integer contentIndent = listItem.getContentIndent();
        String spaces =
                contentIndent != null
                        ? repeat(" ", Math.max(contentIndent - marker.length(), 1))
                        : " ";
        writer.writePrefix(marker);
        writer.writePrefix(spaces);
        writer.pushPrefix(repeat(" ", marker.length() + spaces.length()));

        visitChildren(listItem);
        // Also end the item if its children wrote nothing, e.g. for an empty item or an item with
        // only a link reference definition (not rendered). Otherwise the next item's marker would
        // end up on the same line.
        writer.block();

        writer.popPrefix();
    }

    @Override
    public void visit(Code code) {
        String literal = code.getLiteral();
        // If the literal includes backticks, we can surround them by using one more backtick.
        int backticks = findMaxRunLength("`", literal);
        for (int i = 0; i < backticks + 1; i++) {
            writer.raw('`');
        }
        // If the literal starts or ends with a backtick, surround it with a single space.
        // If it starts and ends with a space (but is not only spaces), add an additional space
        // (otherwise they would get removed on parsing).
        boolean addSpace =
                literal.startsWith("`")
                        || literal.endsWith("`")
                        || (literal.startsWith(" ")
                                && literal.endsWith(" ")
                                && Characters.hasNonSpace(literal));
        if (addSpace) {
            writer.raw(' ');
        }
        writer.raw(literal);
        if (addSpace) {
            writer.raw(' ');
        }
        for (int i = 0; i < backticks + 1; i++) {
            writer.raw('`');
        }
    }

    @Override
    public void visit(Emphasis emphasis) {
        String delimiter = emphasis.getOpeningDelimiter();
        // Use delimiter that was parsed if available
        if (delimiter == null) {
            // When emphasis is nested, a different delimiter needs to be used
            delimiter = writer.getLastChar() == '*' ? "_" : "*";
        }
        writer.raw(delimiter);
        super.visit(emphasis);
        writer.raw(delimiter);
    }

    @Override
    public void visit(StrongEmphasis strongEmphasis) {
        writer.raw("**");
        super.visit(strongEmphasis);
        writer.raw("**");
    }

    @Override
    public void visit(Link link) {
        writeLinkLike(link.getTitle(), link.getDestination(), link, "[");
    }

    @Override
    public void visit(Image image) {
        writeLinkLike(image.getTitle(), image.getDestination(), image, "![");
    }

    @Override
    public void visit(HtmlInline htmlInline) {
        writer.raw(htmlInline.getLiteral());
    }

    @Override
    public void visit(HardLineBreak hardLineBreak) {
        writer.raw(writer.isAtLineStart() ? "\\" : "  ");
        writer.line();
    }

    @Override
    public void visit(SoftLineBreak softLineBreak) {
        writer.line();
    }

    @Override
    public void visit(Text text) {
        // Text is tricky. In Markdown special characters (`-`, `#` etc.) can be escaped (`\-`, `\#`
        // etc.) so that they're parsed as plain text. Currently, whether a character was escaped or
        // not is not recorded in the Node, so here we don't know. If we just wrote out those
        // characters unescaped, the resulting Markdown would change meaning (turn into a list item,
        // heading, etc.).
        //
        // You might say "Why not store that in the Node when parsing", but that wouldn't work for
        // the use case where nodes are constructed directly instead of via parsing. This renderer
        // needs to work for that too.
        //
        // So currently, when in doubt, we escape. For special characters only occurring at the
        // beginning of a line, we only escape them then (we wouldn't want to escape every `.` for
        // example).
        String literal = text.getLiteral();
        if (writer.isAtLineStart() && !literal.isEmpty()) {
            char c = literal.charAt(0);
            switch (c) {
                case '-':
                    {
                        // Would be ambiguous with a bullet list marker, escape
                        writer.raw("\\-");
                        literal = literal.substring(1);
                        break;
                    }
                case '+':
                    {
                        // Would be ambiguous with a bullet list marker, escape
                        writer.raw("\\+");
                        literal = literal.substring(1);
                        break;
                    }
                case '~':
                    {
                        // Three or more would be ambiguous with a fenced code block, escape
                        if (literal.startsWith("~~~")) {
                            writer.raw("\\~");
                            literal = literal.substring(1);
                        }
                        break;
                    }
                case '#':
                    {
                        // Would be ambiguous with an ATX heading, escape
                        writer.raw("\\#");
                        literal = literal.substring(1);
                        break;
                    }
                case '=':
                    {
                        // Would be ambiguous with a Setext heading, escape unless it's the first
                        // line in the block
                        if (text.getPrevious() != null) {
                            writer.raw("\\=");
                            literal = literal.substring(1);
                        }
                        break;
                    }
                case '0':
                case '1':
                case '2':
                case '3':
                case '4':
                case '5':
                case '6':
                case '7':
                case '8':
                case '9':
                    {
                        // Check for ordered list marker
                        Matcher m = orderedListMarkerPattern.matcher(literal);
                        if (m.find()) {
                            writer.raw(m.group(1));
                            writer.raw("\\" + m.group(2));
                            literal = literal.substring(m.end());
                        }
                        break;
                    }
                case '\t':
                    {
                        writer.raw("&#9;");
                        literal = literal.substring(1);
                        break;
                    }
                case ' ':
                    {
                        writer.raw("&#32;");
                        literal = literal.substring(1);
                        break;
                    }
            }
        }

        CharMatcher escape = text.getParent() instanceof Heading ? textEscapeInHeading : textEscape;

        if (literal.endsWith("!") && text.getNext() instanceof Link) {
            // If we wrote the `!` unescaped, it would turn the link into an image instead.
            writer.text(literal.substring(0, literal.length() - 1), escape);
            writer.raw("\\!");
        } else if ((literal.endsWith(" ") || literal.endsWith("\t")) && isAtLineEnd(text)) {
            // Spaces and tabs at the end of a line are removed when parsing, so write the last one
            // as a character reference.
            writer.text(literal.substring(0, literal.length() - 1), escape);
            writer.raw(literal.endsWith(" ") ? "&#32;" : "&#9;");
        } else {
            writer.text(literal, escape);
        }
    }

    private static boolean isAtLineEnd(Text text) {
        Node next = text.getNext();
        if (next == null) {
            return text.getParent() instanceof Paragraph || text.getParent() instanceof Heading;
        }
        return next instanceof SoftLineBreak || next instanceof HardLineBreak;
    }

    @Override
    protected void visitChildren(Node parent) {
        Node node = parent.getFirstChild();
        while (node != null) {
            Node next = node.getNext();
            context.render(node);
            node = next;
        }
    }

    private static int findMaxRunLength(String needle, String s) {
        int maxRunLength = 0;
        int pos = 0;
        while (pos < s.length()) {
            pos = s.indexOf(needle, pos);
            if (pos == -1) {
                return maxRunLength;
            }
            int runLength = 0;
            do {
                pos += needle.length();
                runLength++;
            } while (s.startsWith(needle, pos));
            maxRunLength = Math.max(runLength, maxRunLength);
        }
        return maxRunLength;
    }

    private static boolean contains(String s, CharMatcher charMatcher) {
        for (int i = 0; i < s.length(); i++) {
            if (charMatcher.matches(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    // Keep for Android compat (String.repeat only available on Android 12 and later)
    private static String repeat(String s, int count) {
        StringBuilder sb = new StringBuilder(s.length() * count);
        for (int i = 0; i < count; i++) {
            sb.append(s);
        }
        return sb.toString();
    }

    private static List<String> getLines(String literal) {
        // Without -1, split would discard all trailing empty strings, which is not what we want,
        // e.g. it would return the same result for "abc", "abc\n" and "abc\n\n".
        // With -1, it returns ["abc"], ["abc", ""] and ["abc", "", ""].
        String[] parts = literal.split("\n", -1);
        if (parts[parts.length - 1].isEmpty()) {
            // But we don't want the last empty string, as "\n" is used as a line terminator (not a
            // separator), so return without the last element.
            return Collections.unmodifiableList(Arrays.asList(parts)).subList(0, parts.length - 1);
        } else {
            return Collections.unmodifiableList(Arrays.asList(parts));
        }
    }

    private void writeLinkLike(String title, String destination, Node node, String opener) {
        writer.raw(opener);
        visitChildren(node);
        writer.raw(']');
        writer.raw('(');
        if ((destination.isEmpty() && title != null)
                || contains(destination, linkDestinationNeedsAngleBrackets)) {
            writer.raw('<');
            writer.text(destination, linkDestinationEscape);
            writer.raw('>');
        } else {
            writer.text(destination, linkDestinationEscape);
        }
        if (title != null) {
            writer.raw(' ');
            writer.raw('"');
            writer.text(title, linkTitleEscapeInQuotes);
            writer.raw('"');
        }
        writer.raw(')');
    }

    /**
     * Whether the list comes right after a list of the same type that was rendered with the same
     * marker, e.g. with only a link reference definition (not rendered) between them.
     */
    private boolean followsListWithMarker(ListBlock list, String marker) {
        Node previous = list.getPrevious();
        while (previous instanceof LinkReferenceDefinition) {
            previous = previous.getPrevious();
        }
        return previous != null
                && previous == lastList
                && previous.getClass() == list.getClass()
                && marker.equals(lastListMarker);
    }

    private static boolean startsWithThematicBreakUsing(BulletList bulletList, char c) {
        for (Node item = bulletList.getFirstChild(); item != null; item = item.getNext()) {
            Node first = item.getFirstChild();
            if (first instanceof ThematicBreak) {
                String literal = ((ThematicBreak) first).getLiteral();
                if (literal != null && literal.indexOf(c) != -1) {
                    return true;
                }
            }
        }
        return false;
    }

    private static class ListHolder {
        final ListHolder parent;

        protected ListHolder(ListHolder parent) {
            this.parent = parent;
        }
    }

    private static class BulletListHolder extends ListHolder {
        final String marker;

        public BulletListHolder(ListHolder parent, String marker) {
            super(parent);
            this.marker = marker;
        }
    }

    private static class OrderedListHolder extends ListHolder {
        final String delimiter;
        private int number;

        protected OrderedListHolder(ListHolder parent, OrderedList orderedList, String delimiter) {
            super(parent);
            this.delimiter = delimiter;
            number =
                    orderedList.getMarkerStartNumber() != null
                            ? orderedList.getMarkerStartNumber()
                            : 1;
        }
    }

    /** Visits nodes to check if there are any soft or hard line breaks. */
    private static class LineBreakVisitor extends AbstractVisitor {
        private boolean lineBreak = false;

        public boolean hasLineBreak() {
            return lineBreak;
        }

        @Override
        public void visit(SoftLineBreak softLineBreak) {
            super.visit(softLineBreak);
            lineBreak = true;
        }

        @Override
        public void visit(HardLineBreak hardLineBreak) {
            super.visit(hardLineBreak);
            lineBreak = true;
        }
    }
}
