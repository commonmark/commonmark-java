package org.commonmark.renderer.text;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.commonmark.node.*;
import org.commonmark.renderer.NodeRenderer;

/**
 * The node renderer that renders all the core nodes (comes last in the order of node renderers).
 */
public class CoreTextContentNodeRenderer extends AbstractVisitor implements NodeRenderer {

    protected final TextContentNodeRendererContext context;
    private final TextContentWriter textContent;

    private ListHolder listHolder;

    public CoreTextContentNodeRenderer(TextContentNodeRendererContext context) {
        this.context = context;
        this.textContent = context.getWriter();
    }

    @Override
    public Set<Class<? extends Node>> getNodeTypes() {
        return Collections.unmodifiableSet(
                new HashSet<>(
                        Arrays.asList(
                                Document.class,
                                Heading.class,
                                Paragraph.class,
                                BlockQuote.class,
                                BulletList.class,
                                FencedCodeBlock.class,
                                HtmlBlock.class,
                                ThematicBreak.class,
                                IndentedCodeBlock.class,
                                Link.class,
                                ListItem.class,
                                OrderedList.class,
                                Image.class,
                                Emphasis.class,
                                StrongEmphasis.class,
                                Text.class,
                                Code.class,
                                HtmlInline.class,
                                SoftLineBreak.class,
                                HardLineBreak.class)));
    }

    @Override
    public void render(Node node) {
        node.accept(this);
    }

    @Override
    public void visit(Document document) {
        // No rendering itself
        visitChildren(document);
    }

    @Override
    public void visit(BlockQuote blockQuote) {
        // LEFT-POINTING DOUBLE ANGLE QUOTATION MARK
        textContent.write('\u00AB');
        visitChildren(blockQuote);
        textContent.resetBlock();
        // RIGHT-POINTING DOUBLE ANGLE QUOTATION MARK
        textContent.write('\u00BB');

        textContent.block();
    }

    @Override
    public void visit(BulletList bulletList) {
        textContent.pushTight(bulletList.isTight());
        listHolder = new BulletListHolder(listHolder, bulletList);
        visitChildren(bulletList);
        textContent.popTight();
        textContent.block();
        listHolder = listHolder.getParent();
    }

    @Override
    public void visit(Code code) {
        textContent.write('\"');
        textContent.write(code.getLiteral());
        textContent.write('\"');
    }

    @Override
    public void visit(FencedCodeBlock fencedCodeBlock) {
        writeText(stripTrailingNewline(fencedCodeBlock.getLiteral()));
        textContent.block();
    }

    @Override
    public void visit(HardLineBreak hardLineBreak) {
        if (stripNewlines()) {
            textContent.whitespace();
        } else {
            textContent.line();
        }
    }

    @Override
    public void visit(Heading heading) {
        visitChildren(heading);
        if (stripNewlines()) {
            textContent.write(": ");
        } else {
            textContent.block();
        }
    }

    @Override
    public void visit(ThematicBreak thematicBreak) {
        if (!stripNewlines()) {
            textContent.write("***");
        }
        textContent.block();
    }

    @Override
    public void visit(HtmlInline htmlInline) {
        writeText(htmlInline.getLiteral());
    }

    @Override
    public void visit(HtmlBlock htmlBlock) {
        writeText(htmlBlock.getLiteral());
    }

    @Override
    public void visit(Image image) {
        writeLink(image, image.getTitle(), image.getDestination());
    }

    @Override
    public void visit(IndentedCodeBlock indentedCodeBlock) {
        writeText(stripTrailingNewline(indentedCodeBlock.getLiteral()));
        textContent.block();
    }

    @Override
    public void visit(Link link) {
        writeLink(link, link.getTitle(), link.getDestination());
    }

