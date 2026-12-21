package org.commonmark.node;

import java.util.BitSet;

/**
 * A text node, e.g. in:
 *
 * <pre>
 * foo *bar*
 * </pre>
 *
 * <p>The <code>foo </code> is a text node, and the <code>bar</code> inside the emphasis is also a
 * text node.
 *
 * @see <a href="https://spec.commonmark.org/0.31.2/#textual-content">CommonMark Spec</a>
 */
public class Text extends Node {

    private String literal;
    private BitSet unescapedDelimiters;

    public Text() {}

    public Text(String literal) {
        this.literal = literal;
    }

    @Override
    public void accept(Visitor visitor) {
        visitor.visit(this);
    }

    public String getLiteral() {
        return literal;
    }

    /**
     * Set the literal. This also clears the {@link #getUnescapedDelimiters() unescaped delimiter}
     * information, as it would not match the new literal anymore.
     */
    public void setLiteral(String literal) {
        this.literal = literal;
        this.unescapedDelimiters = null;
    }

    /**
     * Get the positions of characters in the literal that were unescaped delimiter characters in
     * the source (e.g. a {@code *} or {@code _} that didn't end up as part of emphasis), as opposed
     * to characters that were escaped (e.g. {@code \*}). This is set by the parser and allows
     * rendering such characters unescaped again when rendering to Markdown, which can be required
     * to keep the meaning of the surrounding emphasis.
     *
     * <p>Nodes that are constructed directly have no such positions, so all their characters are
     * treated as needing escaping.
     *
     * @return a copy of the positions, empty if none
     */
    public BitSet getUnescapedDelimiters() {
        return unescapedDelimiters != null ? (BitSet) unescapedDelimiters.clone() : new BitSet();
    }

    /**
     * @param unescapedDelimiters the positions of characters in the literal that were unescaped
     *     delimiter characters in the source, see {@link #getUnescapedDelimiters()}
     */
    public void setUnescapedDelimiters(BitSet unescapedDelimiters) {
        this.unescapedDelimiters =
                unescapedDelimiters == null || unescapedDelimiters.isEmpty()
                        ? null
                        : (BitSet) unescapedDelimiters.clone();
    }

    @Override
    protected String toStringAttributes() {
        return "literal=" + literal;
    }
}
