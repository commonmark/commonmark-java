package org.commonmark.renderer.markdown;

import java.io.IOException;
import java.util.LinkedList;
import org.commonmark.text.CharMatcher;

/** Writer for Markdown (CommonMark) text. */
public class MarkdownWriter {

    private Appendable buffer;
    private final String lineSeparator;

    private int blockSeparator = 0;
    private char lastChar;
    private boolean atLineStart = true;

    // Stacks of settings that affect various rendering behaviors. The common pattern here is that
    // callers use "push" to change a setting, render some nodes, and then "pop" the setting off the
    // stack again to restore previous state.
    private final LinkedList<String> prefixes = new LinkedList<>();
    private final LinkedList<Boolean> tight = new LinkedList<>();
    private final LinkedList<CharMatcher> rawEscapes = new LinkedList<>();

    public MarkdownWriter(Appendable out) {
        this(out, "\n");
    }

    public MarkdownWriter(Appendable out, String lineSeparator) {
        this.buffer = out;
        this.lineSeparator = lineSeparator;
    }

    /** Write the supplied string (raw/unescaped except if {@link #pushRawEscape} was used). */
    public void raw(String s) {
        flushBlockSeparator();
        write(s, null);
    }

    /** Write the supplied character (raw/unescaped except if {@link #pushRawEscape} was used). */
    public void raw(char c) {
        flushBlockSeparator();
        write(c);
    }

    /**
     * Write the supplied string with escaping.
     *
     * @param s the string to write
     * @param escape which characters to escape
     */
    public void text(String s, CharMatcher escape) {
        if (s.isEmpty()) {
            return;
        }
        flushBlockSeparator();
        write(s, escape);

        lastChar = s.charAt(s.length() - 1);
        atLineStart = false;
    }

    /** Write a line separator (line terminator). */
    public void line() {
        write(lineSeparator);
        writePrefixes();
        atLineStart = true;
    }

    /**
     * Enqueue a block separator to be written before the next text is written. Block separators are
     * not written straight away because if there are no more blocks to write we don't want a
     * separator (at the end of the document).
     */
    public void block() {
        // Remember whether this should be a tight or loose separator now because tight could get
        // changed in between this and the next flush.
        blockSeparator = isTight() ? 1 : 2;
        atLineStart = true;
    }

    /**
     * Push a prefix onto the top of the stack. All prefixes are written at the beginning of each
     * line, until the prefix is popped again.
     *
     * @param prefix the raw prefix string
     */
    public void pushPrefix(String prefix) {
        prefixes.addLast(prefix);
    }

    /**
     * Write a prefix.
     *
     * @param prefix the raw prefix string to write
     */
    public void writePrefix(String prefix) {
        boolean tmp = atLineStart;
        raw(prefix);
        atLineStart = tmp;
    }

    /** Remove the last prefix from the top of the stack. */
    public void popPrefix() {
        prefixes.removeLast();
    }

    /**
     * Change whether blocks are tight or loose. Loose is the default where blocks are separated by
     * a blank line. Tight is where blocks are not separated by a blank line. Tight blocks are used
     * in lists, if there are no blank lines within the list.
     *
     * <p>Note that changing this does not affect block separators that have already been enqueued
     * with {@link #block()}, only future ones.
     */
    public void pushTight(boolean tight) {
        this.tight.addLast(tight);
    }

    /** Remove the last "tight" setting from the top of the stack. */
    public void popTight() {
        this.tight.removeLast();
    }

    /**
     * Escape the characters matching the supplied matcher, in all text (text and raw). This might
     * be useful to extensions that add another layer of syntax, e.g. the tables extension that uses
     * `|` to separate cells and needs all `|` characters to be escaped (even in code spans).
     *
     * @param rawEscape the characters to escape in raw text
     */
    public void pushRawEscape(CharMatcher rawEscape) {
        rawEscapes.add(rawEscape);
    }