    @Override
    public void visit(ListItem listItem) {
        if (listHolder != null && listHolder instanceof OrderedListHolder) {
            var orderedListHolder = (OrderedListHolder) listHolder;
            var marker = orderedListHolder.getCounter() + orderedListHolder.getDelimiter();
            var spaces = " ";
            textContent.write(marker);
            textContent.write(spaces);
            textContent.pushPrefix(repeat(" ", marker.length() + spaces.length()));
            visitChildren(listItem);
            textContent.block();
            textContent.popPrefix();
            orderedListHolder.increaseCounter();
        } else if (listHolder != null && listHolder instanceof BulletListHolder) {
            BulletListHolder bulletListHolder = (BulletListHolder) listHolder;
            if (!stripNewlines()) {
                var marker = bulletListHolder.getMarker();
                var spaces = " ";
                textContent.write(marker);
                textContent.write(spaces);
                textContent.pushPrefix(repeat(" ", marker.length() + spaces.length()));
            }
            visitChildren(listItem);
            textContent.block();
            if (!stripNewlines()) {
                textContent.popPrefix();
            }
        }
    }

    @Override
    public void visit(OrderedList orderedList) {
        textContent.pushTight(orderedList.isTight());
        listHolder = new OrderedListHolder(listHolder, orderedList);
        visitChildren(orderedList);
        textContent.popTight();
        textContent.block();
        listHolder = listHolder.getParent();
    }

    @Override
    public void visit(Paragraph paragraph) {
        visitChildren(paragraph);
        textContent.block();
    }

    @Override
    public void visit(SoftLineBreak softLineBreak) {
        if (stripNewlines()) {
            textContent.whitespace();
        } else {
            textContent.line();
        }
    }

    @Override
    public void visit(Text text) {
        writeText(text.getLiteral());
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

    private void writeText(String text) {
        if (stripNewlines()) {
            textContent.writeStripped(text);
        } else {
            // Write it line by line so that the prefix is written for all of the lines (e.g. for a
            // code block within a list item)
            var lines = text.split("\n", -1);
            textContent.write(lines[0]);
            for (int i = 1; i < lines.length; i++) {
                textContent.line();
                textContent.write(lines[i]);
            }
        }
    }

    private void writeLink(Node node, String title, String destination) {
        boolean hasChild = node.getFirstChild() != null;
        boolean hasTitle = title != null && !title.equals(destination);
        boolean hasDestination = destination != null && !destination.isEmpty();

        if (hasChild) {
            textContent.write('"');
            visitChildren(node);
            textContent.write('"');
            if (hasTitle || hasDestination) {
                textContent.whitespace();
                textContent.write('(');
            }
        }

        if (hasTitle) {
            textContent.write(title);
            if (hasDestination) {
                textContent.colon();
                textContent.whitespace();
            }
        }

        if (hasDestination) {
            textContent.write(destination);
        }

        if (hasChild && (hasTitle || hasDestination)) {
            textContent.write(')');
        }
    }

    private boolean stripNewlines() {
        return context.lineBreakRendering() == LineBreakRendering.STRIP;
    }

    private static String stripTrailingNewline(String s) {
        if (s.endsWith("\n")) {
            return s.substring(0, s.length() - 1);
        } else {
            return s;
        }
    }

    // Keep for Android compat (String.repeat only available on Android 12 and later)
    private static String repeat(String s, int count) {
        var sb = new StringBuilder(s.length() * count);
        for (int i = 0; i < count; i++) {
            sb.append(s);
        }
        return sb.toString();
    }

    private static class BulletListHolder extends ListHolder {
        private final String marker;

        public BulletListHolder(ListHolder parent, BulletList list) {
            super(parent);
            marker = list.getMarker();
        }

        public String getMarker() {
            return marker;
        }
    }

    private abstract static class ListHolder {
        private final ListHolder parent;

        ListHolder(ListHolder parent) {
            this.parent = parent;
        }

        public ListHolder getParent() {
            return parent;
        }
    }

    private static class OrderedListHolder extends ListHolder {
        private final String delimiter;
        private int counter;

        public OrderedListHolder(ListHolder parent, OrderedList list) {
            super(parent);
            delimiter = list.getMarkerDelimiter() != null ? list.getMarkerDelimiter() : ".";
            counter = list.getMarkerStartNumber() != null ? list.getMarkerStartNumber() : 1;
        }

        public String getDelimiter() {
            return delimiter;
        }

        public int getCounter() {
            return counter;
        }

        public void increaseCounter() {
            counter++;
        }
    }
}
