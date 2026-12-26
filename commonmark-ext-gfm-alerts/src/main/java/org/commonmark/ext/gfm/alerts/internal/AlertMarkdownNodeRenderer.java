package org.commonmark.ext.gfm.alerts.internal;

import org.commonmark.ext.gfm.alerts.Alert;
import org.commonmark.ext.gfm.alerts.AlertTitle;
import org.commonmark.node.Node;
import org.commonmark.renderer.markdown.MarkdownNodeRendererContext;
import org.commonmark.renderer.markdown.MarkdownWriter;

public class AlertMarkdownNodeRenderer extends AlertNodeRenderer {

    private final MarkdownWriter writer;
    private final MarkdownNodeRendererContext context;

    public AlertMarkdownNodeRenderer(MarkdownNodeRendererContext context) {
        this.writer = context.getWriter();
        this.context = context;
    }

    @Override
    protected void renderAlert(Alert alert) {
        // First line: > [!TYPE]
        writer.writePrefix("> ");
        writer.pushPrefix("> ");
        writer.raw("[!" + alert.getType() + "]");

        // Custom title if present, also on the first line.
        var first = alert.getFirstChild();
        if (first instanceof AlertTitle) {
            writer.raw(" ");
            renderChildren(first);
        }

        if (alert.hasBody()) {
            writer.line();
            // A tight list around the alert only affects the alert itself, not the blocks in it
            writer.pushTight(false);
            renderChildren(alert);
            writer.popTight();
        }

        writer.popPrefix();
        writer.block();
    }

    @Override
    protected void renderNode(Node node) {
        context.render(node);
    }
}