    /** Remove the last raw escape from the top of the stack. */
    public void popRawEscape() {
        rawEscapes.removeLast();
    }

    /**
     * @return the last character that was written
     */
    public char getLastChar() {
        return lastChar;
    }

    /**
     * @return whether we're at the line start (not counting any prefixes), i.e. after a {@link
     *     #line} or {@link #block}.
     */
    public boolean isAtLineStart() {
        return atLineStart;
    }

    /**
     * Temporarily capture output rendered inside {@code action} into a {@link String} without
     * affecting the current output buffer, pending block separator, or line-start state.
     *
     * @param action rendering callback that writes to this writer
     * @return the rendered string
     */
    public String capture(Runnable action) {
        StringBuilder captured = new StringBuilder();
        Appendable savedBuffer = this.buffer;
        int savedBlockSeparator = this.blockSeparator;
        char savedLastChar = this.lastChar;
        boolean savedAtLineStart = this.atLineStart;
        this.buffer = captured;
        this.blockSeparator = 0;
        this.lastChar = ' ';
        this.atLineStart = false;
        try {
            action.run();
        } finally {
            this.buffer = savedBuffer;
            this.blockSeparator = savedBlockSeparator;
            this.lastChar = savedLastChar;
            this.atLineStart = savedAtLineStart;
        }
        return captured.toString();
    }

    private void write(String s, CharMatcher escape) {
        try {
            if (rawEscapes.isEmpty() && escape == null) {
                // Normal fast path
                buffer.append(s);
            } else {
                append(s, escape);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        int length = s.length();
        if (length != 0) {
            lastChar = s.charAt(length - 1);
        }
        atLineStart = false;
    }

    private void write(String s) {
        try {
            buffer.append(s);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        lastChar = s.charAt(s.length() - 1);
        atLineStart = false;
    }

    private void write(char c) {
        try {
            append(c, null);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        lastChar = c;
        atLineStart = false;
    }

    private void writePrefixes() {
        if (!prefixes.isEmpty()) {
            for (String prefix : prefixes) {
                write(prefix, null);
            }
        }
    }

    /**
     * If a block separator has been enqueued with {@link #block()} but not yet written, write it
     * now.
     */
    private void flushBlockSeparator() {
        if (blockSeparator != 0) {
            write(lineSeparator);
            writePrefixes();
            if (blockSeparator > 1) {
                write(lineSeparator);
                writePrefixes();
            }
            blockSeparator = 0;
        }
    }

    private void append(String s, CharMatcher escape) throws IOException {
        // Append unescaped spans in bulk; per-char appends are slow for most Appendables
        // (e.g. Writer, where each char is a synchronized call).
        int end = s.length();
        int start = 0;
        for (int i = 0; i < end; i++) {
            char c = s.charAt(i);
            if (needsEscaping(c, escape)) {
                if (start < i) {
                    buffer.append(s, start, i);
                }
                appendEscaped(c);
                start = i + 1;
            }
        }
        if (start < end) {
            buffer.append(s, start, end);
        }
    }

    private void append(char c, CharMatcher escape) throws IOException {
        if (needsEscaping(c, escape)) {
            appendEscaped(c);
        } else {
            buffer.append(c);
        }
    }

    private void appendEscaped(char c) throws IOException {
        if (c == '\n') {
            // Can't escape these with \, use numeric character reference
            buffer.append("&#10;");
        } else if (c == '\r') {
            buffer.append("&#13;");
        } else {
            buffer.append('\\');
            buffer.append(c);
        }
    }

    private boolean isTight() {
        return !tight.isEmpty() && tight.getLast();
    }

    private boolean needsEscaping(char c, CharMatcher escape) {
        return (escape != null && escape.matches(c)) || rawNeedsEscaping(c);
    }

    private boolean rawNeedsEscaping(char c) {
        for (CharMatcher rawEscape : rawEscapes) {
            if (rawEscape.matches(c)) {
                return true;
            }
        }
        return false;
    }
}
